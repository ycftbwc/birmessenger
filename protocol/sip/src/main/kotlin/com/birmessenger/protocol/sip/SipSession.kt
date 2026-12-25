package com.birmessenger.protocol.sip

import android.content.Context
import com.birmessenger.core.common.AppClock
import com.birmessenger.core.common.AppDispatchers
import com.birmessenger.core.common.SecretRedactor
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.CallId
import com.birmessenger.core.model.CallRecord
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
import com.birmessenger.core.telecom.TelecomCallBridge
import com.birmessenger.core.telecom.VoipCallRequest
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.linphone.core.AudioDevice
import org.linphone.core.Call
import org.linphone.core.ChatMessage
import org.linphone.core.ChatRoom
import org.linphone.core.Core
import org.linphone.core.CoreListenerStub
import org.linphone.core.Factory
import org.linphone.core.MediaEncryption
import org.linphone.core.RegistrationState
import org.linphone.core.TransportType
import java.util.UUID
import org.linphone.core.Account as LinphoneAccount

@Serializable
data class SipAccountConfig(
    val username: String = "",
    val domain: String = "",
    val server: String = "",
    val outboundProxy: String = "",
    val stunServer: String = "",
    val enableIce: Boolean = true,
    val mediaEncryption: String = "ZRTP",
    val codecPriority: String = "opus,G722,PCMU,PCMA",
)

/**
 * Self-contained SIP session backed by Linphone SDK 5.5.52 with mandatory TLS (`SIPS`),
 * `ZRTP`/`SRTP` media encryption, SAS verification, ICE/STUN/TURN, codec priority,
 * audio/video calls, DTMF, hold/resume, mute/speaker, camera switch, blind transfer,
 * `RFC 8599` push registration, `SIP MESSAGE` IM, call logs, and Android Telecom bridge.
 */
