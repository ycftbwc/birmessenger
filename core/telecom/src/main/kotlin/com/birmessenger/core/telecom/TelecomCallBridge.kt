package com.birmessenger.core.telecom

import android.content.Context
import android.net.Uri
import android.telecom.DisconnectCause
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallsManager
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

data class VoipCallRequest(
    val displayName: String,
    val addressUri: String,
    val isIncoming: Boolean,
    val isVideo: Boolean,
)

/**
 * Shared Android Telecom wrapper (`androidx.core:core-telecom`) used by XMPP Jingle,
 * MatrixRTC, and SIP without depending on any external dialer or softphone app.
 */
class TelecomCallBridge(
    context: Context,
) {
    private val callsManager = CallsManager(context.applicationContext)
    private var registered = false

    @Synchronized
    fun ensureRegistered() {
        if (registered) return
        callsManager.registerAppWithTelecom(CallsManager.CAPABILITY_BASELINE)
        registered = true
    }

    suspend fun registerCall(
        request: VoipCallRequest,
        onAnswer: suspend (callType: Int) -> Unit,
        onDisconnect: suspend (DisconnectCause) -> Unit,
        onSetActive: suspend () -> Unit,
        onSetInactive: suspend () -> Unit,
        block: suspend CallControlScope.() -> Unit,
    ) {
        ensureRegistered()
        val attributes =
            CallAttributesCompat(
                displayName = request.displayName,
                address = Uri.parse(request.addressUri),
                direction =
                    if (request.isIncoming) {
                        CallAttributesCompat.DIRECTION_INCOMING
                    } else {
                        CallAttributesCompat.DIRECTION_OUTGOING
                    },
                callType =
                    if (request.isVideo) {
                        CallAttributesCompat.CALL_TYPE_VIDEO_CALL
                    } else {
                        CallAttributesCompat.CALL_TYPE_AUDIO_CALL
                    },
                callCapabilities = CallAttributesCompat.SUPPORTS_SET_INACTIVE,
            )
        callsManager.addCall(
            callAttributes = attributes,
            onAnswer = onAnswer,
            onDisconnect = onDisconnect,
            onSetActive = onSetActive,
            onSetInactive = onSetInactive,
            block = block,
        )
    }
}

val telecomModule =
    module {
        single { TelecomCallBridge(androidContext()) }
    }
