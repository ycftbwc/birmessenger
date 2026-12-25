package com.birmessenger.protocol.sip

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
import org.linphone.core.Call
import org.linphone.core.ChatMessage
import org.linphone.core.ChatRoom
import org.linphone.core.Core
import org.linphone.core.CoreListenerStub
import org.linphone.core.Factory
import org.linphone.core.MediaEncryption
import org.linphone.core.RegistrationState
import org.linphone.core.TransportType
import org.linphone.core.Account as LinphoneAccount

@Serializable
private data class SipAccountConfig(
    val username: String = "",
    val domain: String = "",
    val server: String = "",
    val mediaEncryption: String = "ZRTP",
)

/**
 * Self-contained SIP session backed by Linphone SDK 5.5.52 with mandatory TLS,
 * ZRTP/SRTP media encryption, SAS verification, SIP MESSAGE IM, and Android Telecom bridge.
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
                val domain =
                    cfg.domain.ifBlank {
                        SipUriValidator.extractDomain(account.address).orEmpty()
                    }
                require(user.isNotBlank() && domain.isNotBlank()) { "SIP username and domain required" }
                val password =
                    host.readSecret("sip_password_${account.id.value}")
                        ?: host.readSecret(account.secretRef ?: "")
                        ?: error("Missing SIP password")

                val factory = Factory.instance()
                val linphoneCore = factory.createCore(null, null, context.applicationContext)
                val enc =
                    if (cfg.mediaEncryption.equals("SRTP", ignoreCase = true)) {
                        MediaEncryption.SRTP
                    } else {
                        MediaEncryption.ZRTP
                    }
                linphoneCore.setMediaEncryption(enc)
                linphoneCore.isMediaEncryptionMandatory = true

                val identityAddr = factory.createAddress("sip:$user@$domain") ?: error("Invalid SIP identity")
                val serverHost = cfg.server.ifBlank { domain }
                val serverAddr = factory.createAddress("sip:$serverHost;transport=tls") ?: error("Invalid SIP server")
                val params = linphoneCore.createAccountParams()
                params.setIdentityAddress(identityAddr)
                params.setServerAddress(serverAddr)
                params.setTransport(TransportType.Tls)
                params.setRegisterEnabled(true)

                val auth = factory.createAuthInfo(user, null, password, null, null, domain)
                linphoneCore.addAuthInfo(auth)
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

    fun placeCall(peerUri: String): Result<Unit> =
        runCatching {
            val linphoneCore = core ?: error("SIP not connected")
            val addr = Factory.instance().createAddress(peerUri) ?: error("Invalid SIP URI: $peerUri")
            val call = linphoneCore.inviteAddress(addr) ?: error("SIP INVITE failed")
            activeCall = call
            registerTelecomCall(peerUri, isIncoming = false)
            Unit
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
        val linphoneCore =
            core
                ?: return SendResult.Failed("OFFLINE", "SIP core not connected", retryable = true)
        return withContext(dispatchers.io) {
            runCatching {
                val peerAddr =
                    Factory.instance().createAddress(request.nativeTarget)
                        ?: error("Invalid SIP URI: ${request.nativeTarget}")
                val room =
                    linphoneCore.getChatRoom(peerAddr)
                        ?: linphoneCore.createChatRoom(peerAddr)
                        ?: error("Unable to open SIP chat room")
                val msg = room.createMessageFromUtf8(request.bodyText)
                msg.send()
                SendResult.Sent(
                    nativeMessageId = "sip_${request.localMessageId.value}",
                    serverTimestampMs = clock.nowMs(),
                    encryptionLevel = SecurityLevel.TRANSPORT_TLS,
                )
            }.getOrElse { err ->
                SendResult.Failed(
                    code = "SIP_SEND_FAILED",
                    message = SecretRedactor.redact(err.message ?: "SIP MESSAGE failed"),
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
                    "call" ->
                        placeCall(action.params["uri"].orEmpty()).fold(
                            onSuccess = { ActionResult.Ok() },
                            onFailure = { ActionResult.Error("CALL_FAILED", it.message ?: "Call failed") },
                        )
                    "verify_sas" -> {
                        verifyZrtpSas(action.params["verified"] == "true")
                        ActionResult.Ok()
                    }
                    else -> ActionResult.Error("UNSUPPORTED_ACTION", "Unknown SIP action")
                }
            else -> ActionResult.Error("UNSUPPORTED_ACTION", "Not supported on SIP")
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
                    registerTelecomCall(call.remoteAddress.asStringUriOnly(), isIncoming = true)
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
                val convId = ConversationId("sip_${account.id.value}_$sender")
                val msgId = "sip_${clock.nowMs()}"
                _events.tryEmit(
                    ProtocolEvent.MessageReceived(
                        Message(
                            id = MessageId(msgId),
                            conversationId = convId,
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
                            isVideo = false,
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
    }
}
