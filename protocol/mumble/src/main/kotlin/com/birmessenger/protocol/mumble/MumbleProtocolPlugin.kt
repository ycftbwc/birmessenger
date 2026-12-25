package com.birmessenger.protocol.mumble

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
import com.birmessenger.core.security.TlsPinStore

class MumbleProtocolPlugin(
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
    private val pinStore: TlsPinStore = TlsPinStore(),
) : ProtocolPlugin {
    override val type: ProtocolType = ProtocolType.MUMBLE
    override val displayName: String = "Mumble"
    override val capabilities: ProtocolCapabilities =
        ProtocolCapabilities(
            supportsE2ee = false,
            supportsGroups = true,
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
            supportsVideoCalls = false,
            supportsSearchRemote = false,
        )

    override fun createSession(
        account: Account,
        host: ProtocolHost,
    ): ProtocolSession = MumbleSession(account, host, clock, dispatchers, pinStore)

    override fun onboardingSchema(): OnboardingDescriptor =
        OnboardingDescriptor(
            protocol = ProtocolType.MUMBLE,
            title = "Mumble (1.4/1.5 Voice + Opus)",
            summary = "Pure Kotlin TLS + OCB2-AES128 UDP voice + Concentus Opus with PTT/VAD.",
            fields =
                listOf(
                    OnboardingField(
                        key = "server",
                        label = "Server host",
                        required = true,
                        placeholder = "mumble.example.org",
                    ),
                    OnboardingField(
                        key = "port",
                        label = "Port",
                        required = true,
                        defaultValue = "64738",
                    ),
                    OnboardingField(
                        key = "username",
                        label = "Username",
                        required = true,
                    ),
                    OnboardingField(
                        key = "password",
                        label = "Server password (optional)",
                        required = false,
                        isSecret = true,
                    ),
                ),
        )

    override fun extensions(): List<ProtocolExtensionDescriptor> =
        listOf(
            ProtocolExtensionDescriptor(
                id = "mumble_voice",
                label = "PTT / VAD Voice Channels",
                description = "OCB2-AES128 UDP voice with TCP tunnel fallback and Concentus Opus.",
            ),
        )
}
