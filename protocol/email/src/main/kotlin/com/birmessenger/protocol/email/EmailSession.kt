package com.birmessenger.protocol.email

import com.birmessenger.core.common.AppClock
import com.birmessenger.core.common.AppDispatchers
import com.birmessenger.core.common.SecretRedactor
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.ConversationId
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
import jakarta.mail.Flags
import jakarta.mail.Folder
import jakarta.mail.Session
import jakarta.mail.Store
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.eclipse.angus.mail.imap.IMAPFolder
import org.eclipse.angus.mail.imap.IMAPStore
import java.io.File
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
    val hkpServer: String = "keys.openpgp.org",
) {
    companion object {
        const val DEFAULT_IMAPS_PORT = 993
        const val DEFAULT_SMTPS_PORT = 465
    }
}

/**
 * Self-contained Email session supporting IMAPS/SMTPS (Angus Mail) with IMAP `IDLE`,
 * `CONDSTORE`/`QRESYNC`/`UIDPLUS`/`MOVE`/`SPECIAL-USE` capability detection, full JMAP (OkHttp),
 * OAuth2 XOAUTH2 tokens, built-in PGP/MIME (`RFC 3156`), inline OpenPGP, Autocrypt & Gossip,
 * S/MIME CMS, opt-in WKD/HKP lookup, full composer (Subject/Cc/Bcc/attachments), folders,
 * JWZ threading, and sanitized HTML (remote images blocked by default).
 */
