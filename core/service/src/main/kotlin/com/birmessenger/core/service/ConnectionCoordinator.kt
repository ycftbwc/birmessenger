package com.birmessenger.core.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.birmessenger.core.common.AppDispatchers
import com.birmessenger.core.database.AccountRepository
import com.birmessenger.core.database.CallRecordRepository
import com.birmessenger.core.database.ConversationRepository
import com.birmessenger.core.database.OutboxDao
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.CallId
import com.birmessenger.core.model.CallRecord
import com.birmessenger.core.model.ConnectionState
import com.birmessenger.core.model.Conversation
import com.birmessenger.core.model.ConversationId
import com.birmessenger.core.model.ConversationKind
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.MessageDirection
import com.birmessenger.core.model.MessageId
import com.birmessenger.core.model.MessageStatus
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.core.protocol.ActionResult
import com.birmessenger.core.protocol.ActiveCallState
import com.birmessenger.core.protocol.ConnectTrigger
import com.birmessenger.core.protocol.ProtocolAction
import com.birmessenger.core.protocol.ProtocolEvent
import com.birmessenger.core.protocol.ProtocolHost
import com.birmessenger.core.protocol.ProtocolRegistry
import com.birmessenger.core.protocol.ProtocolSession
import com.birmessenger.core.protocol.SendRequest
import com.birmessenger.core.protocol.SendResult
import com.birmessenger.core.security.SecretVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ConnectivitySummary(
    val serviceRunning: Boolean = false,
    val networkAvailable: Boolean = true,
    val isMetered: Boolean = false,
    val connectedCount: Int = 0,
    val totalEnabledCount: Int = 0,
    val accountStates: Map<AccountId, ConnectionState> = emptyMap(),
    val registeredProtocols: Set<ProtocolType> = emptySet(),
)

@Serializable
data class OutboxPayload(
    val nativeTarget: String,
    val bodyText: String,
    val minimumSecurityLevel: String = SecurityLevel.PLAINTEXT.name,
    val extras: Map<String, String> = emptyMap(),
)

data class CoordinatorDeps(
    val accountRepository: AccountRepository,
    val conversationRepository: ConversationRepository,
    val callRecordRepository: CallRecordRepository,
    val outboxDao: OutboxDao,
    val protocolRegistry: ProtocolRegistry,
    val secretVault: SecretVault,
    val dispatchers: AppDispatchers,
    val notificationManager: MessageNotificationManager,
)

/**
 * Coordinates all self-contained protocol sessions, network handoffs, event persistence,
 * unified active calls, typing indicators, scheduled outbox flush, and WorkManager fallbacks.
 */
