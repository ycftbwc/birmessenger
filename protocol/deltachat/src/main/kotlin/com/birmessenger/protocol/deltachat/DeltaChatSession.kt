package com.birmessenger.protocol.deltachat

import android.content.Context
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
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
private data class DeltaChatAccountConfig(
    val setupUri: String = "",
    val email: String = "",
    val displayName: String = "",
)

/**
 * Self-contained Delta Chat session backed by `chatmail/core v2.73.0` JSON-RPC 2.0.
 * Strictly separate from normal Email (`ProtocolType.DELTA_CHAT`).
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
            rpcClient
                .start()
                .onFailure { err ->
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
                val isConfigured =
                    rpcClient
                        .call("is_configured", listOf(JsonPrimitive(id)))
                        .getOrNull()
                        ?.jsonPrimitive
                        ?.content == "true"
                if (!isConfigured) {
                    val uri = cfg.setupUri.trim()
                    if (uri.isNotEmpty()) {
                        rpcClient.call("add_transport_from_qr", listOf(JsonPrimitive(id), JsonPrimitive(uri)))
                    } else {
                        val pwd =
                            host.readSecret("deltachat_password_${account.id.value}")
                                ?: host.readSecret(account.secretRef ?: "")
                        if (!pwd.isNullOrBlank() && cfg.email.isNotBlank()) {
                            rpcClient.call(
                                "set_config",
                                listOf(JsonPrimitive(id), JsonPrimitive("addr"), JsonPrimitive(cfg.email)),
                            )
                            rpcClient.call(
                                "set_config",
                                listOf(JsonPrimitive(id), JsonPrimitive("mail_pw"), JsonPrimitive(pwd)),
                            )
                            rpcClient.call("configure", listOf(JsonPrimitive(id)))
                        }
                    }
                }
                rpcClient.call("start_io", listOf(JsonPrimitive(id)))
                updateState(ConnectionState.ONLINE, "Delta Chat core active")
                startEventLoop()
            }.onFailure { err ->
                val safe = SecretRedactor.redact(err.message ?: "Delta Chat setup failed")
                updateState(ConnectionState.ERROR, safe)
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
        val id =
            dcAccountId
                ?: return SendResult.Failed("OFFLINE", "Delta Chat core not connected", retryable = true)
        val chatId =
            request.nativeTarget.toIntOrNull()
                ?: return SendResult.Failed("INVALID_CHAT", "Invalid Delta Chat chatId", retryable = false)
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
            rpcClient
                .call(
                    "misc_send_text_message",
                    listOf(JsonPrimitive(id), JsonPrimitive(chatId), JsonPrimitive(request.bodyText)),
                ).fold(
                    onSuccess = { res ->
                        val nativeId = res?.jsonPrimitive?.content ?: "dc_${request.localMessageId.value}"
                        SendResult.Sent(nativeId, clock.nowMs(), level)
                    },
                    onFailure = { err ->
                        SendResult.Failed(
                            code = "DC_SEND_FAILED",
                            message = SecretRedactor.redact(err.message ?: "Send failed"),
                            retryable = true,
                        )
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
                    )
                    .getOrNull()
                    ?.jsonArray
                    ?.takeLast(scope.limit)
                    .orEmpty()
            val mapped =
                msgIds.mapNotNull { el ->
                    val mid = el.jsonPrimitive.intOrNull ?: return@mapNotNull null
                    fetchSingleMessage(id, mid, scope.conversationId)
                }
            HistoryPage(mapped, null)
        }
    }

    override suspend fun performAction(action: ProtocolAction): ActionResult {
        val id = dcAccountId ?: return ActionResult.Error("OFFLINE", "Delta Chat core not connected")
        return withContext(dispatchers.io) {
            val result =
                when (action) {
                    is ProtocolAction.MarkRead -> {
                        val mid =
                            action.nativeMessageId.toIntOrNull()
                                ?: return@withContext ActionResult.Error("BAD_ID", "Bad msg id")
                        val ids = buildJsonArray { add(JsonPrimitive(mid)) }
                        rpcClient.call("markseen_msgs", listOf(JsonPrimitive(id), ids))
                    }
                    is ProtocolAction.React -> {
                        val mid =
                            action.nativeMessageId.toIntOrNull()
                                ?: return@withContext ActionResult.Error("BAD_ID", "Bad msg id")
                        val emojis = buildJsonArray { add(JsonPrimitive(action.emoji)) }
                        rpcClient.call("send_reaction", listOf(JsonPrimitive(id), JsonPrimitive(mid), emojis))
                    }
                    is ProtocolAction.Retract -> {
                        val mid =
                            action.nativeMessageId.toIntOrNull()
                                ?: return@withContext ActionResult.Error("BAD_ID", "Bad msg id")
                        val ids = buildJsonArray { add(JsonPrimitive(mid)) }
                        rpcClient.call("delete_messages", listOf(JsonPrimitive(id), ids))
                    }
                    is ProtocolAction.Edit -> {
                        val mid =
                            action.nativeMessageId.toIntOrNull()
                                ?: return@withContext ActionResult.Error("BAD_ID", "Bad msg id")
                        rpcClient.call(
                            "send_edit_request",
                            listOf(JsonPrimitive(id), JsonPrimitive(mid), JsonPrimitive(action.newBodyText)),
                        )
                    }
                    else -> return@withContext ActionResult.Error("UNSUPPORTED_ACTION", "Unsupported Delta Chat action")
                }
            result.fold(
                onSuccess = { ActionResult.Ok() },
                onFailure = {
                    ActionResult.Error("DC_ACTION_FAILED", SecretRedactor.redact(it.message ?: "Action failed"))
                },
            )
        }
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
        val isInfo = obj["isInfo"]?.jsonPrimitive?.content == "true"
        if (isInfo || text.isBlank()) return null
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
                    val ev = rpcClient.call("get_next_event").getOrNull()?.jsonObject ?: continue
                    val eventObj = ev["event"]?.jsonObject ?: continue
                    val kind = eventObj["kind"]?.jsonPrimitive?.content
                    if (kind == "IncomingMsg") {
                        val chatId = eventObj["chatId"]?.jsonPrimitive?.intOrNull ?: continue
                        val msgId = eventObj["msgId"]?.jsonPrimitive?.intOrNull ?: continue
                        val id = dcAccountId ?: continue
                        val convId = ConversationId("dc_${account.id.value}_$chatId")
                        fetchSingleMessage(id, msgId, convId)?.let {
                            _events.tryEmit(ProtocolEvent.MessageReceived(it))
                        }
                    }
                }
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
