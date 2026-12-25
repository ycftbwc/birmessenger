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
import com.birmessenger.core.security.TlsPinStore
import com.birmessenger.core.security.X509ClientCertManager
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
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.Base64
import javax.net.ssl.SSLSocket

enum class MumbleVoiceMode {
    PTT,
    VAD,
    MUTED,
}

@Serializable
data class MumbleChannelNode(
    val id: Int,
    val parentId: Int = 0,
    val name: String,
    val permissions: Long = 0L,
)

@Serializable
data class MumbleUserNode(
    val sessionId: Int,
    val name: String,
    val channelId: Int = 0,
    val isTalking: Boolean = false,
    val isLocalMuted: Boolean = false,
    val isPrioritySpeaker: Boolean = false,
)

@Serializable
data class MumbleServerState(
    val channels: Map<Int, MumbleChannelNode> = emptyMap(),
    val users: Map<Int, MumbleUserNode> = emptyMap(),
    val currentChannelId: Int = 0,
    val voiceMode: MumbleVoiceMode = MumbleVoiceMode.PTT,
    val muted: Boolean = false,
    val deafened: Boolean = false,
    val certFingerprint: String? = null,
)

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
 * Pure Kotlin Mumble 1.4/1.5 session over mutual TLS (in-app X.509 client cert + TOFU server pin),
 * live OCB2-AES128 UDP voice + TCP UDPTunnel fallback, Concentus Opus, nested channel tree,
 * ACL permission tracking, local mute, PTT/VAD, and positional audio XYZ.
 */