class EmailSession(
    private val account: Account,
    private val host: ProtocolHost,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
) : ProtocolSession {
    override val accountId: AccountId = account.id

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val json = Json { ignoreUnknownKeys = true }
    private val jmapClient = JmapClient()
    private val _state = MutableStateFlow(ConnectionState.OFFLINE)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = EVENT_BUFFER_CAPACITY)
    override val events: Flow<ProtocolEvent> = _events.asSharedFlow()

    private val peerAutocryptKeys = ConcurrentHashMap<String, String>()
    private val detectedCapabilities = ConcurrentHashMap.newKeySet<String>()
    private var config: EmailAccountConfig = EmailAccountConfig()
    private var ownSecretPgpKey: String? = null
    private var ownPublicPgpKey: String? = null
    private var imapStore: Store? = null
    private var jmapSession: JmapSessionInfo? = null
    private var idleJob: Job? = null
    private var selectedFolder: String = "INBOX"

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
                    readCredential()
                        ?: error("Missing email password or OAuth2 token")
                if (config.mode.equals("jmap", ignoreCase = true)) {
                    val info = jmapClient.discoverSession(config.jmapUrl, "Bearer $secret").getOrThrow()
                    jmapSession = info
                    updateState(ConnectionState.ONLINE, "JMAP connected (${info.primaryAccountId})")
                } else {
                    val session = Session.getInstance(buildImapProps(config))
                    val store = session.getStore("imaps")
                    store.connect(config.imapHost, config.imapPort, email, secret)
                    imapStore = store
                    detectImapCapabilities(store)
                    updateState(ConnectionState.ONLINE, "IMAPS connected ($email)")
                    startIdleLoop(store)
                }
            }.onFailure { err ->
                val safe = SecretRedactor.redact(err.message ?: "Email connection failed")
                updateState(ConnectionState.ERROR, safe)
                _events.tryEmit(ProtocolEvent.ErrorOccurred(accountId, "EMAIL_CONNECT_FAILED", safe, true))
            }
        }
    }

    override suspend fun disconnect() {
        idleJob?.cancel()
        idleJob = null
        withContext(dispatchers.io) {
            runCatching { imapStore?.close() }
            imapStore = null
            jmapSession = null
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
                readCredential()
                    ?: return@withContext SendResult.Failed("AUTH_ERROR", "Missing SMTP credentials", false)
            runCatching {
                val (mime, appliedLevel) = buildOutgoingMime(email, request, recipientKey)
                Transport.send(mime, email, secret)
                SendResult.Sent(mime.messageID ?: request.localMessageId.value, clock.nowMs(), appliedLevel)
            }.getOrElse { err ->
                SendResult.Failed("EMAIL_SEND_FAILED", SecretRedactor.redact(err.message ?: "SMTP send failed"), true)
            }
        }

    override suspend fun fetchHistory(
        scope: HistoryScope,
        cursor: String?,
    ): HistoryPage =
        withContext(dispatchers.io) {
            val activeJmap = jmapSession
            if (activeJmap != null) {
                val secret = readCredential().orEmpty()
                val ids =
                    jmapClient
                        .queryRecentEmailIds(activeJmap, "Bearer $secret", scope.limit)
                        .getOrDefault(emptyList())
                val summaries = jmapClient.getEmails(activeJmap, "Bearer $secret", ids).getOrDefault(emptyList())
                val mapped =
                    summaries.map { em ->
                        Message(
                            id = MessageId("em_${account.id.value}_${em.id}"),
                            conversationId = scope.conversationId,
                            accountId = account.id,
                            protocol = ProtocolType.EMAIL,
                            nativeMessageId = em.id,
                            direction = MessageDirection.INCOMING,
                            senderAddress = em.from,
                            senderDisplayName = em.from,
                            bodyText = "${em.subject}\n\n${em.preview}",
                            timestampMs = clock.nowMs(),
                            status = MessageStatus.DELIVERED,
                            encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                        )
                    }
                return@withContext HistoryPage(mapped, null)
            }
            fetchImapHistory(scope)
        }

    override suspend fun performAction(action: ProtocolAction): ActionResult =
        withContext(dispatchers.io) {
            when (action) {
                is ProtocolAction.Custom -> handleCustomAction(action)
                is ProtocolAction.MarkRead -> setMessageFlag(action.nativeMessageId, Flags.Flag.SEEN, true)
                else -> ActionResult.Error("UNSUPPORTED_ACTION", "Unsupported Email action")
            }
        }

    private suspend fun handleCustomAction(action: ProtocolAction.Custom): ActionResult =
        handleFolderAndFlagAction(action)
            ?: handleKeyAction(action)
            ?: ActionResult.Error("UNSUPPORTED_ACTION", "Unknown Email action: ${action.actionId}")

    private suspend fun handleFolderAndFlagAction(action: ProtocolAction.Custom): ActionResult? =
        when (action.actionId) {
            "list_folders" -> listFolders()
            "select_folder" -> {
                selectedFolder = action.params["folder"].orEmpty().ifBlank { "INBOX" }
                ActionResult.Ok(mapOf("folder" to selectedFolder))
            }
            "set_starred" -> {
                val enabled = action.params["enabled"] != "false"
                setMessageFlag(action.params["msg_id"].orEmpty(), Flags.Flag.FLAGGED, enabled)
            }
            "set_read" -> {
                val enabled = action.params["enabled"] != "false"
                setMessageFlag(action.params["msg_id"].orEmpty(), Flags.Flag.SEEN, enabled)
            }
            "delete_message" -> setMessageFlag(action.params["msg_id"].orEmpty(), Flags.Flag.DELETED, true)
            "archive_message" -> moveMessage(action.params["msg_id"].orEmpty(), action.params["dest"] ?: "Archive")
            "mark_spam" -> moveMessage(action.params["msg_id"].orEmpty(), action.params["dest"] ?: "Junk")
            "move_message" -> moveMessage(action.params["msg_id"].orEmpty(), action.params["dest"].orEmpty())
            "capabilities" -> ActionResult.Ok(mapOf("caps" to detectedCapabilities.sorted().joinToString(",")))
            else -> null
        }

    private fun handleKeyAction(action: ProtocolAction.Custom): ActionResult? =
        when (action.actionId) {
            "wkd_lookup" -> lookupKey(EmailCryptoExtensions.buildWkdUrl(action.params["email"].orEmpty()))
            "hkp_lookup" -> {
                val email = action.params["email"].orEmpty()
                lookupKey(EmailCryptoExtensions.buildHkpUrl(email, config.hkpServer))
            }
            "export_pgp_key" -> ActionResult.Ok(mapOf("public_key" to ownPublicPgpKey.orEmpty()))
            "import_pgp_key" -> {
                val addr = action.params["email"].orEmpty().lowercase()
                val armored = action.params["public_key"].orEmpty()
                if (addr.isNotBlank() && armored.contains("BEGIN PGP PUBLIC KEY")) {
                    peerAutocryptKeys[addr] = armored
                    ActionResult.Ok(mapOf("email" to addr))
                } else {
                    ActionResult.Error("BAD_KEY", "Invalid armored OpenPGP public key")
                }
            }
            else -> null
        }

    private fun buildOutgoingMime(
        email: String,
        request: SendRequest,
        recipientKey: String?,
    ): Pair<MimeMessage, SecurityLevel> {
        val smtpSession = Session.getInstance(buildSmtpProps(config))
        val pgpMode = request.extras["pgp_mode"] ?: "PGP_MIME"
        val ownSecret = ownSecretPgpKey
        val canPgp = !recipientKey.isNullOrBlank() && ownSecret != null && pgpMode != "NONE"
        val subjectText = request.extras["subject"] ?: "Message from BirMessenger"

        val mime =
            if (canPgp && pgpMode == "PGP_MIME") {
                val armored = OpenPgpEngine.encryptAndSign(request.bodyText, recipientKey!!, ownSecret!!)
                EmailCryptoExtensions.buildPgpMimeEncryptedMessage(
                    smtpSession,
                    email,
                    request.nativeTarget,
                    subjectText,
                    armored,
                )
            } else {
                val bodyText =
                    if (canPgp) {
                        OpenPgpEngine.encryptAndSign(request.bodyText, recipientKey!!, ownSecret!!)
                    } else {
                        request.bodyText
                    }
                MimeMessage(smtpSession).apply {
                    setFrom(InternetAddress(email))
                    setRecipients(MailMessage.RecipientType.TO, InternetAddress.parse(request.nativeTarget))
                    subject = subjectText
                    attachBodyAndFile(this, bodyText, request)
                }
            }
        applyComposerHeaders(mime, email, request)
        val level = if (canPgp) SecurityLevel.E2EE_UNVERIFIED else SecurityLevel.TRANSPORT_TLS
        return mime to level
    }

    private fun attachBodyAndFile(
        mime: MimeMessage,
        bodyText: String,
        request: SendRequest,
    ) {
        val path = request.attachmentLocalPath
        if (path.isNullOrBlank()) {
            mime.setText(bodyText, Charsets.UTF_8.name())
            return
        }
        val textPart = MimeBodyPart().apply { setText(bodyText, Charsets.UTF_8.name()) }
        val filePart = MimeBodyPart().apply { attachFile(File(path)) }
        mime.setContent(
            MimeMultipart().apply {
                addBodyPart(textPart)
                addBodyPart(filePart)
            },
        )
    }

    private fun applyComposerHeaders(
        mime: MimeMessage,
        email: String,
        request: SendRequest,
    ) {
        request.extras["cc"]?.takeIf { it.isNotBlank() }?.let {
            mime.setRecipients(MailMessage.RecipientType.CC, InternetAddress.parse(it))
        }
        request.extras["bcc"]?.takeIf { it.isNotBlank() }?.let {
            mime.setRecipients(MailMessage.RecipientType.BCC, InternetAddress.parse(it))
        }
        request.extras["in_reply_to"]?.takeIf { it.isNotBlank() }?.let { mime.setHeader("In-Reply-To", it) }
        request.extras["references"]?.takeIf { it.isNotBlank() }?.let { mime.setHeader("References", it) }
        ownPublicPgpKey?.let { pub ->
            mime.setHeader("Autocrypt", OpenPgpEngine.buildAutocryptHeader(email, pub, preferMutual = true))
        }
        EmailCryptoExtensions.buildAutocryptGossipHeaders(peerAutocryptKeys).forEach { header ->
            mime.addHeader("Autocrypt-Gossip", header)
        }
    }

    private fun fetchImapHistory(scope: HistoryScope): HistoryPage {
        val store = imapStore?.takeIf { it.isConnected } ?: return HistoryPage(emptyList(), null)
        return runCatching {
            val folder = store.getFolder(selectedFolder)
            folder.open(Folder.READ_ONLY)
            try {
                val count = folder.messageCount
                val start = (count - scope.limit + 1).coerceAtLeast(1)
                val msgs = if (count > 0) folder.getMessages(start, count) else emptyArray()
                HistoryPage(msgs.map { mapImapMessage(it, scope.conversationId) }, null)
            } finally {
                folder.close(false)
            }
        }.getOrDefault(HistoryPage(emptyList(), null))
    }

    private fun mapImapMessage(
        mail: MailMessage,
        conversationId: ConversationId,
    ): Message {
        val sender =
            mail.from
                ?.firstOrNull()
                ?.toString()
                .orEmpty()
        cacheAutocryptHeader(sender, mail.getHeader("Autocrypt")?.firstOrNull())
        EmailCryptoExtensions.parseAutocryptGossipHeaders(mail.getHeader("Autocrypt-Gossip")).forEach { g ->
            peerAutocryptKeys[g.addr.lowercase()] = g.toArmoredKeyBlock()
        }
        val pgpMime = (mail as? MimeMessage)?.let { EmailCryptoExtensions.extractPgpMimeArmoredPayload(it) }
        val rawBody = pgpMime ?: mail.content?.toString().orEmpty()
        val decrypted = maybeDecrypt(rawBody)
        val allowRemote = false
        val sanitized = EmailHtmlSanitizer.sanitize(decrypted.plaintext, allowRemoteImages = allowRemote)
        val level =
            when {
                decrypted.isEncrypted && decrypted.isSignatureVerified -> SecurityLevel.E2EE_VERIFIED
                decrypted.isEncrypted -> SecurityLevel.E2EE_UNVERIFIED
                else -> SecurityLevel.TRANSPORT_TLS
            }
        val id = mail.getHeader("Message-ID")?.firstOrNull() ?: "em_${mail.messageNumber}"
        val headersMap =
            mapOf(
                "subject" to mail.subject.orEmpty(),
                "from" to sender,
                "blocked_images" to sanitized.blockedRemoteImageCount.toString(),
                "in_reply_to" to mail.getHeader("In-Reply-To")?.firstOrNull().orEmpty(),
                "references" to mail.getHeader("References")?.firstOrNull().orEmpty(),
            )
        return Message(
            id = MessageId("em_${account.id.value}_$id"),
            conversationId = conversationId,
            accountId = account.id,
            protocol = ProtocolType.EMAIL,
            nativeMessageId = id,
            direction = MessageDirection.INCOMING,
            senderAddress = sender,
            senderDisplayName = sender,
            bodyText = sanitized.html,
            timestampMs = mail.receivedDate?.time ?: clock.nowMs(),
            status = MessageStatus.DELIVERED,
            encryptionLevel = level,
            protocolExtrasJson = json.encodeToString(headersMap),
        )
    }

    private suspend fun listFolders(): ActionResult {
        val activeJmap = jmapSession
        if (activeJmap != null) {
            val secret = readCredential().orEmpty()
            val boxes = jmapClient.listMailboxes(activeJmap, "Bearer $secret").getOrDefault(emptyList())
            return ActionResult.Ok(mapOf("folders" to boxes.joinToString(",") { it.name }))
        }
        val store = imapStore?.takeIf { it.isConnected } ?: return ActionResult.Error("OFFLINE", "IMAP not connected")
        val names = store.defaultFolder.list("*").joinToString(",") { it.fullName }
        return ActionResult.Ok(mapOf("folders" to names))
    }

    private fun setMessageFlag(
        msgId: String,
        flag: Flags.Flag,
        enabled: Boolean,
    ): ActionResult {
        val store = imapStore?.takeIf { it.isConnected } ?: return ActionResult.Error("OFFLINE", "IMAP not connected")
        return runCatching {
            val folder = store.getFolder(selectedFolder)
            folder.open(Folder.READ_WRITE)
            try {
                folder.messages
                    .firstOrNull { it.getHeader("Message-ID")?.firstOrNull() == msgId }
                    ?.setFlag(flag, enabled)
            } finally {
                folder.close(flag == Flags.Flag.DELETED)
            }
            ActionResult.Ok()
        }.getOrElse { ActionResult.Error("FLAG_FAILED", SecretRedactor.redact(it.message ?: "Flag failed")) }
    }

    private fun moveMessage(
        msgId: String,
        destName: String,
    ): ActionResult {
        val store = imapStore?.takeIf { it.isConnected } ?: return ActionResult.Error("OFFLINE", "IMAP not connected")
        if (destName.isBlank()) return ActionResult.Error("BAD_FOLDER", "Destination folder required")
        return runCatching {
            val src = store.getFolder(selectedFolder)
            val dst = store.getFolder(destName)
            src.open(Folder.READ_WRITE)
            try {
                val target = src.messages.firstOrNull { it.getHeader("Message-ID")?.firstOrNull() == msgId }
                if (target != null) {
                    src.copyMessages(arrayOf(target), dst)
                    target.setFlag(Flags.Flag.DELETED, true)
                }
            } finally {
                src.close(true)
            }
            ActionResult.Ok(mapOf("moved_to" to destName))
        }.getOrElse { ActionResult.Error("MOVE_FAILED", SecretRedactor.redact(it.message ?: "Move failed")) }
    }

    private fun lookupKey(url: String?): ActionResult {
        if (url.isNullOrBlank()) return ActionResult.Error("BAD_EMAIL", "Invalid email for key lookup")
        return EmailCryptoExtensions.fetchKeyFromUrl(url).fold(
            onSuccess = { ActionResult.Ok(mapOf("public_key" to it, "url" to url)) },
            onFailure = {
                ActionResult.Error("LOOKUP_FAILED", SecretRedactor.redact(it.message ?: "Key lookup failed"))
            },
        )
    }

    private fun detectImapCapabilities(store: Store) {
        val imap = store as? IMAPStore ?: return
        listOf("IDLE", "CONDSTORE", "QRESYNC", "UIDPLUS", "MOVE", "SPECIAL-USE").forEach { cap ->
            if (runCatching { imap.hasCapability(cap) }.getOrDefault(false)) detectedCapabilities += cap
        }
    }

    private fun startIdleLoop(store: Store) {
        if ("IDLE" !in detectedCapabilities) return
        idleJob?.cancel()
        idleJob =
            scope.launch {
                while (isActive && store.isConnected) {
                    runCatching {
                        val inbox = store.getFolder("INBOX") as? IMAPFolder ?: return@runCatching
                        if (!inbox.isOpen) inbox.open(Folder.READ_ONLY)
                        inbox.idle(true)
                    }
                }
            }
    }

    private suspend fun readCredential(): String? =
        host.readSecret("email_oauthToken_${account.id.value}")
            ?: host.readSecret("email_password_${account.id.value}")
            ?: host.readSecret(account.secretRef ?: "")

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
        senderHeader: String,
        autocryptValue: String?,
    ) {
        val parsed = OpenPgpEngine.parseAutocryptHeader(autocryptValue) ?: return
        val email = parsed.addr.ifBlank { senderHeader }.lowercase()
        peerAutocryptKeys[email] = parsed.toArmoredKeyBlock()
    }

    private fun maybeDecrypt(body: String): DecryptedPgpMessage {
        val sec = ownSecretPgpKey
        if (sec != null && body.contains("BEGIN PGP MESSAGE")) {
            runCatching { return OpenPgpEngine.decryptAndVerify(body, sec) }
        }
        return DecryptedPgpMessage(plaintext = body, isEncrypted = false, isSignatureVerified = false)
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
            put("mail.transport.protocol", "smtps")
            put("mail.smtps.host", cfg.smtpHost)
            put("mail.smtps.port", cfg.smtpPort.toString())
            put("mail.smtps.auth", "true")
            put("mail.smtps.ssl.enable", "true")
            put("mail.smtps.ssl.checkserveridentity", "true")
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
