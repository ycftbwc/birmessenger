package com.birmessenger.protocol.fake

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
import com.birmessenger.core.protocol.OnboardingDescriptor
import com.birmessenger.core.protocol.OnboardingField
import com.birmessenger.core.protocol.ProtocolAction
import com.birmessenger.core.protocol.ProtocolCapabilities
import com.birmessenger.core.protocol.ProtocolEvent
import com.birmessenger.core.protocol.ProtocolHost
import com.birmessenger.core.protocol.ProtocolPlugin
import com.birmessenger.core.protocol.ProtocolSession
import com.birmessenger.core.protocol.SendRequest
import com.birmessenger.core.protocol.SendResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Deterministic in-memory protocol plugin for testing unified inbox, priority ordering,
 * offline queueing, and E2EE downgrade warnings before real protocol adapters connect.
 */
class FakeProtocolPlugin(
    override val type: ProtocolType = ProtocolType.MATRIX,
    val defaultSecurity: SecurityLevel = SecurityLevel.E2EE_VERIFIED,
    private val autoEchoReplies: Boolean = false,
) : ProtocolPlugin {
    override val displayName: String = "${type.displayName} (Sandbox)"
    override val capabilities: ProtocolCapabilities =
        ProtocolCapabilities(
            supportsE2ee = defaultSecurity.isEndToEndEncrypted(),
            supportsGroups = true,
            supportsThreads = true,
            supportsReplies = true,
            supportsReactions = true,
            supportsEdits = true,
            supportsRetractions = true,
            supportsTyping = true,
            supportsReadReceipts = true,
            supportsMedia = false,
            supportsVoiceNotes = false,
            supportsAudioCalls = false,
            supportsVideoCalls = false,
            supportsSearchRemote = false,
        )

    private val createdSessions = mutableMapOf<AccountId, FakeProtocolSession>()

    override fun createSession(
        account: Account,
        host: ProtocolHost,
    ): ProtocolSession =
        createdSessions.getOrPut(account.id) {
            FakeProtocolSession(
                accountId = account.id,
                protocol = type,
                defaultSecurity = defaultSecurity,
                autoEchoReplies = autoEchoReplies,
            )
        }

    fun sessionFor(accountId: AccountId): FakeProtocolSession? = createdSessions[accountId]

    override fun onboardingSchema(): OnboardingDescriptor =
        OnboardingDescriptor(
            protocol = type,
            title = displayName,
            summary = "Local sandbox provider for testing multi-protocol flows.",
            fields =
                listOf(
                    OnboardingField(
                        key = "handle",
                        label = "Handle",
                        required = true,
                        defaultValue = "@demo:sandbox.local",
                    ),
                ),
        )
}

class FakeProtocolSession(
    override val accountId: AccountId,
    private val protocol: ProtocolType,
    private val defaultSecurity: SecurityLevel,
    private val autoEchoReplies: Boolean,
) : ProtocolSession {
    private val _state = MutableStateFlow(ConnectionState.OFFLINE)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 32)
    override val events: Flow<ProtocolEvent> = _events.asSharedFlow()

    private var onlineAllowed = true
    private var encryptionAvailable = defaultSecurity.isEndToEndEncrypted()
    private var failNextSendError: String? = null
    val sentRequests: MutableList<SendRequest> = mutableListOf()

    fun setOnlineAllowed(allowed: Boolean) {
        onlineAllowed = allowed
        _state.value = if (allowed) ConnectionState.ONLINE else ConnectionState.OFFLINE
        _events.tryEmit(ProtocolEvent.ConnectionStateChanged(accountId, _state.value))
    }

    fun setEncryptionAvailable(available: Boolean) {
        encryptionAvailable = available
    }

    fun failNextSend(errorMessage: String = "Simulated transport error") {
        failNextSendError = errorMessage
    }

    override suspend fun connect(trigger: ConnectTrigger) {
        _state.value = if (onlineAllowed) ConnectionState.ONLINE else ConnectionState.OFFLINE
        _events.emit(ProtocolEvent.ConnectionStateChanged(accountId, _state.value))
    }

    override suspend fun disconnect() {
        _state.value = ConnectionState.OFFLINE
        _events.emit(ProtocolEvent.ConnectionStateChanged(accountId, ConnectionState.OFFLINE))
    }

    override suspend fun onNetworkChanged(
        available: Boolean,
        isMetered: Boolean,
    ) {
        _state.value = if (available && onlineAllowed) ConnectionState.ONLINE else ConnectionState.OFFLINE
    }

    override suspend fun onPowerStateChanged(
        dozeMode: Boolean,
        screenOn: Boolean,
    ) = Unit

    override suspend fun sendMessage(request: SendRequest): SendResult {
        if (_state.value != ConnectionState.ONLINE) {
            return SendResult.Failed(
                code = "OFFLINE",
                message = "${protocol.displayName} session is offline",
                retryable = true,
            )
        }
        val injectedError = failNextSendError
        if (injectedError != null) {
            failNextSendError = null
            return SendResult.Failed(code = "SIMULATED_FAIL", message = injectedError, retryable = true)
        }
        if (request.minimumSecurityLevel.isEndToEndEncrypted() && !encryptionAvailable) {
            return SendResult.Failed(
                code = "NO_E2EE",
                message = "End-to-end encryption session unavailable",
                retryable = false,
                encryptionUnavailable = true,
            )
        }
        sentRequests += request
        val now = System.currentTimeMillis()
        val nativeId = "fake-${UUID.randomUUID()}"
        val appliedSecurity =
            if (encryptionAvailable) defaultSecurity else minOf(defaultSecurity, SecurityLevel.TRANSPORT_TLS)
        if (autoEchoReplies) {
            _events.emit(
                ProtocolEvent.MessageReceived(
                    Message(
                        id = MessageId(UUID.randomUUID().toString()),
                        conversationId = request.conversationId,
                        accountId = accountId,
                        protocol = protocol,
                        nativeMessageId = "echo-$nativeId",
                        direction = MessageDirection.INCOMING,
                        senderAddress = request.nativeTarget,
                        senderDisplayName = request.nativeTarget,
                        bodyText = "Echo (${protocol.badgeCode}): ${request.bodyText}",
                        timestampMs = now + 100L,
                        status = MessageStatus.DELIVERED,
                        encryptionLevel = appliedSecurity,
                    ),
                ),
            )
        }
        return SendResult.Sent(
            nativeMessageId = nativeId,
            serverTimestampMs = now,
            encryptionLevel = appliedSecurity,
        )
    }

    override suspend fun fetchHistory(
        scope: HistoryScope,
        cursor: String?,
    ): HistoryPage = HistoryPage(messages = emptyList(), nextCursor = null)

    override suspend fun performAction(action: ProtocolAction): ActionResult = ActionResult.Ok()
}