class MumbleSession(
    private val account: Account,
    private val host: ProtocolHost,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
    private val pinStore: TlsPinStore = TlsPinStore(),
) : ProtocolSession {
    override val accountId: AccountId = account.id

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(ConnectionState.OFFLINE)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = EVENT_BUFFER_CAPACITY)
    override val events: Flow<ProtocolEvent> = _events.asSharedFlow()

    private val _serverState = MutableStateFlow(MumbleServerState())
    val serverState: StateFlow<MumbleServerState> = _serverState.asStateFlow()

    private val voiceEngine =
        MumbleVoiceEngine(
            scope = scope,
            onSendTcpTunnel = { packet -> outStream?.let { writeFrameSafe(it, MumbleControlType.UDP_TUNNEL, packet) } },
            onTalkingChanged = { talking -> setSelfTalking(talking) },
        )

    private var socket: SSLSocket? = null
    private var outStream: DataOutputStream? = null
    private var readerJob: Job? = null
    private var activeServerHost: String = ""
    private var activeServerPort: Int = MumbleAccountConfig.DEFAULT_PORT
    private var selfSessionId: Int = -1

    override suspend fun connect(trigger: ConnectTrigger) {
        updateState(ConnectionState.CONNECTING, "Connecting Mumble TLS ($trigger)")
        withContext(dispatchers.io) {
            runCatching {
                val cfg =
                    runCatching { json.decodeFromString<MumbleAccountConfig>(account.configJson) }
                        .getOrDefault(MumbleAccountConfig())
                activeServerHost = cfg.server.ifBlank { account.serverHost.orEmpty() }
                activeServerPort = cfg.port
                require(activeServerHost.isNotBlank()) { "Mumble server host required" }
                val user = cfg.username.ifBlank { account.address }
                val password =
                    host.readSecret("mumble_password_${account.id.value}")
                        ?: host.readSecret(account.secretRef ?: "")
                val p12 = loadOrCreateClientCert(user)
                val fpr = X509ClientCertManager.extractCertFingerprint(p12, CERT_PASS.toCharArray())
                _serverState.value = _serverState.value.copy(certFingerprint = fpr)
                val sslCtx =
                    X509ClientCertManager.createMutualTlsContext(
                        pkcs12Bytes = p12,
                        password = CERT_PASS.toCharArray(),
                        host = activeServerHost,
                        port = activeServerPort,
                        pinStore = pinStore,
                    )
                val tls = sslCtx.socketFactory.createSocket(activeServerHost, activeServerPort) as SSLSocket
                tls.startHandshake()
                val out = DataOutputStream(tls.outputStream)
                val input = DataInputStream(tls.inputStream)
                socket = tls
                outStream = out

                val versionPayload = MumbleWireCodec.encodeVersionMessage(VERSION_1_5_0, "BirMessenger")
                writeFrameSafe(out, MumbleControlType.VERSION, versionPayload)
                val authPayload = MumbleWireCodec.encodeAuthenticateMessage(user, password)
                writeFrameSafe(out, MumbleControlType.AUTHENTICATE, authPayload)

                readerJob?.cancel()
                readerJob = scope.launch { readControlLoop(input) }
            }.onFailure { err ->
                val safe = SecretRedactor.redact(err.message ?: "Mumble connect failed")
                updateState(ConnectionState.ERROR, safe)
                _events.tryEmit(ProtocolEvent.ErrorOccurred(accountId, "MUMBLE_CONNECT_FAILED", safe, true))
            }
        }
    }

    override suspend fun disconnect() {
        voiceEngine.stop()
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
                val chanId = request.nativeTarget.toIntOrNull() ?: _serverState.value.currentChannelId
                val payload = MumbleWireCodec.encodeTextMessage(chanId, request.bodyText)
                writeFrameSafe(out, MumbleControlType.TEXT_MESSAGE, payload)
                SendResult.Sent("mb_${request.localMessageId.value}", clock.nowMs(), SecurityLevel.TRANSPORT_TLS)
            }.getOrElse { err ->
                SendResult.Failed("MUMBLE_SEND_FAILED", SecretRedactor.redact(err.message ?: "Send failed"), true)
            }
        }
    }

    override suspend fun fetchHistory(
        scope: HistoryScope,
        cursor: String?,
    ): HistoryPage = HistoryPage(emptyList(), null)

    override suspend fun performAction(action: ProtocolAction): ActionResult =
        when (action) {
            is ProtocolAction.Custom -> handleCustomAction(action)
            else -> ActionResult.Error("UNSUPPORTED_ACTION", "Not supported on Mumble")
        }

    private suspend fun handleCustomAction(action: ProtocolAction.Custom): ActionResult =
        handleVoiceControlAction(action)
            ?: handleChannelCertAction(action)
            ?: ActionResult.Error("UNSUPPORTED_ACTION", "Unknown Mumble action")

    private fun handleVoiceControlAction(action: ProtocolAction.Custom): ActionResult? =
        when (action.actionId) {
            "set_voice_mode" -> {
                val mode =
                    MumbleVoiceMode.entries.firstOrNull { it.name == action.params["mode"] } ?: MumbleVoiceMode.PTT
                voiceEngine.mode = mode
                _serverState.value = _serverState.value.copy(voiceMode = mode)
                ActionResult.Ok(mapOf("mode" to mode.name))
            }
            "ptt_pressed" -> {
                voiceEngine.pttPressed = action.params["pressed"] == "true"
                ActionResult.Ok()
            }
            "set_muted" -> {
                val muted = action.params["enabled"] == "true"
                voiceEngine.muted = muted
                _serverState.value = _serverState.value.copy(muted = muted)
                outStream?.let {
                    val payload = MumbleWireCodec.encodeSelfMuteDeaf(muted, _serverState.value.deafened)
                    writeFrameSafe(it, MumbleControlType.USER_STATE, payload)
                }
                ActionResult.Ok()
            }
            "set_deafened" -> {
                val deaf = action.params["enabled"] == "true"
                voiceEngine.deafened = deaf
                _serverState.value = _serverState.value.copy(deafened = deaf)
                outStream?.let {
                    val payload = MumbleWireCodec.encodeSelfMuteDeaf(_serverState.value.muted, deaf)
                    writeFrameSafe(it, MumbleControlType.USER_STATE, payload)
                }
                ActionResult.Ok()
            }
            "set_position" -> {
                val x = action.params["x"]?.toFloatOrNull() ?: 0f
                val y = action.params["y"]?.toFloatOrNull() ?: 0f
                val z = action.params["z"]?.toFloatOrNull() ?: 0f
                voiceEngine.position = Triple(x, y, z)
                ActionResult.Ok()
            }
            else -> null
        }

    private suspend fun handleChannelCertAction(action: ProtocolAction.Custom): ActionResult? =
        when (action.actionId) {
            "join_channel" -> {
                val chanId = action.params["channel_id"]?.toIntOrNull() ?: 0
                outStream?.let {
                    writeFrameSafe(it, MumbleControlType.USER_STATE, MumbleWireCodec.encodeJoinChannel(chanId))
                }
                _serverState.value = _serverState.value.copy(currentChannelId = chanId)
                ActionResult.Ok()
            }
            "local_mute_user" -> {
                val sid =
                    action.params["session_id"]?.toIntOrNull()
                        ?: return ActionResult.Error("BAD_ID", "Bad session")
                val users = _serverState.value.users.toMutableMap()
                users[sid]?.let { users[sid] = it.copy(isLocalMuted = !it.isLocalMuted) }
                _serverState.value = _serverState.value.copy(users = users)
                ActionResult.Ok()
            }
            "send_direct_user" -> {
                val sid =
                    action.params["session_id"]?.toIntOrNull()
                        ?: return ActionResult.Error("BAD_ID", "Bad session")
                val body = action.params["body"].orEmpty()
                outStream?.let {
                    val payload = MumbleWireCodec.encodeDirectTextMessage(sid, body)
                    writeFrameSafe(it, MumbleControlType.TEXT_MESSAGE, payload)
                }
                ActionResult.Ok()
            }
            "export_cert_p12" -> {
                val b64 = host.readSecret(certSecretKey()).orEmpty()
                ActionResult.Ok(mapOf("p12_b64" to b64, "fingerprint" to _serverState.value.certFingerprint.orEmpty()))
            }
            "import_cert_p12" -> {
                val b64 = action.params["p12_b64"].orEmpty()
                if (b64.isNotBlank()) host.writeSecret(certSecretKey(), b64)
                ActionResult.Ok()
            }
            "get_state_summary" -> ActionResult.Ok(mapOf("state_json" to json.encodeToString(_serverState.value)))
            else -> null
        }

    private suspend fun readControlLoop(input: DataInputStream) {
        while (scope.isActive) {
            val frame = runCatching { MumbleWireCodec.readControlFrame(input) }.getOrNull() ?: break
            handleFrame(frame)
        }
        if (_state.value == ConnectionState.ONLINE) updateState(ConnectionState.OFFLINE, "Connection closed")
    }

    private fun handleFrame(frame: MumbleControlFrame) {
        when (frame.type) {
            MumbleControlType.SERVER_SYNC -> {
                selfSessionId = MumbleWireCodec.decodeVarintField(frame.payload, 1)?.toInt() ?: -1
                updateState(ConnectionState.ONLINE, "Synced with Mumble server")
                voiceEngine.startAudio()
            }
            MumbleControlType.CRYPT_SETUP -> handleCryptSetup(frame.payload)
            MumbleControlType.CHANNEL_STATE -> handleChannelState(frame.payload)
            MumbleControlType.CHANNEL_REMOVE -> handleChannelRemove(frame.payload)
            MumbleControlType.USER_STATE -> handleUserState(frame.payload)
            MumbleControlType.USER_REMOVE -> handleUserRemove(frame.payload)
            MumbleControlType.PERMISSION_QUERY -> handlePermissionQuery(frame.payload)
            MumbleControlType.UDP_TUNNEL -> voiceEngine.handleIncomingTunnelPacket(frame.payload)
            MumbleControlType.REJECT -> updateState(ConnectionState.AUTH_ERROR, "Mumble rejected login")
            MumbleControlType.TEXT_MESSAGE -> handleTextMessage(frame.payload)
            MumbleControlType.PING -> Unit
            else -> Unit
        }
    }

    private fun handleCryptSetup(payload: ByteArray) {
        val key = MumbleWireCodec.decodeBytesField(payload, 1) ?: return
        val clientNonce = MumbleWireCodec.decodeBytesField(payload, 2) ?: return
        val serverNonce = MumbleWireCodec.decodeBytesField(payload, 3) ?: return
        voiceEngine.configureCrypto(key, clientNonce, serverNonce, activeServerHost, activeServerPort)
    }

    private fun handleChannelState(payload: ByteArray) {
        val id = MumbleWireCodec.decodeVarintField(payload, 1)?.toInt() ?: return
        val parent = MumbleWireCodec.decodeVarintField(payload, 2)?.toInt() ?: 0
        val existing = _serverState.value.channels[id]
        val name = MumbleWireCodec.decodeStringField(payload, 3) ?: existing?.name ?: "Channel $id"
        val updated = _serverState.value.channels.toMutableMap()
        updated[id] = MumbleChannelNode(id, parent, name, existing?.permissions ?: 0L)
        _serverState.value = _serverState.value.copy(channels = updated)
    }

    private fun handleChannelRemove(payload: ByteArray) {
        val id = MumbleWireCodec.decodeVarintField(payload, 1)?.toInt() ?: return
        _serverState.value = _serverState.value.copy(channels = _serverState.value.channels - id)
    }

    private fun handleUserState(payload: ByteArray) {
        val sid = MumbleWireCodec.decodeVarintField(payload, 1)?.toInt() ?: return
        val existing = _serverState.value.users[sid]
        val name = MumbleWireCodec.decodeStringField(payload, 3) ?: existing?.name ?: "User $sid"
        val chan = MumbleWireCodec.decodeVarintField(payload, 5)?.toInt() ?: existing?.channelId ?: 0
        val priority = MumbleWireCodec.decodeVarintField(payload, 16) == 1L
        val updated = _serverState.value.users.toMutableMap()
        updated[sid] =
            MumbleUserNode(
                sessionId = sid,
                name = name,
                channelId = chan,
                isTalking = existing?.isTalking == true,
                isLocalMuted = existing?.isLocalMuted == true,
                isPrioritySpeaker = priority,
            )
        _serverState.value = _serverState.value.copy(users = updated)
    }

    private fun handleUserRemove(payload: ByteArray) {
        val sid = MumbleWireCodec.decodeVarintField(payload, 1)?.toInt() ?: return
        _serverState.value = _serverState.value.copy(users = _serverState.value.users - sid)
    }

    private fun handlePermissionQuery(payload: ByteArray) {
        val chanId = MumbleWireCodec.decodeVarintField(payload, 1)?.toInt() ?: return
        val perms = MumbleWireCodec.decodeVarintField(payload, 2) ?: return
        val channels = _serverState.value.channels.toMutableMap()
        channels[chanId]?.let { channels[chanId] = it.copy(permissions = perms) }
        _serverState.value = _serverState.value.copy(channels = channels)
    }

    private fun handleTextMessage(payload: ByteArray) {
        val body = MumbleWireCodec.decodeStringField(payload, 5) ?: return
        val actor = MumbleWireCodec.decodeVarintField(payload, 1)?.toInt()
        val sender = actor?.let { _serverState.value.users[it]?.name } ?: "Mumble"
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
                    senderAddress = sender,
                    senderDisplayName = sender,
                    bodyText = body,
                    timestampMs = clock.nowMs(),
                    status = MessageStatus.DELIVERED,
                    encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                ),
            ),
        )
    }

    private fun setSelfTalking(talking: Boolean) {
        if (selfSessionId < 0) return
        val users = _serverState.value.users.toMutableMap()
        val existing = users[selfSessionId] ?: return
        if (existing.isTalking == talking) return
        users[selfSessionId] = existing.copy(isTalking = talking)
        _serverState.value = _serverState.value.copy(users = users)
    }

    private suspend fun loadOrCreateClientCert(commonName: String): ByteArray {
        val existing = host.readSecret(certSecretKey())
        if (!existing.isNullOrBlank()) {
            return Base64.getDecoder().decode(existing)
        }
        val generated = X509ClientCertManager.generatePkcs12(commonName, CERT_PASS.toCharArray())
        host.writeSecret(certSecretKey(), Base64.getEncoder().encodeToString(generated))
        return generated
    }

    private fun certSecretKey(): String = "mumble_p12_${account.id.value}"

    @Synchronized
    private fun writeFrameSafe(
        out: DataOutputStream,
        type: MumbleControlType,
        payload: ByteArray,
    ) {
        runCatching { MumbleWireCodec.writeControlFrame(out, type, payload) }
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
        private const val CERT_PASS = "birmessenger-mumble"
    }
}
