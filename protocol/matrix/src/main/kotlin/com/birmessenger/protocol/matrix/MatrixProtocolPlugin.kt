package com.birmessenger.protocol.matrix

import android.content.Context
import com.birmessenger.core.common.AppClock
import com.birmessenger.core.common.AppDispatchers
import com.birmessenger.core.model.Account
import com.birmessenger.core.model.ProtocolType
import com.birmessenger.core.protocol.OnboardingDescriptor
import com.birmessenger.core.protocol.OnboardingField
import com.birmessenger.core.protocol.ProtocolCapabilities
import com.birmessenger.core.protocol.ProtocolExtensionDescriptor
import com.birmessenger.core.protocol.ProtocolHost
import com.birmessenger.core.protocol.ProtocolPlugin
import com.birmessenger.core.protocol.ProtocolSession
import com.birmessenger.core.telecom.TelecomCallBridge

class MatrixProtocolPlugin(
    private val context: Context,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
    private val telecomCallBridge: TelecomCallBridge,
) : ProtocolPlugin {
    override val type: ProtocolType = ProtocolType.MATRIX
    override val displayName: String = "Matrix"
    override val capabilities: ProtocolCapabilities =
        ProtocolCapabilities(
            supportsE2ee = true,
            supportsGroups = true,
            supportsThreads = true,
            supportsReplies = true,
            supportsReactions = true,
            supportsEdits = true,
            supportsRetractions = true,
            supportsTyping = true,
            supportsReadReceipts = true,
            supportsMedia = true,
            supportsVoiceNotes = true,
            supportsAudioCalls = true,
            supportsVideoCalls = true,
            supportsSearchRemote = true,
        )

    override fun createSession(
        account: Account,
        host: ProtocolHost,
    ): ProtocolSession =
        MatrixSession(
            context = context.applicationContext,
            account = account,
            host = host,
            clock = clock,
            dispatchers = dispatchers,
            rtcController = MatrixRtcCallController(context.applicationContext, telecomCallBridge, dispatchers),
        )

    override fun onboardingSchema(): OnboardingDescriptor =
        OnboardingDescriptor(
            protocol = ProtocolType.MATRIX,
            title = "Matrix (Rust SDK + E2EE)",
            summary = "Self-contained Sliding Sync client with built-in OLM/Megolm E2EE and in-app MatrixRTC calls.",
            fields =
                listOf(
                    OnboardingField(
                        key = "homeserverUrl",
                        label = "Homeserver URL",
                        required = true,
                        defaultValue = "https://matrix-client.matrix.org",
                        placeholder = "https://matrix.example.org",
                    ),
                    OnboardingField(
                        key = "username",
                        label = "Username or @user:server",
                        required = true,
                        placeholder = "@alice:matrix.org",
                    ),
                    OnboardingField(
                        key = "password",
                        label = "Password",
                        required = false,
                        isSecret = true,
                    ),
                    OnboardingField(
                        key = "oauth_token",
                        label = "Access token (optional, for OAuth2/SSO)",
                        required = false,
                        isSecret = true,
                    ),
                ),
            supportsOAuthCustomTab = true,
            supportsQrSetup = false,
        )

    override fun extensions(): List<ProtocolExtensionDescriptor> =
        listOf(
            ProtocolExtensionDescriptor(
                id = "matrix_rtc",
                label = "In-App MatrixRTC",
                description = "LiveKit SFU (Apache-2.0) audio/video calls with frame E2EE — zero external apps.",
            ),
            ProtocolExtensionDescriptor(
                id = "matrix_cross_signing",
                label = "Cross-Signing & Backup",
                description = "Rust SDK device verification and encrypted room key backup.",
            ),
        )
}
