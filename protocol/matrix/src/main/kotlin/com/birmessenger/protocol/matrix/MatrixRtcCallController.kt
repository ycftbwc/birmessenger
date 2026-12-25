package com.birmessenger.protocol.matrix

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
import io.livekit.android.LiveKit
import io.livekit.android.RoomOptions
import io.livekit.android.e2ee.E2EEOptions
import io.livekit.android.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.matrix.rustcomponents.sdk.Client
import java.util.UUID

data class MatrixRtcCallRequest(
    val identityId: IdentityId,
    val accountId: AccountId,
    val roomId: String,
    val livekitUrl: String,
    val slotId: String,
    val e2eeSharedKey: String,
    val withVideo: Boolean,
    val nowMs: Long,
)

/**
 * Self-contained in-app MatrixRTC controller using LiveKit (Apache-2.0) and MSC4143/MSC4195.
 * Supports mute, video toggle, camera switch, E2EE shared key, and Telecom bridge.
 * Never delegates calls to external Element Call or Jitsi apps.
 */
class MatrixRtcCallController(
    private val appContext: Context,
    private val telecomCallBridge: TelecomCallBridge,
    dispatchers: AppDispatchers,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private var telecomJob: Job? = null
    private var activeRoom: Room? = null
    private val _activeCall = MutableStateFlow<CallRecord?>(null)
    val activeCall: StateFlow<CallRecord?> = _activeCall.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _isVideoEnabled = MutableStateFlow(false)
    val isVideoEnabled: StateFlow<Boolean> = _isVideoEnabled.asStateFlow()

    suspend fun joinCall(
        client: Client,
        request: MatrixRtcCallRequest,
    ): Result<Unit> =
        runCatching {
            val serverName = MatrixAddressValidator.extractServerName(client.userId())
            val token =
                client.rtcLivekitGetToken(
                    url = request.livekitUrl,
                    roomId = request.roomId,
                    slotId = request.slotId,
                    memberId = client.userId(),
                    serverName = serverName,
                )
            val e2eeOptions =
                E2EEOptions().apply {
                    keyProvider.setSharedKey(request.e2eeSharedKey)
                }
            val lkRoom =
                LiveKit.create(
                    appContext = appContext.applicationContext,
                    options =
                        RoomOptions(
                            adaptiveStream = true,
                            dynacast = true,
                            e2eeOptions = e2eeOptions,
                        ),
                )
            lkRoom.connect(request.livekitUrl, token)
            lkRoom.localParticipant.setMicrophoneEnabled(true)
            lkRoom.localParticipant.setCameraEnabled(request.withVideo)
            activeRoom = lkRoom
            _isMuted.value = false
            _isVideoEnabled.value = request.withVideo
            _activeCall.value =
                CallRecord(
                    id = CallId(UUID.randomUUID().toString()),
                    identityId = request.identityId,
                    accountId = request.accountId,
                    protocol = ProtocolType.MATRIX,
                    direction = MessageDirection.OUTGOING,
                    isVideo = request.withVideo,
                    state = "ACTIVE",
                    startedAtMs = request.nowMs,
                    securityLevel = SecurityLevel.E2EE_UNVERIFIED,
                )
            registerTelecom(request.roomId, request.withVideo)
            Unit
        }

    suspend fun setMuted(muted: Boolean) {
        _isMuted.value = muted
        activeRoom?.localParticipant?.setMicrophoneEnabled(!muted)
    }

    suspend fun setVideoEnabled(enabled: Boolean) {
        _isVideoEnabled.value = enabled
        activeRoom?.localParticipant?.setCameraEnabled(enabled)
    }

    fun leaveCall() {
        telecomJob?.cancel()
        telecomJob = null
        activeRoom?.disconnect()
        activeRoom = null
        _isMuted.value = false
        _isVideoEnabled.value = false
        _activeCall.value = _activeCall.value?.copy(state = "ENDED")
    }

    private fun registerTelecom(
        roomId: String,
        withVideo: Boolean,
    ) {
        telecomJob?.cancel()
        telecomJob =
            scope.launch {
                telecomCallBridge.registerCall(
                    request =
                        VoipCallRequest(
                            displayName = roomId,
                            addressUri = "matrix:$roomId",
                            isIncoming = false,
                            isVideo = withVideo,
                        ),
                    onAnswer = {},
                    onDisconnect = { leaveCall() },
                    onSetActive = {},
                    onSetInactive = {},
                    block = {},
                )
            }
    }
}
