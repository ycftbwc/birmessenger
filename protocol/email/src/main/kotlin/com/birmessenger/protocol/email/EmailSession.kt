package com.birmessenger.protocol.email

import com.birmessenger.core.common.AppClock
import com.birmessenger.core.common.AppDispatchers
import com.birmessenger.core.common.SecretRedactor
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.Message
import com.birmessenger.core.model.MessageDirection
import com.birmessenger.core.model.MessageId
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.core.protocol.ActionResult
import com.birmessenger.core.protocol.ConnectTrigger
import com.birmessenger.core.protocol.HistoryPage
import com.birmessenger.core.protocol.HistoryScope
import com.birmessenger.core.protocol.ProtocolAction
import com.birmessenger.core.protocol.ProtocolEvent
import com.birmessenger.core.protocol.ProtocolHost
import com.birmessenger.core.protocol.ProtocolSession
import com.birmessenger.core.protocol.SendRequest
import com.birmessenger.core.protocol.SendResult
import jakarta.mail.Folder
import jakarta.mail.Session
import jakarta.mail.Store
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import jakarta.mail.Message as MailMessage

@Serializable
private data class EmailAccountConfig(
    val email: String = "",
    val mode: String = "imap",
    val imapHost: String = "",
    val imapPort: Int = DEFAULT_IMAPS_PORT,
    val smtpHost: String = "",
    val smtpPort: Int = DEFAULT_SMTPS_PORT,
    val jmapUrl: String = "",
) {
    companion object {
        const val DEFAULT_IMAPS_PORT = 993
        const val DEFAULT_SMTPS_PORT = 465
    }
}

/**
 * Self-contained Email session supporting IMAPS/SMTPS (Angus Mail), JMAP (OkHttp),
 * OAuth2 XOAUTH2 tokens, built-in OpenPGP/Autocrypt (PGPainless), JWZ threading, and HTML sanitization.
 */
