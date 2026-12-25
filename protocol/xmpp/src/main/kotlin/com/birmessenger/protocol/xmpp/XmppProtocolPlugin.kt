package com.birmessenger.protocol.xmpp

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

class XmppProtocolPlugin(
    private val context: Context,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
    private val telecomCallBridge: TelecomCallBridge,
) : ProtocolPlugin {
    override val type: ProtocolType = ProtocolType.XMPP
    override val displayName: String = "XMPP"
    override val capabilities: ProtocolCapabilities =
        ProtocolCapabilities(
            supportsE2ee = true,
            supportsGroups = true,
            supportsThreads = false,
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
        XmppSession(
            context = context.applicationContext,
            account = account,
            host = host,
            clock = clock,
            dispatchers = dispatchers,
            jingleController = XmppJingleCallController(context.applicationContext, telecomCallBridge, dispatchers),
        )

    override fun onboardingSchema(): OnboardingDescriptor =
        OnboardingDescriptor(
            protocol = ProtocolType.XMPP,
            title = "XMPP (Compliance Suite + OMEMO)",
            summary = "Smack 4.5.0 with strict TLS, OMEMO, SM/CSI, Carbons, MAM, HTTP Upload, and Jingle A/V.",
            fields =
                listOf(
                    OnboardingField(
                        key = "jid",
                        label = "JID (user@domain)",
                        required = true,
                        placeholder = "alice@example.org",
                    ),
                    OnboardingField(
                        key = "password",
                        label = "Password",
                        required = true,
                        isSecret = true,
                    ),
                    OnboardingField(
                        key = "host",
                        label = "Custom server host (optional)",
                        required = false,
                    ),
                    OnboardingField(
                        key = "port",
                        label = "Port",
                        required = false,
                        defaultValue = "5222",
                    ),
                ),
            supportsOAuthCustomTab = false,
            supportsQrSetup = true,
        )

    override fun extensions(): List<ProtocolExtensionDescriptor> =
        listOf(
            ProtocolExtensionDescriptor(
                id = "xmpp_omemo",
                label = "OMEMO + Encrypted Media",
                description = "GPL-3.0 Signal OMEMO store with XEP-0454 aesgcm:// media encryption.",
            ),
            ProtocolExtensionDescriptor(
                id = "xmpp_jingle",
                label = "Jingle A/V Calling",
                description = "Self-contained stream-webrtc-android + XEP-0353 signaling.",
            ),
        )
}
