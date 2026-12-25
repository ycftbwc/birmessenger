package com.birmessenger.protocol.sip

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

class SipProtocolPlugin(
    private val context: Context,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
    private val telecomCallBridge: TelecomCallBridge,
) : ProtocolPlugin {
    override val type: ProtocolType = ProtocolType.SIP
    override val displayName: String = "SIP"
    override val capabilities: ProtocolCapabilities =
        ProtocolCapabilities(
            supportsE2ee = true,
            supportsGroups = false,
            supportsThreads = false,
            supportsReplies = false,
            supportsReactions = false,
            supportsEdits = false,
            supportsRetractions = false,
            supportsTyping = false,
            supportsReadReceipts = false,
            supportsMedia = false,
            supportsVoiceNotes = false,
            supportsAudioCalls = true,
            supportsVideoCalls = true,
            supportsSearchRemote = false,
        )

    override fun createSession(
        account: Account,
        host: ProtocolHost,
    ): ProtocolSession =
        SipSession(
            context = context.applicationContext,
            account = account,
            host = host,
            clock = clock,
            dispatchers = dispatchers,
            telecomCallBridge = telecomCallBridge,
        )

    override fun onboardingSchema(): OnboardingDescriptor =
        OnboardingDescriptor(
            protocol = ProtocolType.SIP,
            title = "SIP (TLS + SRTP/ZRTP + Telecom)",
            summary = "Self-contained Linphone 5.5.52 calling with mandatory ZRTP/SRTP and SIP MESSAGE.",
            fields =
                listOf(
                    OnboardingField(
                        key = "username",
                        label = "SIP username",
                        required = true,
                        placeholder = "alice",
                    ),
                    OnboardingField(
                        key = "domain",
                        label = "SIP domain",
                        required = true,
                        placeholder = "sip.example.org",
                    ),
                    OnboardingField(
                        key = "server",
                        label = "Outbound proxy / server (optional)",
                        required = false,
                    ),
                    OnboardingField(
                        key = "mediaEncryption",
                        label = "Media encryption (ZRTP or SRTP)",
                        required = true,
                        defaultValue = "ZRTP",
                    ),
                    OnboardingField(
                        key = "password",
                        label = "SIP password",
                        required = true,
                        isSecret = true,
                    ),
                ),
        )

    override fun extensions(): List<ProtocolExtensionDescriptor> =
        listOf(
            ProtocolExtensionDescriptor(
                id = "sip_zrtp",
                label = "ZRTP SAS Verification",
                description = "Peer-to-peer encrypted voice/video calls with mandatory encryption.",
            ),
        )
}
