package com.birmessenger.protocol.deltachat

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

class DeltaChatProtocolPlugin(
    private val context: Context,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
) : ProtocolPlugin {
    override val type: ProtocolType = ProtocolType.DELTA_CHAT
    override val displayName: String = "Delta Chat"
    override val capabilities: ProtocolCapabilities =
        ProtocolCapabilities(
            supportsE2ee = true,
            supportsGroups = true,
            supportsThreads = false,
            supportsReplies = true,
            supportsReactions = true,
            supportsEdits = true,
            supportsRetractions = true,
            supportsTyping = false,
            supportsReadReceipts = true,
            supportsMedia = true,
            supportsVoiceNotes = true,
            supportsAudioCalls = false,
            supportsVideoCalls = false,
            supportsSearchRemote = false,
        )

    override fun createSession(
        account: Account,
        host: ProtocolHost,
    ): ProtocolSession =
        DeltaChatSession(
            context = context.applicationContext,
            account = account,
            host = host,
            clock = clock,
            dispatchers = dispatchers,
        )

    override fun onboardingSchema(): OnboardingDescriptor =
        OnboardingDescriptor(
            protocol = ProtocolType.DELTA_CHAT,
            title = "Delta Chat (Autocrypt + Webxdc)",
            summary = "Embedded chatmail/core v2.73.0 JSON-RPC engine — strictly separate from normal Email.",
            fields =
                listOf(
                    OnboardingField(
                        key = "setupUri",
                        label = "dcaccount: or dclogin: URI (optional)",
                        required = false,
                        placeholder = "dcaccount:nine.testrun.org",
                    ),
                    OnboardingField(
                        key = "email",
                        label = "Email address (if manual)",
                        required = false,
                        placeholder = "alice@example.org",
                    ),
                    OnboardingField(
                        key = "password",
                        label = "Password (if manual)",
                        required = false,
                        isSecret = true,
                    ),
                ),
            supportsQrSetup = true,
        )

    override fun extensions(): List<ProtocolExtensionDescriptor> =
        listOf(
            ProtocolExtensionDescriptor(
                id = "deltachat_webxdc",
                label = "Sandboxed Webxdc",
                description = "Offline-only WebView mini-apps with zero external network egress.",
            ),
        )
}
