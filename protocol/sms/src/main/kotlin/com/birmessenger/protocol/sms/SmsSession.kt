package com.birmessenger.protocol.sms

import android.content.Context
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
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
import com.birmessenger.core.model.SmsEncryptionFormat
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/**
 * Self-contained SMS/MMS session supporting:
 * - Plain SMS/MMS (`SmsManager` + `FossifyOrg/mmslib`)
 * - SMSecure / Silence v3 encrypted text SMS (default)
 * - DekuSMS encrypted binary data SMS (per-contact selectable + auto-detect)
 */
class SmsSession(
    private val context: Context,
    private val account: Account,
    private val host: ProtocolHost,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
) : ProtocolSession {
    override val accountId: AccountId = account.id

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val _state = MutableStateFlow(ConnectionState.OFFLINE)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = EVENT_BUFFER_CAPACITY)
    override val events: Flow<ProtocolEvent> = _events.asSharedFlow()

    private val multipartBuffer = MultipartSmsBuffer()
    private val messageCounter = AtomicInteger(1)
    private var collectorJob: Job? = null
    private var identityKeyPair: SmsX25519KeyPair? = null

    override suspend fun connect(trigger: ConnectTrigger) {
        identityKeyPair = loadOrGenerateIdentityKeys()
        collectorJob?.cancel()
        collectorJob =
            scope.launch {
                SmsIncomingBus.events.collect { event ->
                    handleIncomingEvent(event)
                }
            }
        val status = if (DefaultSmsRoleHelper.isDefaultSmsApp(context)) "Default SMS active" else "Not default SMS app"
        updateState(ConnectionState.ONLINE, status)
    }

    override suspend fun disconnect() {
        collectorJob?.cancel()
        collectorJob = null
        updateState(ConnectionState.OFFLINE, "Disconnected")
    }

    override suspend fun onNetworkChanged(
        available: Boolean,
        isMetered: Boolean,
    ) {
        // SMS uses cellular radio, independent of IP connectivity.
    }

    override suspend fun onPowerStateChanged(
        dozeMode: Boolean,
        screenOn: Boolean,
    ) {
        // Broadcast receivers wake independently of Doze.
    }

    override suspend fun sendMessage(request: SendRequest): SendResult {
        val formatName = request.extras["sms_format"] ?: SmsEncryptionFormat.SMSECURE_V3.name
        val requestedFormat =
            SmsEncryptionFormat.entries.firstOrNull { it.name == formatName }
                ?: SmsEncryptionFormat.SMSECURE_V3
        val peerPubB64 = request.extras["peer_x25519_pub"]
        val mustEncrypt = request.minimumSecurityLevel >= SecurityLevel.E2EE_UNVERIFIED

        if (mustEncrypt && (requestedFormat == SmsEncryptionFormat.PLAINTEXT_ONLY || peerPubB64.isNullOrBlank())) {
            return SendResult.Failed(
                code = "ENCRYPTION_UNAVAILABLE",
                message = "No encrypted SMS session key for ${request.nativeTarget}; refusing plain SMS.",
                retryable = false,
                encryptionUnavailable = true,
            )
        }

        return withContext(dispatchers.io) {
            runCatching {
                val manager = resolveSmsManager()
                val keyPair = identityKeyPair ?: loadOrGenerateIdentityKeys().also { identityKeyPair = it }
                when {
                    !peerPubB64.isNullOrBlank() && requestedFormat == SmsEncryptionFormat.DEKUSMS -> {
                        val peerPub = Base64.getDecoder().decode(peerPubB64)
                        val frame = DekuSmsWire.encodeEncryptedMessage(request.bodyText, keyPair, peerPub)
                        manager.sendDataMessage(
                            request.nativeTarget,
                            null,
                            DekuSmsWire.DATA_SMS_PORT,
                            frame,
                            null,
                            null,
                        )
                        SendResult.Sent(
                            nativeMessageId = "sms_dk_${request.localMessageId.value}",
                            serverTimestampMs = clock.nowMs(),
                            encryptionLevel = SecurityLevel.E2EE_UNVERIFIED,
                        )
                    }
                    !peerPubB64.isNullOrBlank() && requestedFormat != SmsEncryptionFormat.PLAINTEXT_ONLY -> {
                        val peerPub = Base64.getDecoder().decode(peerPubB64)
                        val idByte = (messageCounter.getAndIncrement() and BYTE_MASK).toByte()
                        val parts = SmsSecureV3Wire.encryptToSmsParts(request.bodyText, keyPair, peerPub, idByte)
                        parts.forEach { part ->
                            manager.sendTextMessage(request.nativeTarget, null, part, null, null)
                        }
                        SendResult.Sent(
                            nativeMessageId = "sms_sc_${request.localMessageId.value}",
                            serverTimestampMs = clock.nowMs(),
                            encryptionLevel = SecurityLevel.E2EE_UNVERIFIED,
                        )
                    }
                    else -> {
                        val divided = manager.divideMessage(request.bodyText)
                        manager.sendMultipartTextMessage(request.nativeTarget, null, divided, null, null)
                        SendResult.Sent(
                            nativeMessageId = "sms_pt_${request.localMessageId.value}",
                            serverTimestampMs = clock.nowMs(),
                            encryptionLevel = SecurityLevel.PLAINTEXT,
                        )
                    }
                }
            }.getOrElse { err ->
                SendResult.Failed(
                    code = "SMS_SEND_FAILED",
                    message = SecretRedactor.redact(err.message ?: "SMS send failed"),
                    retryable = true,
                )
            }
        }
    }

    override suspend fun fetchHistory(
        scope: HistoryScope,
        cursor: String?,
    ): HistoryPage =
        withContext(dispatchers.io) {
            val result = mutableListOf<Message>()
            runCatching {
                val uri = Uri.parse("content://sms/inbox")
                val projection = arrayOf("_id", "address", "body", "date")
                context.contentResolver
                    .query(uri, projection, "address = ?", arrayOf(scope.nativeConversationId), "date DESC")
                    ?.use { c ->
                        while (c.moveToNext() && result.size < scope.limit) {
                            val id = c.getLong(0)
                            val addr = c.getString(1).orEmpty()
                            val body = c.getString(2).orEmpty()
                            val ts = c.getLong(3)
                            result +=
                                Message(
                                    id = MessageId("sms_${account.id.value}_$id"),
                                    conversationId = scope.conversationId,
                                    accountId = account.id,
                                    protocol = ProtocolType.SMS,
                                    nativeMessageId = id.toString(),
                                    direction = MessageDirection.INCOMING,
                                    senderAddress = addr,
                                    senderDisplayName = addr,
                                    bodyText = body,
                                    timestampMs = ts,
                                    status = MessageStatus.DELIVERED,
                                    encryptionLevel = SecurityLevel.PLAINTEXT,
                                )
                        }
                    }
            }
            HistoryPage(result.reversed(), null)
        }

    override suspend fun performAction(action: ProtocolAction): ActionResult =
        ActionResult.Error("UNSUPPORTED_ACTION", "Not supported on SMS")

    private suspend fun handleIncomingEvent(event: IncomingSmsEvent) {
        val kp = identityKeyPair ?: loadOrGenerateIdentityKeys().also { identityKeyPair = it }
        when (event) {
            is IncomingSmsEvent.Text -> handleIncomingText(event, kp)
            is IncomingSmsEvent.Binary -> handleIncomingBinary(event, kp)
        }
    }

    private fun handleIncomingText(
        event: IncomingSmsEvent.Text,
        kp: SmsX25519KeyPair,
    ) {
        val stripped = SmsSecureV3Wire.stripPrefix(event.body)
        if (stripped != null && stripped.first == SmsSecureMessageType.SECURE) {
            val assembled = multipartBuffer.addPart(event.sender, stripped.second) ?: return
            val plaintext =
                runCatching { SmsSecureV3Wire.decryptFromPayload(assembled, kp.privateKeyBytes) }.getOrNull()
                    ?: return
            emitIncoming(event.sender, plaintext, event.timestampMs, SecurityLevel.E2EE_UNVERIFIED)
        } else {
            emitIncoming(event.sender, event.body, event.timestampMs, SecurityLevel.PLAINTEXT)
        }
    }

    private fun handleIncomingBinary(
        event: IncomingSmsEvent.Binary,
        kp: SmsX25519KeyPair,
    ) {
        if (!DekuSmsWire.isDekuFrame(event.data)) return
        val decoded =
            runCatching { DekuSmsWire.decodeEncryptedMessage(event.data, kp.privateKeyBytes) }.getOrNull()
                ?: return
        emitIncoming(event.sender, decoded.second, event.timestampMs, SecurityLevel.E2EE_UNVERIFIED)
    }

    private fun emitIncoming(
        sender: String,
        body: String,
        timestampMs: Long,
        level: SecurityLevel,
    ) {
        val convId = ConversationId("sms_${account.id.value}_$sender")
        val msgId = "in_${timestampMs}_${messageCounter.getAndIncrement()}"
        _events.tryEmit(
            ProtocolEvent.MessageReceived(
                Message(
                    id = MessageId("sms_${account.id.value}_$msgId"),
                    conversationId = convId,
                    accountId = account.id,
                    protocol = ProtocolType.SMS,
                    nativeMessageId = msgId,
                    direction = MessageDirection.INCOMING,
                    senderAddress = sender,
                    senderDisplayName = sender,
                    bodyText = body,
                    timestampMs = timestampMs,
                    status = MessageStatus.DELIVERED,
                    encryptionLevel = level,
                ),
            ),
        )
    }

    private suspend fun loadOrGenerateIdentityKeys(): SmsX25519KeyPair {
        val privRef = "sms_x25519_priv_${account.id.value}"
        val pubRef = "sms_x25519_pub_${account.id.value}"
        val privB64 = host.readSecret(privRef)
        val pubB64 = host.readSecret(pubRef)
        if (!privB64.isNullOrBlank() && !pubB64.isNullOrBlank()) {
            return SmsX25519KeyPair(
                publicKeyBytes = Base64.getDecoder().decode(pubB64),
                privateKeyBytes = Base64.getDecoder().decode(privB64),
            )
        }
        val generated = SmsE2eeCipher.generateKeyPair()
        host.writeSecret(privRef, Base64.getEncoder().encodeToString(generated.privateKeyBytes))
        host.writeSecret(pubRef, Base64.getEncoder().encodeToString(generated.publicKeyBytes))
        return generated
    }

    @Suppress("DEPRECATION")
    private fun resolveSmsManager(): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java)
        } else {
            SmsManager.getDefault()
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
        private const val BYTE_MASK = 0xFF
    }
}