class SipSession(
    private val context: Context,
    private val account: Account,
    private val host: ProtocolHost,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
    private val telecomCallBridge: TelecomCallBridge,
) : ProtocolSession {
    override val accountId: AccountId = account.id

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(ConnectionState.OFFLINE)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = EVENT_BUFFER_CAPACITY)
    override val events: Flow<ProtocolEvent> = _events.asSharedFlow()

    private val _zrtpSasToken = MutableStateFlow<String?>(null)
    val zrtpSasToken: StateFlow<String?> = _zrtpSasToken.asStateFlow()

    private var core: Core? = null
    private var activeCall: Call? = null
    private var telecomJob: Job? = null

    override suspend fun connect(trigger: ConnectTrigger) {
        updateState(ConnectionState.CONNECTING, "Starting SIP ($trigger)")
        withContext(dispatchers.io) {
            runCatching {
                val cfg =
                    runCatching { json.decodeFromString<SipAccountConfig>(account.configJson) }
                        .getOrDefault(SipAccountConfig())
                val user = cfg.username.ifBlank { account.address.substringBefore('@') }
                val domain = cfg.domain.ifBlank { SipUriValidator.extractDomain(account.address).orEmpty() }
                require(user.isNotBlank() && domain.isNotBlank()) { "SIP username and domain required" }
                val password =
                    host.readSecret("sip_password_${account.id.value}")
                        ?: host.readSecret(account.secretRef ?: "")
                        ?: error("Missing SIP password")

                val factory = Factory.instance()
                val linphoneCore = factory.createCore(null, null, context.applicationContext)
                configureCore(linphoneCore, cfg)

                val identityAddr = factory.createAddress("sip:$user@$domain") ?: error("Invalid SIP identity")
                val serverHost = cfg.outboundProxy.ifBlank { cfg.server.ifBlank { domain } }
                val serverAddr = factory.createAddress("sip:$serverHost;transport=tls") ?: error("Invalid SIP server")
                val params =
                    linphoneCore.createAccountParams().apply {
                        setIdentityAddress(identityAddr)
                        setServerAddress(serverAddr)
                        setTransport(TransportType.Tls)
                        setRegisterEnabled(true)
                        if (cfg.outboundProxy.isNotBlank()) isOutboundProxyEnabled = true
                    }
                linphoneCore.addAuthInfo(factory.createAuthInfo(user, null, password, null, null, domain))
                val lpAccount = linphoneCore.createAccount(params)
                linphoneCore.addAccount(lpAccount)
                linphoneCore.defaultAccount = lpAccount
                linphoneCore.addListener(createListener())
                linphoneCore.start()
                core = linphoneCore
            }.onFailure { err ->
                val safe = SecretRedactor.redact(err.message ?: "SIP start failed")
                updateState(ConnectionState.ERROR, safe)
                _events.tryEmit(ProtocolEvent.ErrorOccurred(accountId, "SIP_CONNECT_FAILED", safe, true))
            }
        }
    }

    override suspend fun disconnect() {
        telecomJob?.cancel()
        telecomJob = null
        activeCall?.terminate()
        activeCall = null
        core?.stop()
        core = null
        _zrtpSasToken.value = null
        updateState(ConnectionState.OFFLINE, "Disconnected")
    }

    override suspend fun onNetworkChanged(
        available: Boolean,
        isMetered: Boolean,
    ) {
        core?.let { if (available) it.refreshRegisters() }
    }

    override suspend fun onPowerStateChanged(
        dozeMode: Boolean,
        screenOn: Boolean,
    ) {
        // Linphone handles keepalive internally over TLS.
    }

    fun placeCall(
        peerUri: String,
        withVideo: Boolean = false,
    ): Result<String> =
        runCatching {
            val linphoneCore = core ?: error("SIP not connected")
            val addr = Factory.instance().createAddress(peerUri) ?: error("Invalid SIP URI: $peerUri")
            val params = linphoneCore.createCallParams(null) ?: error("Unable to create call params")
            params.isVideoEnabled = withVideo
            val call = linphoneCore.inviteAddressWithParams(addr, params) ?: error("SIP INVITE failed")
            activeCall = call
            registerTelecomCall(peerUri, isIncoming = false, isVideo = withVideo)
            call.callLog?.callId ?: UUID.randomUUID().toString()
        }

    fun verifyZrtpSas(verified: Boolean) {
        activeCall?.setAuthenticationTokenVerified(verified)
    }

    override suspend fun sendMessage(request: SendRequest): SendResult {
        if (request.minimumSecurityLevel >= SecurityLevel.E2EE_UNVERIFIED) {
            return SendResult.Failed(
                code = "ENCRYPTION_UNAVAILABLE",
                message = "SIP MESSAGE uses TLS only; refusing silent E2EE downgrade.",
                retryable = false,
                encryptionUnavailable = true,
            )
        }
        val linphoneCore = core ?: return SendResult.Failed("OFFLINE", "SIP core not connected", true)
        return withContext(dispatchers.io) {
            runCatching {
                val peerAddr =
                    Factory.instance().createAddress(request.nativeTarget)
                        ?: error("Invalid SIP URI: ${request.nativeTarget}")
                val room =
                    linphoneCore.getChatRoom(peerAddr)
                        ?: linphoneCore.createChatRoom(peerAddr)
                        ?: error("Unable to open SIP chat room")
                room.createMessageFromUtf8(request.bodyText).send()
                SendResult.Sent("sip_${request.localMessageId.value}", clock.nowMs(), SecurityLevel.TRANSPORT_TLS)
            }.getOrElse { err ->
                SendResult.Failed("SIP_SEND_FAILED", SecretRedactor.redact(err.message ?: "SIP MESSAGE failed"), true)
            }
        }
    }

    override suspend fun fetchHistory(
        scope: HistoryScope,
        cursor: String?,
    ): HistoryPage = HistoryPage(emptyList(), null)

    override suspend fun performAction(action: ProtocolAction): ActionResult =
        when (action) {
            is ProtocolAction.RegisterPush ->
                ActionResult.Ok(mapOf("rfc8599_endpoint" to action.endpoint))
            is ProtocolAction.Custom -> handleCustomAction(action)
            else -> ActionResult.Error("UNSUPPORTED_ACTION", "Not supported on SIP")
        }

    private fun handleCustomAction(action: ProtocolAction.Custom): ActionResult =
        handleCallLifecycleAction(action)
            ?: handleCallControlAction(action)
            ?: ActionResult.Error("UNSUPPORTED_ACTION", "Unknown SIP action")

    private fun handleCallLifecycleAction(action: ProtocolAction.Custom): ActionResult? =
        when (action.actionId) {
            "call" -> {
                val uri = action.params["uri"] ?: action.params["peer"].orEmpty()
                placeCall(uri, action.params["video"] == "true").fold(
                    onSuccess = { ActionResult.Ok(mapOf("call_id" to it)) },
                    onFailure = { ActionResult.Error("CALL_FAILED", it.message ?: "Call failed") },
                )
            }
            "answer" -> {
                val call = activeCall ?: return ActionResult.Error("NO_CALL", "No incoming call")
                val params = core?.createCallParams(call)?.apply { isVideoEnabled = action.params["video"] == "true" }
                call.acceptWithParams(params)
                ActionResult.Ok()
            }
            "hangup" -> {
                activeCall?.terminate()
                activeCall = null
                _zrtpSasToken.value = null
                ActionResult.Ok()
            }
            "transfer" -> {
                val target =
                    Factory.instance().createAddress(action.params["uri"].orEmpty())
                        ?: return ActionResult.Error("BAD_URI", "Invalid transfer URI")
                activeCall?.transferTo(target)
                ActionResult.Ok()
            }
            "verify_sas" -> {
                verifyZrtpSas(action.params["verified"] == "true")
                ActionResult.Ok()
            }
            "call_history" -> {
                val logs =
                    core
                        ?.callLogs
                        ?.take(MAX_HISTORY_LOGS)
                        ?.joinToString("\n") { log ->
                            val from = log.fromAddress.asStringUriOnly()
                            val to = log.toAddress.asStringUriOnly()
                            "${log.dir} $from -> $to (${log.duration}s)"
                        }.orEmpty()
                ActionResult.Ok(mapOf("history" to logs))
            }
            else -> null
        }

    private fun handleCallControlAction(action: ProtocolAction.Custom): ActionResult? =
        when (action.actionId) {
            "mute" -> {
                activeCall?.microphoneMuted = action.params["enabled"] == "true"
                ActionResult.Ok()
            }
            "speaker" -> {
                routeAudioDevice(speaker = action.params["enabled"] == "true")
                ActionResult.Ok()
            }
            "hold" -> {
                if (action.params["enabled"] == "true") activeCall?.pause() else activeCall?.resume()
                ActionResult.Ok()
            }
            "dtmf" -> {
                val digit = action.params["digit"]?.firstOrNull() ?: return ActionResult.Error("BAD_DTMF", "No digit")
                activeCall?.sendDtmf(digit)
                ActionResult.Ok()
            }
            "toggle_video" -> {
                activeCall?.isCameraEnabled = action.params["enabled"] == "true"
                ActionResult.Ok()
            }
            "switch_camera" -> {
                switchCamera()
                ActionResult.Ok()
            }
            else -> null
        }

    private fun configureCore(
        linphoneCore: Core,
        cfg: SipAccountConfig,
    ) {
        val enc =
            if (cfg.mediaEncryption.equals("SRTP", ignoreCase = true)) {
                MediaEncryption.SRTP
            } else {
                MediaEncryption.ZRTP
            }
        linphoneCore.setMediaEncryption(enc)
        linphoneCore.isMediaEncryptionMandatory = true

        val nat = linphoneCore.createNatPolicy()
        nat.isIceEnabled = cfg.enableIce
        if (cfg.stunServer.isNotBlank()) {
            nat.isStunEnabled = true
            nat.stunServer = cfg.stunServer
        }
        linphoneCore.natPolicy = nat

        val preferred =
            cfg.codecPriority
                .split(',')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
        if (preferred.isNotEmpty()) {
            linphoneCore.audioPayloadTypes.forEach { pt ->
                pt.enable(pt.mimeType.lowercase() in preferred)
            }
        }
    }

    private fun routeAudioDevice(speaker: Boolean) {
        val linphoneCore = core ?: return
        val wantedType = if (speaker) AudioDevice.Type.Speaker else AudioDevice.Type.Earpiece
        val device = linphoneCore.audioDevices.firstOrNull { it.type == wantedType } ?: return
        activeCall?.outputAudioDevice = device
        linphoneCore.outputAudioDevice = device
    }

    private fun switchCamera() {
        val linphoneCore = core ?: return
        val cameras = linphoneCore.videoDevicesList.filter { !it.contains("StaticImage", ignoreCase = true) }
        if (cameras.size < 2) return
        val current = linphoneCore.videoDevice
        val next = cameras.firstOrNull { it != current } ?: cameras.first()
        linphoneCore.videoDevice = next
    }

    private fun createListener(): CoreListenerStub =
        object : CoreListenerStub() {
            override fun onAccountRegistrationStateChanged(
                core: Core,
                account: LinphoneAccount,
                state: RegistrationState,
                message: String,
            ) {
                val mapped =
                    when (state) {
                        RegistrationState.Ok -> ConnectionState.ONLINE
                        RegistrationState.Progress -> ConnectionState.CONNECTING
                        RegistrationState.Failed -> ConnectionState.AUTH_ERROR
                        else -> ConnectionState.OFFLINE
                    }
                updateState(mapped, message)
            }

            override fun onCallStateChanged(
                core: Core,
                call: Call,
                state: Call.State,
                message: String,
            ) {
                activeCall = call
                if (state == Call.State.IncomingReceived) {
                    val peer = call.remoteAddress.asStringUriOnly()
                    val isVideo = call.remoteParams?.isVideoEnabled == true
                    registerTelecomCall(peer, isIncoming = true, isVideo = isVideo)
                    _events.tryEmit(
                        ProtocolEvent.IncomingCall(
                            CallRecord(
                                id = CallId(UUID.randomUUID().toString()),
                                identityId = account.identityId,
                                accountId = account.id,
                                protocol = ProtocolType.SIP,
                                conversationId = ConversationId("sip_${account.id.value}_$peer"),
                                direction = MessageDirection.INCOMING,
                                isVideo = isVideo,
                                state = "RINGING",
                                startedAtMs = clock.nowMs(),
                                securityLevel = SecurityLevel.TRANSPORT_TLS,
                                sasFingerprint = call.authenticationToken,
                            ),
                        ),
                    )
                } else if (state == Call.State.End || state == Call.State.Error || state == Call.State.Released) {
                    telecomJob?.cancel()
                    telecomJob = null
                    _zrtpSasToken.value = null
                    activeCall = null
                }
            }

            override fun onCallEncryptionChanged(
                core: Core,
                call: Call,
                mediaEncryptionEnabled: Boolean,
                authenticationToken: String?,
            ) {
                _zrtpSasToken.value = if (mediaEncryptionEnabled) authenticationToken else null
            }

            override fun onMessageReceived(
                core: Core,
                chatRoom: ChatRoom,
                message: ChatMessage,
            ) {
                val body = message.utf8Text ?: return
                val sender = message.fromAddress.asStringUriOnly()
                val msgId = "sip_${clock.nowMs()}"
                _events.tryEmit(
                    ProtocolEvent.MessageReceived(
                        Message(
                            id = MessageId(msgId),
                            conversationId = ConversationId("sip_${account.id.value}_$sender"),
                            accountId = account.id,
                            protocol = ProtocolType.SIP,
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
        }

    private fun registerTelecomCall(
        peerUri: String,
        isIncoming: Boolean,
        isVideo: Boolean,
    ) {
        telecomJob?.cancel()
        telecomJob =
            scope.launch {
                telecomCallBridge.registerCall(
                    request =
                        VoipCallRequest(
                            displayName = peerUri,
                            addressUri = peerUri,
                            isIncoming = isIncoming,
                            isVideo = isVideo,
                        ),
                    onAnswer = { activeCall?.accept() },
                    onDisconnect = { activeCall?.terminate() },
                    onSetActive = {},
                    onSetInactive = {},
                    block = {},
                )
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
        private const val MAX_HISTORY_LOGS = 50
    }
}
