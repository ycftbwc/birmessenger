package com.birmessenger.protocol.deltachat

import android.content.Context
import com.birmessenger.core.common.AppClock
import com.birmessenger.core.common.AppDispatchers
import com.birmessenger.core.common.SecretRedactor
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.ConversationKind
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

@Serializable
private data class DeltaChatAccountConfig(
    val setupUri: String = "",
    val email: String = "",
    val displayName: String = "",
)

/**
 * Self-contained Delta Chat session backed by `chatmail/core v2.73.0` JSON-RPC 2.0.
 * Strictly separate from normal Email (`ProtocolType.DELTA_CHAT`).
 * Supports Autocrypt E2EE, chatlist sync, SecureJoin QR, verified groups, broadcasts,
 * disappearing messages, media/voice notes, core backup/multi-device QR, location, and Webxdc updates.
 */
class DeltaChatSession(
    private val context: Context,
    private val account: Account,
    private val host: ProtocolHost,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
) : ProtocolSession {
    override val accountId: AccountId = account.id

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(ConnectionState.OFFLINE)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = EVENT_BUFFER_CAPACITY)
    override val events: Flow<ProtocolEvent> = _events.asSharedFlow()

    private val rpcClient =
        DeltaChatRpcClient(
            context = context,
            identityId = account.identityId,
            accountId = account.id,
            dispatchers = dispatchers,
        )
    private var dcAccountId: Int? = null
    private var eventJob: Job? = null

    override suspend fun connect(trigger: ConnectTrigger) {
        updateState(ConnectionState.CONNECTING, "Starting Delta Chat core ($trigger)")
        withContext(dispatchers.io) {
            rpcClient.start().onFailure { err ->
                val safe = SecretRedactor.redact(err.message ?: "Delta Chat binary launch failed")
                updateState(ConnectionState.ERROR, safe)
                _events.tryEmit(ProtocolEvent.ErrorOccurred(accountId, "DC_START_FAILED", safe, false))
                return@withContext
            }
            runCatching {
                val cfg =
                    runCatching { json.decodeFromString<DeltaChatAccountConfig>(account.configJson) }
                        .getOrDefault(DeltaChatAccountConfig())
                val id = ensureRpcAccount()
                dcAccountId = id
                configureIfNeeded(id, cfg)
                rpcClient.call("start_io", listOf(JsonPrimitive(id)))
                syncChatList(id)
                updateState(ConnectionState.ONLINE, "Delta Chat core active")
                startEventLoop()
            }.onFailure { err ->
                updateState(ConnectionState.ERROR, SecretRedactor.redact(err.message ?: "Delta Chat setup failed"))
            }
        }
    }

    override suspend fun disconnect() {
        eventJob?.cancel()
        eventJob = null
        dcAccountId?.let { id -> runCatching { rpcClient.call("stop_io", listOf(JsonPrimitive(id))) } }
        rpcClient.close()
        updateState(ConnectionState.OFFLINE, "Disconnected")
    }

    override suspend fun onNetworkChanged(
        available: Boolean,
        isMetered: Boolean,
    ) {
        if (available && dcAccountId != null && rpcClient.isRunning()) {
            runCatching { rpcClient.call("maybe_network") }
        }
    }

    override suspend fun onPowerStateChanged(
        dozeMode: Boolean,
        screenOn: Boolean,
    ) {
        // chatmail/core manages IMAP IDLE / Push backoff natively.
    }

    override suspend fun sendMessage(request: SendRequest): SendResult {
        val id = dcAccountId ?: return SendResult.Failed("OFFLINE", "Delta Chat core not connected", true)
        val chatId = request.nativeTarget.toIntOrNull() ?: return SendResult.Failed("INVALID_CHAT", "Bad chatId", false)
        return withContext(dispatchers.io) {
            val level = resolveChatSecurityLevel(id, chatId)
            if (level < request.minimumSecurityLevel) {
                return@withContext SendResult.Failed(
                    code = "ENCRYPTION_UNAVAILABLE",
                    message = "Chat security ($level) is below required (${request.minimumSecurityLevel})",
                    retryable = false,
                    encryptionUnavailable = true,
                )
            }
            val msgObj =
                buildJsonObject {
                    if (request.bodyText.isNotBlank()) put("text", request.bodyText)
                    if (!request.attachmentLocalPath.isNullOrBlank()) {
                        put("file", request.attachmentLocalPath)
                        put("viewtype", viewTypeForMime(request.attachmentMimeType, request.attachmentDurationMs))
                    }
                    request.replyToNativeId?.toIntOrNull()?.let { put("quotedMessageId", it) }
                }
            rpcClient
                .call("send_msg", listOf(JsonPrimitive(id), JsonPrimitive(chatId), msgObj))
                .fold(
                    onSuccess = { res ->
                        val nativeId = res?.jsonPrimitive?.content ?: "dc_${request.localMessageId.value}"
                        SendResult.Sent(nativeId, clock.nowMs(), level)
                    },
                    onFailure = { err ->
                        SendResult.Failed("DC_SEND_FAILED", SecretRedactor.redact(err.message ?: "Send failed"), true)
                    },
                )
        }
    }

    override suspend fun fetchHistory(
        scope: HistoryScope,
        cursor: String?,
    ): HistoryPage {
        val id = dcAccountId ?: return HistoryPage(emptyList(), null)
        val chatId = scope.nativeConversationId.toIntOrNull() ?: return HistoryPage(emptyList(), null)
        return withContext(dispatchers.io) {
            val msgIds =
                rpcClient
                    .call(
                        "get_message_ids",
                        listOf(JsonPrimitive(id), JsonPrimitive(chatId), JsonPrimitive(0), JsonPrimitive(0)),
                    ).getOrNull()
                    ?.jsonArray
                    ?.takeLast(scope.limit)
                    .orEmpty()
            val mapped =
                msgIds.mapNotNull { el ->
                    el.jsonPrimitive.intOrNull?.let { fetchSingleMessage(id, it, scope.conversationId) }
                }
            HistoryPage(mapped, null)
        }
    }

    override suspend fun performAction(action: ProtocolAction): ActionResult {
        val id = dcAccountId ?: return ActionResult.Error("OFFLINE", "Delta Chat core not connected")
        return withContext(dispatchers.io) {
            when (action) {
                is ProtocolAction.MarkRead ->
                    callWithMsgId(action.nativeMessageId) { mid ->
                        val ids = buildJsonArray { add(JsonPrimitive(mid)) }
                        rpcClient.call("markseen_msgs", listOf(JsonPrimitive(id), ids))
                    }
                is ProtocolAction.React ->
                    callWithMsgId(action.nativeMessageId) { mid ->
                        val emojis = buildJsonArray { add(JsonPrimitive(action.emoji)) }
                        rpcClient.call("send_reaction", listOf(JsonPrimitive(id), JsonPrimitive(mid), emojis))
                    }
                is ProtocolAction.Retract ->
                    callWithMsgId(action.nativeMessageId) { mid ->
                        val ids = buildJsonArray { add(JsonPrimitive(mid)) }
                        rpcClient.call("delete_messages", listOf(JsonPrimitive(id), ids))
                    }
                is ProtocolAction.Edit ->
                    callWithMsgId(action.nativeMessageId) { mid ->
                        val params = listOf(JsonPrimitive(id), JsonPrimitive(mid), JsonPrimitive(action.newBodyText))
                        rpcClient.call("send_edit_request", params)
                    }
                is ProtocolAction.Custom -> handleCustomAction(id, action)
                else -> ActionResult.Error("UNSUPPORTED_ACTION", "Unsupported Delta Chat action")
            }
        }
    }

    private suspend fun handleCustomAction(
        id: Int,
        action: ProtocolAction.Custom,
    ): ActionResult =
        handleChatAndGroupAction(id, action)
            ?: handleBackupAndWebxdcAction(id, action)
            ?: ActionResult.Error("UNSUPPORTED_ACTION", "Unknown Delta Chat action: ${action.actionId}")

    private suspend fun handleChatAndGroupAction(
        id: Int,
        action: ProtocolAction.Custom,
    ): ActionResult? =
        when (action.actionId) {
            "get_securejoin_qr" -> {
                val chatId = action.params["chat_id"]?.toIntOrNull()
                val args =
                    if (chatId != null) {
                        listOf(JsonPrimitive(id), JsonPrimitive(chatId))
                    } else {
                        listOf(JsonPrimitive(id))
                    }
                rpcToOk("get_chat_securejoin_qr_code", args, "qr")
            }
            "secure_join" -> {
                val qr = action.params["qr"].orEmpty()
                rpcToOk("secure_join", listOf(JsonPrimitive(id), JsonPrimitive(qr)), "chat_id")
            }
            "create_verified_group" -> {
                val name = action.params["name"].orEmpty()
                val args = listOf(JsonPrimitive(id), JsonPrimitive(name), JsonPrimitive(true))
                rpcToOk("create_group_chat", args, "chat_id")
            }
            "create_broadcast" ->
                rpcToOk("create_broadcast_list", listOf(JsonPrimitive(id)), "chat_id")
            "set_disappearing_timer" -> {
                val chatId =
                    action.params["chat_id"]?.toIntOrNull()
                        ?: return ActionResult.Error("BAD_ID", "Bad chat_id")
                val secs = action.params["seconds"]?.toIntOrNull() ?: 0
                val params = listOf(JsonPrimitive(id), JsonPrimitive(chatId), JsonPrimitive(secs))
                rpcToOk("set_chat_ephemeral_timer", params, "ok")
            }
            "create_chat_by_email" -> createChatByEmail(id, action.params["email"].orEmpty())
            "send_location" -> {
                val chatId =
                    action.params["chat_id"]?.toIntOrNull()
                        ?: return ActionResult.Error("BAD_ID", "Bad chat_id")
                val lat = action.params["lat"]?.toDoubleOrNull() ?: 0.0
                val lon = action.params["lon"]?.toDoubleOrNull() ?: 0.0
                val obj =
                    buildJsonObject {
                        put("text", "📍 $lat, $lon")
                        put("location", "$lat,$lon")
                    }
                rpcToOk("send_msg", listOf(JsonPrimitive(id), JsonPrimitive(chatId), obj), "msg_id")
            }
            else -> null
        }

    private suspend fun handleBackupAndWebxdcAction(
        id: Int,
        action: ProtocolAction.Custom,
    ): ActionResult? =
        when (action.actionId) {
            "export_core_backup" -> {
                val dir = action.params["dir"].orEmpty()
                rpcToOk("export_backup", listOf(JsonPrimitive(id), JsonPrimitive(dir)), "path")
            }
            "import_core_backup" -> {
                val path = action.params["path"].orEmpty()
                rpcToOk("import_backup", listOf(JsonPrimitive(id), JsonPrimitive(path)), "ok")
            }
            "provide_second_device_qr" -> rpcToOk("provide_backup", listOf(JsonPrimitive(id)), "qr")
            "send_webxdc_update" -> {
                val mid = action.params["msg_id"]?.toIntOrNull() ?: return ActionResult.Error("BAD_ID", "Bad msg_id")
                val updateJson = action.params["update_json"].orEmpty()
                val desc = action.params["description"].orEmpty()
                val args =
                    listOf(JsonPrimitive(id), JsonPrimitive(mid), JsonPrimitive(updateJson), JsonPrimitive(desc))
                rpcToOk("send_webxdc_status_update", args, "ok")
            }
            "get_webxdc_updates" -> {
                val mid = action.params["msg_id"]?.toIntOrNull() ?: return ActionResult.Error("BAD_ID", "Bad msg_id")
                val last = action.params["last_serial"]?.toIntOrNull() ?: 0
                val args = listOf(JsonPrimitive(id), JsonPrimitive(mid), JsonPrimitive(last))
                rpcToOk("get_webxdc_status_updates", args, "updates")
            }
            else -> null
        }

    private suspend fun createChatByEmail(
        id: Int,
        email: String,
    ): ActionResult {
        val contactId =
            rpcClient
                .call("create_contact", listOf(JsonPrimitive(id), JsonPrimitive(email), JsonPrimitive(email)))
                .getOrNull()
                ?.jsonPrimitive
                ?.intOrNull
                ?: return ActionResult.Error("CONTACT_FAIL", "Could not create contact")
        return rpcToOk("create_chat_by_contact_id", listOf(JsonPrimitive(id), JsonPrimitive(contactId)), "chat_id")
    }

    private suspend fun rpcToOk(
        method: String,
        params: List<kotlinx.serialization.json.JsonElement>,
        key: String,
    ): ActionResult =
        rpcClient.call(method, params).fold(
            onSuccess = { ActionResult.Ok(mapOf(key to (it?.toString().orEmpty()))) },
            onFailure = { ActionResult.Error("DC_ACTION_FAILED", SecretRedactor.redact(it.message ?: "RPC failed")) },
        )

    private suspend fun callWithMsgId(
        rawId: String,
        block: suspend (Int) -> Result<kotlinx.serialization.json.JsonElement?>,
    ): ActionResult {
        val mid = rawId.toIntOrNull() ?: return ActionResult.Error("BAD_ID", "Bad msg id")
        return block(mid).fold(
            onSuccess = { ActionResult.Ok() },
            onFailure = {
                ActionResult.Error("DC_ACTION_FAILED", SecretRedactor.redact(it.message ?: "Action failed"))
            },
        )
    }

    private suspend fun configureIfNeeded(
        id: Int,
        cfg: DeltaChatAccountConfig,
    ) {
        val isConfigured =
            rpcClient
                .call("is_configured", listOf(JsonPrimitive(id)))
                .getOrNull()
                ?.jsonPrimitive
                ?.content == "true"
        if (isConfigured) return
        val uri = cfg.setupUri.trim()
        if (uri.isNotEmpty()) {
            rpcClient.call("add_transport_from_qr", listOf(JsonPrimitive(id), JsonPrimitive(uri)))
            return
        }
        val pwd = host.readSecret("deltachat_password_${account.id.value}") ?: host.readSecret(account.secretRef ?: "")
        if (!pwd.isNullOrBlank() && cfg.email.isNotBlank()) {
            rpcClient.call("set_config", listOf(JsonPrimitive(id), JsonPrimitive("addr"), JsonPrimitive(cfg.email)))
            rpcClient.call("set_config", listOf(JsonPrimitive(id), JsonPrimitive("mail_pw"), JsonPrimitive(pwd)))
            rpcClient.call("configure", listOf(JsonPrimitive(id)))
        }
    }

    private suspend fun syncChatList(dcAccId: Int) {
        val entries =
            rpcClient
                .call(
                    "get_chatlist_entries",
                    listOf(JsonPrimitive(dcAccId), JsonPrimitive(0), JsonPrimitive(""), JsonPrimitive(0)),
                ).getOrNull()
                ?.jsonArray
                .orEmpty()
        entries.forEach { el ->
            val chatId = el.jsonPrimitive.intOrNull ?: return@forEach
            val info =
                rpcClient
                    .call("get_basic_chat_info", listOf(JsonPrimitive(dcAccId), JsonPrimitive(chatId)))
                    .getOrNull()
                    ?.jsonObject ?: return@forEach
            val title = info["name"]?.jsonPrimitive?.content ?: "Chat $chatId"
            val chatType = info["chatType"]?.jsonPrimitive?.content.orEmpty()
            val kind =
                if (chatType.contains("Group", true) || chatType.contains("Broadcast", true)) {
                    ConversationKind.GROUP
                } else {
                    ConversationKind.DIRECT
                }
            _events.tryEmit(
                ProtocolEvent.ConversationUpserted(
                    Conversation(
                        id = ConversationId("dc_${account.id.value}_$chatId"),
                        identityId = account.identityId,
                        accountId = account.id,
                        protocol = ProtocolType.DELTA_CHAT,
                        nativeConversationId = chatId.toString(),
                        kind = kind,
                        title = title,
                        encryptionLevel = resolveChatSecurityLevel(dcAccId, chatId),
                    ),
                ),
            )
        }
    }

    private fun viewTypeForMime(
        mime: String?,
        durationMs: Long?,
    ): String =
        when {
            mime == null -> "Text"
            mime.startsWith("image/") -> "Image"
            mime.startsWith("video/") -> "Video"
            mime.startsWith("audio/") && durationMs != null -> "Voice"
            mime.startsWith("audio/") -> "Audio"
            else -> "File"
        }

    private suspend fun ensureRpcAccount(): Int {
        val existing =
            rpcClient
                .call("get_all_account_ids")
                .getOrNull()
                ?.jsonArray
                ?.firstOrNull()
                ?.jsonPrimitive
                ?.intOrNull
        if (existing != null) return existing
        return rpcClient
            .call("add_account")
            .getOrThrow()
            ?.jsonPrimitive
            ?.intOrNull
            ?: error("Delta Chat failed to allocate account id")
    }

    private suspend fun resolveChatSecurityLevel(
        dcAccId: Int,
        chatId: Int,
    ): SecurityLevel {
        val obj =
            rpcClient
                .call("get_basic_chat_info", listOf(JsonPrimitive(dcAccId), JsonPrimitive(chatId)))
                .getOrNull()
                ?.jsonObject ?: return SecurityLevel.TRANSPORT_TLS
        val isProtected = obj["isProtected"]?.jsonPrimitive?.content == "true"
        val isEncrypted = obj["isEncrypted"]?.jsonPrimitive?.content == "true"
        return when {
            isProtected -> SecurityLevel.E2EE_VERIFIED
            isEncrypted -> SecurityLevel.E2EE_UNVERIFIED
            else -> SecurityLevel.TRANSPORT_TLS
        }
    }

    private suspend fun fetchSingleMessage(
        dcAccId: Int,
        msgId: Int,
        conversationId: ConversationId,
    ): Message? {
        val obj =
            rpcClient
                .call("get_message", listOf(JsonPrimitive(dcAccId), JsonPrimitive(msgId)))
                .getOrNull()
                ?.jsonObject ?: return null
        val text = obj["text"]?.jsonPrimitive?.content.orEmpty()
        if (obj["isInfo"]?.jsonPrimitive?.content == "true" || text.isBlank()) return null
        val fromId = obj["fromId"]?.jsonPrimitive?.intOrNull ?: 0
        val isOut = fromId == SELF_CONTACT_ID
        val showPadlock = obj["showPadlock"]?.jsonPrimitive?.content == "true"
        val ts = (obj["timestamp"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L) * MS_PER_SEC
        return Message(
            id = MessageId("dc_${account.id.value}_$msgId"),
            conversationId = conversationId,
            accountId = account.id,
            protocol = ProtocolType.DELTA_CHAT,
            nativeMessageId = msgId.toString(),
            direction = if (isOut) MessageDirection.OUTGOING else MessageDirection.INCOMING,
            senderAddress = fromId.toString(),
            senderDisplayName = obj["overrideSenderName"]?.jsonPrimitive?.content ?: "Contact $fromId",
            bodyText = text,
            timestampMs = if (ts > 0L) ts else clock.nowMs(),
            status = if (isOut) MessageStatus.SENT else MessageStatus.DELIVERED,
            encryptionLevel = if (showPadlock) SecurityLevel.E2EE_UNVERIFIED else SecurityLevel.TRANSPORT_TLS,
        )
    }

    private fun startEventLoop() {
        eventJob?.cancel()
        eventJob =
            scope.launch {
                while (isActive && rpcClient.isRunning()) {
                    pollNextEvent()
                }
            }
    }

    private suspend fun pollNextEvent() {
        val ev = rpcClient.call("get_next_event").getOrNull()?.jsonObject ?: return
        val eventObj = ev["event"]?.jsonObject ?: return
        if (eventObj["kind"]?.jsonPrimitive?.content != "IncomingMsg") return
        val chatId = eventObj["chatId"]?.jsonPrimitive?.intOrNull ?: return
        val msgId = eventObj["msgId"]?.jsonPrimitive?.intOrNull ?: return
        val id = dcAccountId ?: return
        fetchSingleMessage(id, msgId, ConversationId("dc_${account.id.value}_$chatId"))?.let {
            _events.tryEmit(ProtocolEvent.MessageReceived(it))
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
        private const val SELF_CONTACT_ID = 1
        private const val MS_PER_SEC = 1000L
    }
}
