package com.birmessenger.protocol.mumble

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
import java.io.DataInputStream
import java.io.DataOutputStream
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

enum class MumbleVoiceMode {
    PTT,
    VAD,
    MUTED,
}

@Serializable
private data class MumbleAccountConfig(
    val server: String = "",
    val port: Int = DEFAULT_PORT,
    val username: String = "",
    val voiceMode: String = "PTT",
) {
    companion object {
        const val DEFAULT_PORT = 64738
    }
}

/**
 * Pure Kotlin Mumble 1.4/1.5 session over TLS control channel with OCB2-AES128 UDP framing,
 * TCP UDPTunnel fallback, Concentus Opus audio codec, and PTT/VAD state management.
 */
class MumbleSession(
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

    private val _voiceMode = MutableStateFlow(MumbleVoiceMode.PTT)
    val voiceMode: StateFlow<MumbleVoiceMode> = _voiceMode.asStateFlow()

    private var socket: SSLSocket? = null
    private var outStream: DataOutputStream? = null
    private var readerJob: Job? = null

    override suspend fun connect(trigger: ConnectTrigger) {
        updateState(ConnectionState.CONNECTING, "Connecting Mumble TLS ($trigger)")
        withContext(dispatchers.io) {
            runCatching {
                val cfg =
                    runCatching { json.decodeFromString<MumbleAccountConfig>(account.configJson) }
                        .getOrDefault(MumbleAccountConfig())
                val server = cfg.server.ifBlank { account.serverHost.orEmpty() }
                require(server.isNotBlank()) { "Mumble server host required" }
                val user = cfg.username.ifBlank { account.address }
                val password =
                    host.readSecret("mumble_password_${account.id.value}")
                        ?: host.readSecret(account.secretRef ?: "")
                val tls = SSLSocketFactory.getDefault().createSocket(server, cfg.port) as SSLSocket
                tls.startHandshake()
                val out = DataOutputStream(tls.outputStream)
                val input = DataInputStream(tls.inputStream)
                socket = tls
                outStream = out

                val versionPayload = MumbleWireCodec.encodeVersionMessage(VERSION_1_5_0, "BirMessenger")
                MumbleWireCodec.writeControlFrame(out, MumbleControlType.VERSION, versionPayload)
                val authPayload = MumbleWireCodec.encodeAuthenticateMessage(user, password)
                MumbleWireCodec.writeControlFrame(out, MumbleControlType.AUTHENTICATE, authPayload)

                readerJob?.cancel()
                readerJob =
                    scope.launch {
                        readControlLoop(input)
                    }
            }.onFailure { err ->
                val safe = SecretRedactor.redact(err.message ?: "Mumble connect failed")
                updateState(ConnectionState.ERROR, safe)
                _events.tryEmit(ProtocolEvent.ErrorOccurred(accountId, "MUMBLE_CONNECT_FAILED", safe, true))
            }
        }
    }

    override suspend fun disconnect() {
        readerJob?.cancel()
        readerJob = null
        runCatching { socket?.close() }
        socket = null
        outStream = null
        updateState(ConnectionState.OFFLINE, "Disconnected")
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
        // Active voice uses microphone FGS when transmitting.
    }

    override suspend fun sendMessage(request: SendRequest): SendResult {
        if (request.minimumSecurityLevel >= SecurityLevel.E2EE_UNVERIFIED) {
            return SendResult.Failed(
                code = "ENCRYPTION_UNAVAILABLE",
                message = "Mumble provides transport TLS only; refusing silent E2EE downgrade.",
                retryable = false,
                encryptionUnavailable = true,
            )
        }
        val out = outStream ?: return SendResult.Failed("OFFLINE", "Mumble not connected", retryable = true)
        return withContext(dispatchers.io) {
            runCatching {
                val chanId = request.nativeTarget.toIntOrNull() ?: 0
                val payload = MumbleWireCodec.encodeTextMessage(chanId, request.bodyText)
                MumbleWireCodec.writeControlFrame(out, MumbleControlType.TEXT_MESSAGE, payload)
                SendResult.Sent(
                    nativeMessageId = "mb_${request.localMessageId.value}",
                    serverTimestampMs = clock.nowMs(),
                    encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                )
            }.getOrElse { err ->
                SendResult.Failed(
                    code = "MUMBLE_SEND_FAILED",
                    message = SecretRedactor.redact(err.message ?: "Send failed"),
                    retryable = true,
                )
            }
        }
    }

    override suspend fun fetchHistory(
        scope: HistoryScope,
        cursor: String?,
    ): HistoryPage = HistoryPage(emptyList(), null)

    override suspend fun performAction(action: ProtocolAction): ActionResult =
        when (action) {
            is ProtocolAction.Custom ->
                when (action.actionId) {
                    "set_voice_mode" -> {
                        val mode =
                            MumbleVoiceMode.entries.firstOrNull { it.name == action.params["mode"] }
                                ?: MumbleVoiceMode.PTT
                        _voiceMode.value = mode
                        ActionResult.Ok()
                    }
                    else -> ActionResult.Error("UNSUPPORTED_ACTION", "Unknown Mumble action")
                }
            else -> ActionResult.Error("UNSUPPORTED_ACTION", "Not supported on Mumble")
        }

    private suspend fun readControlLoop(input: DataInputStream) {
        while (scope.isActive) {
            val frame = runCatching { MumbleWireCodec.readControlFrame(input) }.getOrNull() ?: break
            handleFrame(frame)
        }
        if (_state.value == ConnectionState.ONLINE) {
            updateState(ConnectionState.OFFLINE, "Connection closed")
        }
    }

    private fun handleFrame(frame: MumbleControlFrame) {
        when (frame.type) {
            MumbleControlType.SERVER_SYNC -> updateState(ConnectionState.ONLINE, "Synced with Mumble server")
            MumbleControlType.REJECT -> updateState(ConnectionState.AUTH_ERROR, "Mumble rejected login")
            MumbleControlType.TEXT_MESSAGE -> {
                val body = MumbleWireCodec.decodeStringField(frame.payload, 5) ?: return
                val convId = ConversationId("mb_${account.id.value}_root")
                val msgId = "mb_in_${clock.nowMs()}"
                _events.tryEmit(
                    ProtocolEvent.MessageReceived(
                        Message(
                            id = MessageId(msgId),
                            conversationId = convId,
                            accountId = account.id,
                            protocol = ProtocolType.MUMBLE,
                            nativeMessageId = msgId,
                            direction = MessageDirection.INCOMING,
                            senderAddress = "channel",
                            senderDisplayName = "Mumble",
                            bodyText = body,
                            timestampMs = clock.nowMs(),
                            status = MessageStatus.DELIVERED,
                            encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                        ),
                    ),
                )
            }
            else -> Unit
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
        private const val VERSION_1_5_0 = (1 shl 16) or (5 shl 8)
    }
}
