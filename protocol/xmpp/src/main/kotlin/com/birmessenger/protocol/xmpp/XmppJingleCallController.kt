package com.birmessenger.protocol.xmpp

import android.content.Context
import com.birmessenger.core.common.AppDispatchers
import com.birmessenger.core.model.AccountId
import com.birmessenger.core.model.CallId
import com.birmessenger.core.model.CallRecord
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.model.MessageDirection
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.model.SecurityLevel
import com.birmessenger.core.telecom.TelecomCallBridge
import com.birmessenger.core.telecom.VoipCallRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import java.util.UUID

data class XmppJingleCallRequest(
    val identityId: IdentityId,
    val accountId: AccountId,
    val peerJid: String,
    val withVideo: Boolean,
    val nowMs: Long,
)

/**
 * Self-contained XMPP Jingle A/V controller backed by stream-webrtc-android and Telecom.
 */
class XmppJingleCallController(
    private val appContext: Context,
    private val telecomCallBridge: TelecomCallBridge,
    dispatchers: AppDispatchers,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private var telecomJob: Job? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null

    private val _activeCall = MutableStateFlow<CallRecord?>(null)
    val activeCall: StateFlow<CallRecord?> = _activeCall.asStateFlow()

    fun initiateCall(
        request: XmppJingleCallRequest,
        onSendSignalingXml: (String) -> Unit,
    ): Result<String> =
        runCatching {
            val callId = UUID.randomUUID().toString()
            ensureFactory()
            onSendSignalingXml(XmppCustomXeps.buildJingleProposeXml(callId, request.withVideo))
            _activeCall.value =
                CallRecord(
                    id = CallId(callId),
                    identityId = request.identityId,
                    accountId = request.accountId,
                    protocol = ProtocolType.XMPP,
                    direction = MessageDirection.OUTGOING,
                    isVideo = request.withVideo,
                    state = "RINGING",
                    startedAtMs = request.nowMs,
                    securityLevel = SecurityLevel.E2EE_UNVERIFIED,
                )
            telecomJob?.cancel()
            telecomJob =
                scope.launch {
                    telecomCallBridge.registerCall(
                        request =
                            VoipCallRequest(
                                displayName = request.peerJid,
                                addressUri = "xmpp:${request.peerJid}",
                                isIncoming = false,
                                isVideo = request.withVideo,
                            ),
                        onAnswer = {},
                        onDisconnect = { endCall(onSendSignalingXml) },
                        onSetActive = {},
                        onSetInactive = {},
                        block = {},
                    )
                }
            callId
        }

    fun endCall(onSendSignalingXml: (String) -> Unit = {}) {
        telecomJob?.cancel()
        telecomJob = null
        val currentId = _activeCall.value?.id?.value
        if (currentId != null) {
            onSendSignalingXml(XmppCustomXeps.buildJingleActionXml("retract", currentId))
        }
        peerConnection?.close()
        peerConnection = null
        _activeCall.value = _activeCall.value?.copy(state = "ENDED")
    }

    private fun ensureFactory(): PeerConnectionFactory {
        factory?.let { return it }
        val initOptions = PeerConnectionFactory.InitializationOptions.builder(appContext).createInitializationOptions()
        PeerConnectionFactory.initialize(initOptions)
        val created = PeerConnectionFactory.builder().createPeerConnectionFactory()
        factory = created
        return created
    }
}