class ConnectionCoordinator(
    private val context: Context,
    private val deps: CoordinatorDeps,
) {
    private val scope = CoroutineScope(SupervisorJob() + deps.dispatchers.io)
    private val json = Json { ignoreUnknownKeys = true }
    private val sessions = ConcurrentHashMap<AccountId, ProtocolSession>()
    private val eventJobs = ConcurrentHashMap<AccountId, Job>()
    private val host =
        object : ProtocolHost {
            override suspend fun readSecret(secretRef: String): String? = deps.secretVault.get(secretRef)

            override suspend fun writeSecret(
                secretRef: String,
                value: String,
            ) {
                deps.secretVault.put(secretRef, value)
            }
        }

    private val _summary =
        MutableStateFlow(
            ConnectivitySummary(registeredProtocols = deps.protocolRegistry.registeredTypes()),
        )
    val summary: StateFlow<ConnectivitySummary> = _summary.asStateFlow()

    private val _typingUsers = MutableStateFlow<Map<ConversationId, Set<String>>>(emptyMap())
    val typingUsers: StateFlow<Map<ConversationId, Set<String>>> = _typingUsers.asStateFlow()

    private val _activeCall = MutableStateFlow<ActiveCallState?>(null)
    val activeCall: StateFlow<ActiveCallState?> = _activeCall.asStateFlow()

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private var networkCallbackRegistered = false

    private val networkCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val metered = connectivityManager?.isActiveNetworkMetered ?: false
                _summary.value = _summary.value.copy(networkAvailable = true, isMetered = metered)
                scope.launch {
                    sessions.values.forEach { it.onNetworkChanged(available = true, isMetered = metered) }
                }
            }

            override fun onLost(network: Network) {
                _summary.value = _summary.value.copy(networkAvailable = false)
                scope.launch {
                    sessions.values.forEach { it.onNetworkChanged(available = false, isMetered = false) }
                }
            }
        }

    fun activeSession(accountId: AccountId): ProtocolSession? = sessions[accountId]

    fun start(trigger: ConnectTrigger = ConnectTrigger.APP_START) {
        registerNetworkCallback()
        scheduleFallbackSync()
        _summary.value = _summary.value.copy(serviceRunning = true)
        scope.launch {
            val enabled = deps.accountRepository.observeEnabled().first()
            val states = mutableMapOf<AccountId, ConnectionState>()
            for (account in enabled) {
                val plugin = deps.protocolRegistry.get(account.protocol) ?: continue
                val session = sessions.getOrPut(account.id) { plugin.createSession(account, host) }
                ensureEventCollector(account, session)
                session.connect(trigger)
                states[account.id] = session.state.value
            }
            _summary.value =
                _summary.value.copy(
                    totalEnabledCount = enabled.size,
                    connectedCount = states.values.count { it == ConnectionState.ONLINE },
                    accountStates = states,
                    registeredProtocols = deps.protocolRegistry.registeredTypes(),
                )
            flushDueOutbox()
        }
    }

    fun stop() {
        unregisterNetworkCallback()
        eventJobs.values.forEach { it.cancel() }
        eventJobs.clear()
        _summary.value = _summary.value.copy(serviceRunning = false, connectedCount = 0)
        scope.launch {
            sessions.values.forEach { it.disconnect() }
            sessions.clear()
        }
    }

    fun shutdown() {
        stop()
        scope.cancel()
    }

    suspend fun dispatchCustomAction(
        accountId: AccountId,
        actionId: String,
        params: Map<String, String> = emptyMap(),
    ): ActionResult {
        val session =
            sessions[accountId]
                ?: return ActionResult.Error("OFFLINE", "Account is not connected")
        return session.performAction(ProtocolAction.Custom(actionId, params))
    }

    suspend fun registerUnifiedPushEndpoint(endpoint: String) {
        sessions.values.forEach { session ->
            runCatching { session.performAction(ProtocolAction.RegisterPush(endpoint)) }
        }
    }

    suspend fun flushDueOutbox() {
        val now = System.currentTimeMillis()
        val due = runCatching { deps.outboxDao.dueItems(now) }.getOrDefault(emptyList())
        due.forEach { item ->
            val session = sessions[AccountId(item.accountId)] ?: return@forEach
            val payload =
                runCatching { json.decodeFromString<OutboxPayload>(item.payloadJson) }.getOrNull()
                    ?: return@forEach
            val minLevel =
                SecurityLevel.entries.firstOrNull { it.name == payload.minimumSecurityLevel }
                    ?: SecurityLevel.PLAINTEXT
            val res =
                session.sendMessage(
                    SendRequest(
                        localMessageId = MessageId(item.localMessageId),
                        conversationId = ConversationId(item.conversationId),
                        nativeTarget = payload.nativeTarget,
                        bodyText = payload.bodyText,
                        minimumSecurityLevel = minLevel,
                        extras = payload.extras,
                    ),
                )
            if (res is SendResult.Sent) {
                deps.conversationRepository.updateMessageStatus(MessageId(item.localMessageId), MessageStatus.SENT)
                deps.outboxDao.remove(item.id)
            } else if (res is SendResult.Failed && !res.retryable) {
                deps.conversationRepository.updateMessageStatus(
                    MessageId(item.localMessageId),
                    MessageStatus.FAILED,
                    res.code,
                )
                deps.outboxDao.remove(item.id)
            }
        }
    }

    suspend fun placeCall(
        identityId: IdentityId,
        accountId: AccountId,
        protocol: ProtocolType,
        peerLabel: String,
        withVideo: Boolean,
    ): ActionResult {
        val res =
            dispatchCustomAction(
                accountId = accountId,
                actionId = if (protocol == ProtocolType.MATRIX) "join_rtc_call" else "call",
                params = mapOf("uri" to peerLabel, "peer" to peerLabel, "video" to withVideo.toString()),
            )
        if (res is ActionResult.Ok) {
            val callId = res.payload["call_id"] ?: UUID.randomUUID().toString()
            val sas = res.payload["sas"]
            val now = System.currentTimeMillis()
            val tier =
                if (protocol == ProtocolType.SIP) SecurityLevel.TRANSPORT_TLS else SecurityLevel.E2EE_UNVERIFIED
            _activeCall.value =
                ActiveCallState(
                    callId = callId,
                    accountId = accountId,
                    protocol = protocol,
                    peerLabel = peerLabel,
                    isVideo = withVideo,
                    isIncoming = false,
                    status = "ACTIVE",
                    zrtpSasToken = sas,
                    startedAtMs = now,
                )
            CallForegroundService.start(context, "$protocol call: $peerLabel")
            deps.callRecordRepository.upsert(
                CallRecord(
                    id = CallId(callId),
                    identityId = identityId,
                    accountId = accountId,
                    protocol = protocol,
                    direction = MessageDirection.OUTGOING,
                    isVideo = withVideo,
                    state = "ACTIVE",
                    startedAtMs = now,
                    securityLevel = tier,
                    sasFingerprint = sas,
                ),
            )
        }
        return res
    }

    suspend fun answerCall() {
        val call = _activeCall.value ?: return
        dispatchCustomAction(call.accountId, "answer", mapOf("video" to call.isVideo.toString()))
        _activeCall.value = call.copy(status = "ACTIVE")
        CallForegroundService.start(context, "${call.protocol} call: ${call.peerLabel}")
    }

    suspend fun hangupCall() {
        val call = _activeCall.value ?: return
        val action = if (call.protocol == ProtocolType.MATRIX) "leave_rtc_call" else "hangup"
        dispatchCustomAction(call.accountId, action)
        _activeCall.value = null
        CallForegroundService.stop(context)
    }

    suspend fun updateActiveCallControl(
        actionId: String,
        params: Map<String, String> = emptyMap(),
    ): ActionResult {
        val call = _activeCall.value ?: return ActionResult.Error("NO_CALL", "No active call")
        val res = dispatchCustomAction(call.accountId, actionId, params)
        if (res is ActionResult.Ok) {
            _activeCall.value =
                when (actionId) {
                    "mute" -> call.copy(isMuted = params["enabled"] == "true")
                    "speaker" -> call.copy(isSpeakerOn = params["enabled"] == "true")
                    "hold" -> call.copy(isHeld = params["enabled"] == "true")
                    "toggle_video" -> call.copy(isVideo = params["enabled"] == "true")
                    "verify_sas" -> call.copy(sasVerified = params["verified"] == "true")
                    else -> call
                }
        }
        return res
    }

    private fun ensureEventCollector(
        account: Account,
        session: ProtocolSession,
    ) {
        if (eventJobs[account.id]?.isActive == true) return
        eventJobs[account.id] =
            scope.launch {
                session.events.collect { event -> handleProtocolEvent(account, event) }
            }
    }

    private suspend fun handleProtocolEvent(
        account: Account,
        event: ProtocolEvent,
    ) {
        when (event) {
            is ProtocolEvent.ConnectionStateChanged -> {
                deps.accountRepository.updateState(event.accountId, event.state.name)
                val updated = _summary.value.accountStates.toMutableMap()
                updated[event.accountId] = event.state
                _summary.value =
                    _summary.value.copy(
                        accountStates = updated,
                        connectedCount = updated.values.count { it == ConnectionState.ONLINE },
                    )
            }
            is ProtocolEvent.ConversationUpserted -> deps.conversationRepository.upsertConversation(event.conversation)
            is ProtocolEvent.MessageReceived -> handleMessageReceived(account, event)
            is ProtocolEvent.MessageStatusUpdated ->
                deps.conversationRepository.updateMessageStatus(event.messageId, event.status, event.errorCode)
            is ProtocolEvent.ReactionUpdated ->
                if (event.added) {
                    deps.conversationRepository.upsertReaction(event.reaction)
                } else {
                    deps.conversationRepository.removeReaction(event.reaction)
                }
            is ProtocolEvent.TypingChanged -> updateTypingState(event)
            is ProtocolEvent.IncomingCall -> handleIncomingCall(event.call)
            is ProtocolEvent.ErrorOccurred -> Unit
        }
    }

    private suspend fun handleMessageReceived(
        account: Account,
        event: ProtocolEvent.MessageReceived,
    ) {
        val existing = deps.conversationRepository.getConversation(event.message.conversationId)
        if (existing == null) {
            deps.conversationRepository.upsertConversation(
                Conversation(
                    id = event.message.conversationId,
                    identityId = account.identityId,
                    accountId = account.id,
                    protocol = event.message.protocol,
                    nativeConversationId = event.message.senderAddress,
                    kind = ConversationKind.DIRECT,
                    title = event.message.senderDisplayName.ifBlank { event.message.senderAddress },
                    encryptionLevel = event.message.encryptionLevel,
                ),
            )
        }
        deps.conversationRepository.recordIncomingMessage(event.message)
        if (event.message.direction == MessageDirection.INCOMING) {
            val title =
                existing?.title
                    ?: event.message.senderDisplayName.ifBlank { event.message.senderAddress }
            deps.notificationManager.notifyIncoming(event.message, title)
        }
    }

    private fun updateTypingState(event: ProtocolEvent.TypingChanged) {
        val next = _typingUsers.value.toMutableMap()
        val current = next[event.conversationId].orEmpty().toMutableSet()
        if (event.isTyping) current += event.senderAddress else current -= event.senderAddress
        if (current.isEmpty()) next.remove(event.conversationId) else next[event.conversationId] = current
        _typingUsers.value = next
    }

    private suspend fun handleIncomingCall(call: CallRecord) {
        deps.callRecordRepository.upsert(call)
        _activeCall.value =
            ActiveCallState(
                callId = call.id.value,
                accountId = call.accountId,
                protocol = call.protocol,
                peerLabel = call.conversationId?.value ?: call.protocol.name,
                isVideo = call.isVideo,
                isIncoming = true,
                status = call.state,
                zrtpSasToken = call.sasFingerprint,
                startedAtMs = call.startedAtMs,
            )
        deps.notificationManager.notifyIncomingCall(call)
    }

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        val request =
            NetworkRequest
                .Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
        runCatching {
            connectivityManager?.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
        networkCallbackRegistered = false
    }

    private fun scheduleFallbackSync() {
        val constraints =
            Constraints
                .Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
        val request =
            PeriodicWorkRequestBuilder<FallbackSyncWorker>(SYNC_INTERVAL_MINUTES, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            FALLBACK_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    companion object {
        private const val FALLBACK_WORK_NAME = "birmessenger_fallback_sync"
        private const val SYNC_INTERVAL_MINUTES = 15L
    }
}
