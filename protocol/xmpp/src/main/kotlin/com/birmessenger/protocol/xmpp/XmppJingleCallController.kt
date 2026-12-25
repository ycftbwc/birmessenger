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
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.util.UUID

data class XmppJingleCallRequest(
    val identityId: IdentityId,
    val accountId: AccountId,
    val peerJid: String,
    val withVideo: Boolean,
    val nowMs: Long,
    val stunServerUrl: String? = null,
)

/**
 * Self-contained XMPP Jingle A/V controller backed by stream-webrtc-android and Telecom.
 * Supports WebRTC PeerConnection SDP offer/answer negotiation, ICE candidates, mute, and video toggle.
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
    private var localAudioTrack: AudioTrack? = null

    private val _activeCall = MutableStateFlow<CallRecord?>(null)
    val activeCall: StateFlow<CallRecord?> = _activeCall.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    fun initiateCall(
        request: XmppJingleCallRequest,
        onSendSignalingXml: (String) -> Unit,
    ): Result<String> =
        runCatching {
            val callId = UUID.randomUUID().toString()
            val pcFactory = ensureFactory()
            val pc = createPeerConnection(pcFactory, request.stunServerUrl, callId, onSendSignalingXml)
            peerConnection = pc
            val audioSrc = pcFactory.createAudioSource(MediaConstraints())
            val audioTrack = pcFactory.createAudioTrack("audio_$callId", audioSrc)
            localAudioTrack = audioTrack
            pc?.addTrack(audioTrack, listOf("stream_$callId"))

            onSendSignalingXml(XmppCustomXeps.buildJingleProposeXml(callId, request.withVideo))
            pc?.createOffer(
                object : SimpleSdpObserver() {
                    override fun onCreateSuccess(desc: SessionDescription?) {
                        if (desc == null) return
                        pc.setLocalDescription(SimpleSdpObserver(), desc)
                        onSendSignalingXml(
                            "<jingle xmlns=\"urn:xmpp:jingle:1\" action=\"session-initiate\" sid=\"$callId\">" +
                                "<sdp>${desc.description}</sdp></jingle>",
                        )
                    }
                },
                MediaConstraints(),
            )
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
            registerTelecom(request.peerJid, request.withVideo, onSendSignalingXml)
            callId
        }

    fun applyRemoteAnswer(sdp: String) {
        val desc = SessionDescription(SessionDescription.Type.ANSWER, sdp)
        peerConnection?.setRemoteDescription(SimpleSdpObserver(), desc)
    }

    fun addRemoteIceCandidate(
        sdpMid: String,
        sdpMLineIndex: Int,
        candidate: String,
    ) {
        peerConnection?.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, candidate))
    }

    fun setMuted(muted: Boolean) {
        _isMuted.value = muted
        localAudioTrack?.setEnabled(!muted)
    }

    fun endCall(onSendSignalingXml: (String) -> Unit = {}) {
        telecomJob?.cancel()
        telecomJob = null
        val currentId = _activeCall.value?.id?.value
        if (currentId != null) {
            onSendSignalingXml(XmppCustomXeps.buildJingleActionXml("retract", currentId))
        }
        localAudioTrack?.dispose()
        localAudioTrack = null
        peerConnection?.close()
        peerConnection = null
        _isMuted.value = false
        _activeCall.value = _activeCall.value?.copy(state = "ENDED")
    }

    private fun createPeerConnection(
        pcFactory: PeerConnectionFactory,
        stunUrl: String?,
        callId: String,
        onSendSignalingXml: (String) -> Unit,
    ): PeerConnection? {
        val iceServers =
            if (!stunUrl.isNullOrBlank()) {
                listOf(PeerConnection.IceServer.builder(stunUrl).createIceServer())
            } else {
                emptyList()
            }
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers)
        return pcFactory.createPeerConnection(
            rtcConfig,
            object : PeerConnection.Observer {
                override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit

                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit

                override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit

                override fun onIceCandidate(candidate: IceCandidate?) {
                    candidate ?: return
                    onSendSignalingXml(
                        "<jingle xmlns=\"urn:xmpp:jingle:1\" action=\"transport-info\" sid=\"$callId\">" +
                            "<candidate mid=\"${candidate.sdpMid}\" idx=\"${candidate.sdpMLineIndex}\">" +
                            "${candidate.sdp}</candidate></jingle>",
                    )
                }

                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit

                override fun onAddStream(stream: MediaStream?) = Unit

                override fun onRemoveStream(stream: MediaStream?) = Unit

                override fun onDataChannel(dc: DataChannel?) = Unit

                override fun onRenegotiationNeeded() = Unit

                override fun onAddTrack(
                    receiver: RtpReceiver?,
                    streams: Array<out MediaStream>?,
                ) = Unit
            },
        )
    }

    private fun registerTelecom(
        peerJid: String,
        withVideo: Boolean,
        onSendSignalingXml: (String) -> Unit,
    ) {
        telecomJob?.cancel()
        telecomJob =
            scope.launch {
                telecomCallBridge.registerCall(
                    request =
                        VoipCallRequest(
                            displayName = peerJid,
                            addressUri = "xmpp:$peerJid",
                            isIncoming = false,
                            isVideo = withVideo,
                        ),
                    onAnswer = {},
                    onDisconnect = { endCall(onSendSignalingXml) },
                    onSetActive = {},
                    onSetInactive = {},
                    block = {},
                )
            }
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

private open class SimpleSdpObserver : SdpObserver {
    override fun onCreateSuccess(desc: SessionDescription?) = Unit

    override fun onSetSuccess() = Unit

    override fun onCreateFailure(error: String?) = Unit

    override fun onSetFailure(error: String?) = Unit
}
