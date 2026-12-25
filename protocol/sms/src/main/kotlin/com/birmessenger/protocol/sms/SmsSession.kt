package com.birmessenger.protocol.sms

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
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
import com.birmessenger.core.protocol.ProtocolSession
import com.birmessenger.core.protocol.SendRequest
import com.birmessenger.core.protocol.SendResult
import com.birmessenger.core.security.AppLockPreferences
import com.klinker.android.send_message.Settings
import com.klinker.android.send_message.Transaction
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
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import com.klinker.android.send_message.Message as MmsMessage

/**
 * Self-contained SMS/MMS session supporting:
 * - Plain SMS/MMS (`SmsManager` + Fossify `mmslib`), multi-SIM `subscriptionId`, delivery/sent reports
 * - Signal Double Ratchet E2EE over **SMSecure/Silence v3** (text multipart) AND **DekuSMS** (data SMS port 10900)
 * - Encrypted MMS attachments (AES-256-GCM blob + Signal-ratchet key envelope)
 * - Local number blocking and paginated `content://sms` + `content://mms` history import
 */
class SmsSession(
    private val context: Context,
    private val account: Account,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
    private val appLockPreferences: AppLockPreferences? = null,
) : ProtocolSession {
    override val accountId: AccountId = account.id

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(ConnectionState.OFFLINE)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = EVENT_BUFFER_CAPACITY)
    override val events: Flow<ProtocolEvent> = _events.asSharedFlow()

    private val multipartBuffer = MultipartSmsBuffer()
    private val binaryBuffer = BinarySmsChunkBuffer()
    private val contactFormats = ConcurrentHashMap<String, SmsEncryptionFormat>()
    private val messageCounter = AtomicInteger(1)
    private var collectorJob: Job? = null
    private var ratchetEngine: SignalSmsRatchetEngine? = null

    override suspend fun connect(trigger: ConnectTrigger) {
        ensureRatchetEngine()
        collectorJob?.cancel()
        collectorJob =
            scope.launch {
                SmsIncomingBus.events.collect { event -> handleIncomingEvent(event) }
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
        // SMS uses cellular radio independently of IP connectivity.
    }

    override suspend fun onPowerStateChanged(
        dozeMode: Boolean,
        screenOn: Boolean,
    ) {
        // Broadcast receivers wake independently of Doze.
    }

    override suspend fun sendMessage(request: SendRequest): SendResult {
        val engine = ensureRatchetEngine()
        val format = resolveFormat(request)
        val hasSession = engine.hasSession(request.nativeTarget)
        val mustEncrypt = request.minimumSecurityLevel >= SecurityLevel.E2EE_UNVERIFIED
        if (mustEncrypt && (format == SmsEncryptionFormat.PLAINTEXT_ONLY || !hasSession)) {
            return SendResult.Failed(
                code = "ENCRYPTION_UNAVAILABLE",
                message = "No active encrypted SMS session for ${request.nativeTarget}; refusing plain SMS.",
                retryable = false,
                encryptionUnavailable = true,
            )
        }
        return withContext(dispatchers.io) {
            runCatching {
                val subId = request.extras["subscription_id"]?.toIntOrNull()
                if (!request.attachmentLocalPath.isNullOrBlank() || request.nativeTarget.contains(',')) {
                    sendMms(request, engine, hasSession && format != SmsEncryptionFormat.PLAINTEXT_ONLY, subId)
                } else {
                    sendSmsTextOrData(request, engine, format, hasSession, subId)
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
            val offset = cursor?.toIntOrNull() ?: 0
            val smsRows = querySmsRows(scope, offset)
            val mmsRows = queryMmsRows(scope)
            val combined = (smsRows + mmsRows).sortedBy { it.timestampMs }.takeLast(scope.limit)
            val next = if (smsRows.size >= scope.limit) (offset + scope.limit).toString() else null
            HistoryPage(combined, next)
        }

    override suspend fun performAction(action: ProtocolAction): ActionResult =
        when (action) {
            is ProtocolAction.Custom -> handleCustomAction(action)
            else -> ActionResult.Error("UNSUPPORTED_ACTION", "Not supported on SMS")
        }

    private suspend fun handleCustomAction(action: ProtocolAction.Custom): ActionResult {
        val engine = ensureRatchetEngine()
        val peer = action.params["peer"].orEmpty()
        return when (action.actionId) {
            "initiate_key_exchange" -> initiateKeyExchange(engine, peer, action.params["format"])
            "end_session" -> endEncryptedSession(engine, peer, action.params["format"])
            "get_safety_number" -> {
                val sn =
                    engine.safetyNumber(peer)
                        ?: return ActionResult.Error("NO_SESSION", "No encrypted session with $peer")
                ActionResult.Ok(mapOf("safety_number" to sn))
            }
            "set_format" -> {
                val fmt =
                    SmsEncryptionFormat.entries.firstOrNull { it.name == action.params["format"] }
                        ?: return ActionResult.Error("BAD_FORMAT", "Unknown SMS format")
                contactFormats[peer] = fmt
                ActionResult.Ok(mapOf("format" to fmt.name))
            }
            "block_number" -> {
                appLockPreferences?.blockNumber(peer)
                ActionResult.Ok()
            }
            "unblock_number" -> {
                appLockPreferences?.unblockNumber(peer)
                ActionResult.Ok()
            }
            else -> ActionResult.Error("UNSUPPORTED_ACTION", "Unknown SMS action: ${action.actionId}")
        }
    }

    private suspend fun initiateKeyExchange(
        engine: SignalSmsRatchetEngine,
        peer: String,
        formatRaw: String?,
    ): ActionResult =
        withContext(dispatchers.io) {
            if (peer.isBlank()) return@withContext ActionResult.Error("BAD_PEER", "Phone number required")
            val format =
                SmsEncryptionFormat.entries.firstOrNull { it.name == formatRaw }
                    ?: contactFormats[peer]
                    ?: SmsEncryptionFormat.SMSECURE_V3
            val bundle = engine.exportPreKeyBundle()
            val manager = resolveSmsManager(null)
            val idByte = (messageCounter.getAndIncrement() and BYTE_MASK).toByte()
            runCatching {
                if (format == SmsEncryptionFormat.DEKUSMS) {
                    DekuSmsWire.encodeKeyExchangeFrames(bundle, idByte).forEach { frame ->
                        manager.sendDataMessage(peer, null, DekuSmsWire.DATA_SMS_PORT, frame, null, null)
                    }
                } else {
                    SmsSecureV3Wire.encodeKeyExchangeParts(bundle, idByte).forEach { part ->
                        manager.sendTextMessage(peer, null, part, null, null)
                    }
                }
                ActionResult.Ok(mapOf("format" to format.name))
            }.getOrElse { ActionResult.Error("KX_FAILED", SecretRedactor.redact(it.message ?: "Key exchange failed")) }
        }

    private suspend fun endEncryptedSession(
        engine: SignalSmsRatchetEngine,
        peer: String,
        formatRaw: String?,
    ): ActionResult =
        withContext(dispatchers.io) {
            engine.endSession(peer)
            val idByte = (messageCounter.getAndIncrement() and BYTE_MASK).toByte()
            val manager = resolveSmsManager(null)
            val format =
                SmsEncryptionFormat.entries.firstOrNull { it.name == formatRaw }
                    ?: contactFormats[peer]
                    ?: SmsEncryptionFormat.SMSECURE_V3
            runCatching {
                if (format == SmsEncryptionFormat.DEKUSMS) {
                    val endFrames =
                        DekuSmsWire.encodeSignalFrames(DekuSmsPacketType.END_SESSION, byteArrayOf(0), idByte)
                    endFrames.forEach { f ->
                        manager.sendDataMessage(peer, null, DekuSmsWire.DATA_SMS_PORT, f, null, null)
                    }
                } else {
                    manager.sendTextMessage(peer, null, SmsSecureV3Wire.encodeEndSessionPart(idByte), null, null)
                }
                ActionResult.Ok()
            }.getOrElse { ActionResult.Error("END_FAILED", SecretRedactor.redact(it.message ?: "End failed")) }
        }

    private fun sendSmsTextOrData(
        request: SendRequest,
        engine: SignalSmsRatchetEngine,
        format: SmsEncryptionFormat,
        hasSession: Boolean,
        subId: Int?,
    ): SendResult {
        val manager = resolveSmsManager(subId)
        val sentPi = buildStatusPendingIntent(request.localMessageId.value, delivered = false)
        val delivPi = buildStatusPendingIntent(request.localMessageId.value, delivered = true)
        val idByte = (messageCounter.getAndIncrement() and BYTE_MASK).toByte()
        return when {
            hasSession && format == SmsEncryptionFormat.DEKUSMS -> {
                val frames =
                    DekuSmsWire.encodeSignalMessageFrames(engine, request.nativeTarget, request.bodyText, idByte)
                frames.forEachIndexed { idx, frame ->
                    manager.sendDataMessage(
                        request.nativeTarget,
                        null,
                        DekuSmsWire.DATA_SMS_PORT,
                        frame,
                        if (idx == frames.lastIndex) sentPi else null,
                        if (idx == frames.lastIndex) delivPi else null,
                    )
                }
                SendResult.Sent("sms_dk_${request.localMessageId.value}", clock.nowMs(), SecurityLevel.E2EE_UNVERIFIED)
            }
            hasSession && format != SmsEncryptionFormat.PLAINTEXT_ONLY -> {
                val parts = SmsSecureV3Wire.encryptSignalToParts(engine, request.nativeTarget, request.bodyText, idByte)
                parts.forEachIndexed { idx, part ->
                    manager.sendTextMessage(
                        request.nativeTarget,
                        null,
                        part,
                        if (idx == parts.lastIndex) sentPi else null,
                        if (idx == parts.lastIndex) delivPi else null,
                    )
                }
                SendResult.Sent("sms_sc_${request.localMessageId.value}", clock.nowMs(), SecurityLevel.E2EE_UNVERIFIED)
            }
            else -> {
                val divided = manager.divideMessage(request.bodyText)
                val sentIntents = ArrayList(divided.indices.map { if (it == divided.lastIndex) sentPi else null })
                val delivIntents =
                    ArrayList(
                        divided.indices.map {
                            if (it == divided.lastIndex) delivPi else null
                        },
                    )
                manager.sendMultipartTextMessage(request.nativeTarget, null, divided, sentIntents, delivIntents)
                SendResult.Sent("sms_pt_${request.localMessageId.value}", clock.nowMs(), SecurityLevel.PLAINTEXT)
            }
        }
    }

    private fun sendMms(
        request: SendRequest,
        engine: SignalSmsRatchetEngine,
        encryptAttachment: Boolean,
        subId: Int?,
    ): SendResult {
        val recipients =
            request.nativeTarget
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        val settings =
            Settings().apply {
                useSystemSending = true
                group = recipients.size > 1
                deliveryReports = true
                if (subId != null) subscriptionId = subId
            }
        val mmsMsg = MmsMessage(request.bodyText, recipients.toTypedArray())
        val attachPath = request.attachmentLocalPath
        var level = SecurityLevel.PLAINTEXT
        if (!attachPath.isNullOrBlank()) {
            val rawBytes = File(attachPath).readBytes()
            val mime = request.attachmentMimeType ?: "application/octet-stream"
            val name = request.attachmentFileName ?: File(attachPath).name
            if (encryptAttachment && recipients.size == 1) {
                val blob = SmsEncryptedMmsCodec.encrypt(rawBytes)
                val meta = "mmskey:${blob.keyB64}:${blob.ivB64}:${blob.sha256Hex}"
                val idByte = (messageCounter.getAndIncrement() and BYTE_MASK).toByte()
                val keyParts = SmsSecureV3Wire.encryptSignalToParts(engine, recipients.first(), meta, idByte)
                val manager = resolveSmsManager(subId)
                keyParts.forEach { p -> manager.sendTextMessage(recipients.first(), null, p, null, null) }
                mmsMsg.addMedia(blob.ciphertext, "application/octet-stream", "$name.enc")
                level = SecurityLevel.E2EE_UNVERIFIED
            } else {
                mmsMsg.addMedia(rawBytes, mime, name)
            }
        }
        Transaction(context, settings).sendNewMessage(mmsMsg)
        return SendResult.Sent("mms_${request.localMessageId.value}", clock.nowMs(), level)
    }

    private suspend fun handleIncomingEvent(event: IncomingSmsEvent) {
        val engine = ensureRatchetEngine()
        when (event) {
            is IncomingSmsEvent.Text -> if (!isBlocked(event.sender)) handleIncomingText(event, engine)
            is IncomingSmsEvent.Binary -> if (!isBlocked(event.sender)) handleIncomingBinary(event, engine)
            is IncomingSmsEvent.Mms ->
                if (!isBlocked(event.sender)) {
                    emitIncoming(event.sender, event.body, event.timestampMs, SecurityLevel.PLAINTEXT)
                }
            is IncomingSmsEvent.DeliveryStatus -> {
                val st = if (event.ok) MessageStatus.DELIVERED else MessageStatus.FAILED
                _events.tryEmit(ProtocolEvent.MessageStatusUpdated(MessageId(event.messageId), st))
            }
        }
    }

    private fun handleIncomingText(
        event: IncomingSmsEvent.Text,
        engine: SignalSmsRatchetEngine,
    ) {
        val stripped = SmsSecureV3Wire.stripPrefix(event.body)
        if (stripped == null) {
            emitIncoming(event.sender, event.body, event.timestampMs, SecurityLevel.PLAINTEXT)
            return
        }
        val (type, body) = stripped
        val assembled = multipartBuffer.addPart(event.sender, body) ?: return
        when (type) {
            SmsSecureMessageType.KEY_EXCHANGE -> {
                val bundle = runCatching { SmsSecureV3Wire.decodeKeyExchangePayload(assembled) }.getOrNull() ?: return
                runCatching { engine.processRemotePreKeyBundle(event.sender, bundle) }
                emitIncoming(
                    event.sender,
                    "[Encrypted SMSecure v3 session established]",
                    event.timestampMs,
                    SecurityLevel.E2EE_UNVERIFIED,
                )
            }
            SmsSecureMessageType.END_SESSION -> {
                engine.endSession(event.sender)
                emitIncoming(event.sender, "[Encrypted SMS session ended]", event.timestampMs, SecurityLevel.PLAINTEXT)
            }
            SmsSecureMessageType.PREKEY, SmsSecureMessageType.SECURE -> {
                val plain =
                    runCatching { SmsSecureV3Wire.decryptSignalPayload(engine, event.sender, type, assembled) }
                        .getOrNull() ?: return
                emitIncoming(event.sender, plain, event.timestampMs, SecurityLevel.E2EE_UNVERIFIED)
            }
            else -> Unit
        }
    }

    private fun handleIncomingBinary(
        event: IncomingSmsEvent.Binary,
        engine: SignalSmsRatchetEngine,
    ) {
        val assembled = binaryBuffer.addChunk(event.sender, event.data) ?: return
        when (assembled.type) {
            DekuSmsPacketType.KEY_EXCHANGE -> {
                val raw = String(assembled.payload, Charsets.UTF_8)
                val bundle = runCatching { json.decodeFromString<SmsKeyExchangeBundle>(raw) }.getOrNull() ?: return
                runCatching { engine.processRemotePreKeyBundle(event.sender, bundle) }
                contactFormats[event.sender] = SmsEncryptionFormat.DEKUSMS
                emitIncoming(
                    event.sender,
                    "[Encrypted DekuSMS session established]",
                    event.timestampMs,
                    SecurityLevel.E2EE_UNVERIFIED,
                )
            }
            DekuSmsPacketType.END_SESSION -> engine.endSession(event.sender)
            DekuSmsPacketType.PREKEY_MSG, DekuSmsPacketType.ENCRYPTED_MSG -> {
                val pkt =
                    SignalEncryptedPacket(
                        isPreKeyMessage = assembled.type == DekuSmsPacketType.PREKEY_MSG,
                        ciphertext = assembled.payload,
                    )
                val plain =
                    runCatching { String(engine.decrypt(event.sender, pkt), Charsets.UTF_8) }.getOrNull() ?: return
                emitIncoming(event.sender, plain, event.timestampMs, SecurityLevel.E2EE_UNVERIFIED)
            }
        }
    }

    private fun querySmsRows(
        scope: HistoryScope,
        offset: Int,
    ): List<Message> {
        val result = mutableListOf<Message>()
        runCatching {
            val uri = Uri.parse("content://sms")
            val projection = arrayOf("_id", "address", "body", "date", "type")
            context.contentResolver
                .query(uri, projection, "address = ?", arrayOf(scope.nativeConversationId), "date DESC")
                ?.use { c ->
                    if (offset > 0 && !c.moveToPosition(offset - 1)) return@use
                    while (c.moveToNext() && result.size < scope.limit) {
                        val id = c.getLong(0)
                        val addr = c.getString(1).orEmpty()
                        val body = c.getString(2).orEmpty()
                        val ts = c.getLong(3)
                        val type = c.getInt(4)
                        result +=
                            Message(
                                id = MessageId("sms_${account.id.value}_$id"),
                                conversationId = scope.conversationId,
                                accountId = account.id,
                                protocol = ProtocolType.SMS,
                                nativeMessageId = id.toString(),
                                direction =
                                    if (type == SMS_TYPE_SENT) {
                                        MessageDirection.OUTGOING
                                    } else {
                                        MessageDirection.INCOMING
                                    },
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
        return result
    }

    private fun queryMmsRows(scope: HistoryScope): List<Message> {
        val result = mutableListOf<Message>()
        runCatching {
            val uri = Uri.parse("content://mms")
            val projection = arrayOf("_id", "date", "sub")
            context.contentResolver.query(uri, projection, null, null, "date DESC")?.use { c ->
                while (c.moveToNext() && result.size < MMS_QUERY_LIMIT) {
                    val id = c.getLong(0)
                    val ts = c.getLong(1) * MS_PER_SEC
                    val sub = c.getString(2)?.takeIf { it.isNotBlank() } ?: "[MMS]"
                    result +=
                        Message(
                            id = MessageId("mms_${account.id.value}_$id"),
                            conversationId = scope.conversationId,
                            accountId = account.id,
                            protocol = ProtocolType.SMS,
                            nativeMessageId = "mms_$id",
                            direction = MessageDirection.INCOMING,
                            senderAddress = scope.nativeConversationId,
                            senderDisplayName = scope.nativeConversationId,
                            bodyText = sub,
                            timestampMs = ts,
                            status = MessageStatus.DELIVERED,
                            encryptionLevel = SecurityLevel.PLAINTEXT,
                        )
                }
            }
        }
        return result
    }

    private fun resolveFormat(request: SendRequest): SmsEncryptionFormat {
        val raw = request.extras["sms_format"] ?: contactFormats[request.nativeTarget]?.name
        return SmsEncryptionFormat.entries.firstOrNull { it.name == raw } ?: SmsEncryptionFormat.SMSECURE_V3
    }

    private fun isBlocked(sender: String): Boolean = appLockPreferences?.isBlocked(sender) == true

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

    private fun ensureRatchetEngine(): SignalSmsRatchetEngine {
        ratchetEngine?.let { return it }
        val stateFile =
            File(context.noBackupFilesDir, "sms_signal/${account.identityId.value}/${account.id.value}.json")
        val store = FileSignalProtocolStore.loadOrCreate(stateFile)
        val created = SignalSmsRatchetEngine(account.address, store)
        ratchetEngine = created
        return created
    }

    private fun buildStatusPendingIntent(
        messageId: String,
        delivered: Boolean,
    ): PendingIntent {
        val action = if (delivered) SmsStatusReceiver.ACTION_SMS_DELIVERED else SmsStatusReceiver.ACTION_SMS_SENT
        val intent =
            Intent(context, SmsStatusReceiver::class.java)
                .setAction(action)
                .putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, messageId)
        val reqCode = (messageId + action).hashCode()
        return PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    @Suppress("DEPRECATION")
    private fun resolveSmsManager(subscriptionId: Int?): SmsManager {
        val base =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                SmsManager.getDefault()
            }
        return if (subscriptionId != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            base.createForSubscriptionId(subscriptionId)
        } else if (subscriptionId != null) {
            SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
        } else {
            base
        }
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
        private const val SMS_TYPE_SENT = 2
        private const val MMS_QUERY_LIMIT = 20
        private const val MS_PER_SEC = 1000L
    }
}