class EmailSession(
    private val account: Account,
    private val host: ProtocolHost,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
) : ProtocolSession {
    override val accountId: AccountId = account.id

    private val json = Json { ignoreUnknownKeys = true }
    private val jmapClient = JmapClient()
    private val _state = MutableStateFlow(ConnectionState.OFFLINE)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = EVENT_BUFFER_CAPACITY)
    override val events: Flow<ProtocolEvent> = _events.asSharedFlow()

    private val peerAutocryptKeys = ConcurrentHashMap<String, String>()
    private var config: EmailAccountConfig = EmailAccountConfig()
    private var ownSecretPgpKey: String? = null
    private var ownPublicPgpKey: String? = null
    private var imapStore: Store? = null

    override suspend fun connect(trigger: ConnectTrigger) {
        updateState(ConnectionState.CONNECTING, "Connecting Email ($trigger)")
        withContext(dispatchers.io) {
            runCatching {
                config =
                    runCatching { json.decodeFromString<EmailAccountConfig>(account.configJson) }
                        .getOrDefault(EmailAccountConfig())
                val email = config.email.ifBlank { account.address }
                require(EmailAddressValidator.isValid(email)) { "Invalid email address: $email" }
                ensureOwnPgpKeys(email)
                val secret =
                    host.readSecret("email_oauthToken_${account.id.value}")
                        ?: host.readSecret("email_password_${account.id.value}")
                        ?: host.readSecret(account.secretRef ?: "")
                        ?: error("Missing email password or OAuth2 token")
                if (config.mode.equals("jmap", ignoreCase = true)) {
                    val info = jmapClient.discoverSession(config.jmapUrl, "Bearer $secret").getOrThrow()
                    updateState(ConnectionState.ONLINE, "JMAP connected (${info.primaryAccountId})")
                } else {
                    val imapProps = buildImapProps(config)
                    val session = Session.getInstance(imapProps)
                    val store = session.getStore("imaps")
                    store.connect(config.imapHost, config.imapPort, email, secret)
                    imapStore = store
                    updateState(ConnectionState.ONLINE, "IMAPS connected ($email)")
                }
            }.onFailure { err ->
                val safe = SecretRedactor.redact(err.message ?: "Email connection failed")
                updateState(ConnectionState.ERROR, safe)
                _events.tryEmit(ProtocolEvent.ErrorOccurred(accountId, "EMAIL_CONNECT_FAILED", safe, true))
            }
        }
    }

    override suspend fun disconnect() {
        withContext(dispatchers.io) {
            runCatching { imapStore?.close() }
            imapStore = null
            updateState(ConnectionState.OFFLINE, "Disconnected")
        }
    }

    override suspend fun onNetworkChanged(
        available: Boolean,
        isMetered: Boolean,
    ) {
        if (!available) updateState(ConnectionState.OFFLINE, "No network")
    }

    override suspend fun onPowerStateChanged(
        dozeMode: Boolean,
        screenOn: Boolean,
    ) {
        // Fallback sync relies on WorkManager when idle.
    }

    override suspend fun sendMessage(request: SendRequest): SendResult =
        withContext(dispatchers.io) {
            val email = config.email.ifBlank { account.address }
            val recipientKey =
                request.extras["recipient_pgp_key"]
                    ?: peerAutocryptKeys[request.nativeTarget.lowercase()]
            val mustEncrypt = request.minimumSecurityLevel >= SecurityLevel.E2EE_UNVERIFIED
            if (mustEncrypt && recipientKey.isNullOrBlank()) {
                return@withContext SendResult.Failed(
                    code = "ENCRYPTION_UNAVAILABLE",
                    message = "No OpenPGP/Autocrypt key for ${request.nativeTarget}; refusing plaintext.",
                    retryable = false,
                    encryptionUnavailable = true,
                )
            }
            val secret =
                host.readSecret("email_oauthToken_${account.id.value}")
                    ?: host.readSecret("email_password_${account.id.value}")
                    ?: host.readSecret(account.secretRef ?: "")
                    ?: return@withContext SendResult.Failed("AUTH_ERROR", "Missing SMTP credentials", false)

            runCatching {
                val ownSecret = ownSecretPgpKey
                val bodyToSend =
                    if (!recipientKey.isNullOrBlank() && ownSecret != null) {
                        OpenPgpEngine.encryptAndSign(request.bodyText, recipientKey, ownSecret)
                    } else {
                        request.bodyText
                    }
                val appliedLevel =
                    if (!recipientKey.isNullOrBlank() && ownSecret != null) {
                        SecurityLevel.E2EE_UNVERIFIED
                    } else {
                        SecurityLevel.TRANSPORT_TLS
                    }
                val session = Session.getInstance(buildSmtpProps(config))
                val mime =
                    MimeMessage(session).apply {
                        setFrom(InternetAddress(email))
                        setRecipients(MailMessage.RecipientType.TO, InternetAddress.parse(request.nativeTarget))
                        subject = request.extras["subject"] ?: "Message from BirMessenger"
                        setText(bodyToSend, Charsets.UTF_8.name())
                        ownPublicPgpKey?.let { pub ->
                            setHeader(
                                "Autocrypt",
                                OpenPgpEngine.buildAutocryptHeader(email, pub, preferMutual = true),
                            )
                        }
                    }
                Transport.send(mime, email, secret)
                SendResult.Sent(
                    nativeMessageId = mime.messageID ?: request.localMessageId.value,
                    serverTimestampMs = clock.nowMs(),
                    encryptionLevel = appliedLevel,
                )
            }.getOrElse { err ->
                SendResult.Failed(
                    code = "EMAIL_SEND_FAILED",
                    message = SecretRedactor.redact(err.message ?: "SMTP send failed"),
                    retryable = true,
                )
            }
        }

    override suspend fun fetchHistory(
        scope: HistoryScope,
        cursor: String?,
    ): HistoryPage =
        withContext(dispatchers.io) {
            val store = imapStore?.takeIf { it.isConnected } ?: return@withContext HistoryPage(emptyList(), null)
            runCatching {
                val inbox = store.getFolder("INBOX")
                inbox.open(Folder.READ_ONLY)
                try {
                    val count = inbox.messageCount
                    val start = (count - scope.limit + 1).coerceAtLeast(1)
                    val msgs = if (count > 0) inbox.getMessages(start, count) else emptyArray()
                    val mapped =
                        msgs.mapNotNull { mail ->
                            val rawBody = mail.content?.toString().orEmpty()
                            val sender =
                                mail.from
                                    ?.firstOrNull()
                                    ?.toString()
                                    .orEmpty()
                            cacheAutocryptHeader(sender, mail.getHeader("Autocrypt")?.firstOrNull())
                            val decrypted = maybeDecrypt(rawBody)
                            val sanitized = EmailHtmlSanitizer.sanitize(decrypted.plaintext, allowRemoteImages = false)
                            val level =
                                if (decrypted.isEncrypted) {
                                    if (decrypted.isSignatureVerified) {
                                        SecurityLevel.E2EE_VERIFIED
                                    } else {
                                        SecurityLevel.E2EE_UNVERIFIED
                                    }
                                } else {
                                    SecurityLevel.TRANSPORT_TLS
                                }
                            val id =
                                mail.getHeader("Message-ID")?.firstOrNull()
                                    ?: "em_${mail.messageNumber}"
                            Message(
                                id = MessageId("em_${account.id.value}_$id"),
                                conversationId = scope.conversationId,
                                accountId = account.id,
                                protocol = ProtocolType.EMAIL,
                                nativeMessageId = id,
                                direction = MessageDirection.INCOMING,
                                senderAddress = sender,
                                senderDisplayName = sender,
                                bodyText = sanitized.html,
                                timestampMs = mail.sentDate?.time ?: clock.nowMs(),
                                status = MessageStatus.DELIVERED,
                                encryptionLevel = level,
                            )
                        }
                    HistoryPage(mapped, null)
                } finally {
                    runCatching { inbox.close(false) }
                }
            }.getOrElse { HistoryPage(emptyList(), null) }
        }

    override suspend fun performAction(action: ProtocolAction): ActionResult =
        ActionResult.Error("UNSUPPORTED_ACTION", "Use folder/email actions via Email UI")

    private suspend fun ensureOwnPgpKeys(email: String) {
        val secRef = "email_pgp_secret_${account.id.value}"
        val pubRef = "email_pgp_public_${account.id.value}"
        val existingSec = host.readSecret(secRef)
        val existingPub = host.readSecret(pubRef)
        if (!existingSec.isNullOrBlank() && !existingPub.isNullOrBlank()) {
            ownSecretPgpKey = existingSec
            ownPublicPgpKey = existingPub
            return
        }
        val generated = OpenPgpEngine.generateKeyPair(email)
        host.writeSecret(secRef, generated.armoredSecretKey)
        host.writeSecret(pubRef, generated.armoredPublicKey)
        ownSecretPgpKey = generated.armoredSecretKey
        ownPublicPgpKey = generated.armoredPublicKey
    }

    private fun cacheAutocryptHeader(
        sender: String,
        header: String?,
    ) {
        val parsed = OpenPgpEngine.parseAutocryptHeader(header) ?: return
        peerAutocryptKeys[parsed.addr.lowercase()] = parsed.toArmoredKeyBlock()
        if (sender.isNotBlank()) {
            peerAutocryptKeys[sender.lowercase()] = parsed.toArmoredKeyBlock()
        }
    }

    private fun maybeDecrypt(body: String): DecryptedPgpMessage {
        val sec = ownSecretPgpKey
        if (sec != null && body.contains("-----BEGIN PGP MESSAGE-----")) {
            val res = runCatching { OpenPgpEngine.decryptAndVerify(body, sec) }.getOrNull()
            if (res != null) return res
        }
        return DecryptedPgpMessage(body, isEncrypted = false, isSignatureVerified = false)
    }

    private fun buildImapProps(cfg: EmailAccountConfig): Properties =
        Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.host", cfg.imapHost)
            put("mail.imaps.port", cfg.imapPort.toString())
            put("mail.imaps.ssl.enable", "true")
            put("mail.imaps.ssl.checkserveridentity", "true")
        }

    private fun buildSmtpProps(cfg: EmailAccountConfig): Properties =
        Properties().apply {
            put("mail.smtp.host", cfg.smtpHost)
            put("mail.smtp.port", cfg.smtpPort.toString())
            put("mail.smtp.auth", "true")
            if (cfg.smtpPort == EmailAccountConfig.DEFAULT_SMTPS_PORT) {
                put("mail.smtp.ssl.enable", "true")
            } else {
                put("mail.smtp.starttls.enable", "true")
                put("mail.smtp.starttls.required", "true")
            }
            put("mail.smtp.ssl.checkserveridentity", "true")
        }

    private fun updateState(
        newState: ConnectionState,
        detail: String?,
    ) {
        _state.value = newState
        _events.tryEmit(ProtocolEvent.ConnectionStateChanged(accountId, newState, detail))
    }

    companion object {
        private const val EVENT_BUFFER_CAPACITY = 128
    }
}
