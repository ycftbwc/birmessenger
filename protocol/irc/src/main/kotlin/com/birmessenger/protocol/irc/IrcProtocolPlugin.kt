package com.birmessenger.protocol.irc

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

class IrcProtocolPlugin(
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
) : ProtocolPlugin {
    override val type: ProtocolType = ProtocolType.IRC
    override val displayName: String = "IRC / IRCv3"
    override val capabilities: ProtocolCapabilities =
        ProtocolCapabilities(
            supportsE2ee = false,
            supportsGroups = true,
            supportsThreads = false,
            supportsReplies = true,
            supportsReactions = true,
            supportsEdits = false,
            supportsRetractions = false,
            supportsTyping = true,
            supportsReadReceipts = true,
            supportsMedia = false,
            supportsVoiceNotes = false,
            supportsAudioCalls = false,
            supportsVideoCalls = false,
            supportsSearchRemote = true,
        )

    override fun createSession(
        account: Account,
        host: ProtocolHost,
    ): ProtocolSession = IrcSession(account, host, clock, dispatchers)

    override fun onboardingSchema(): OnboardingDescriptor =
        OnboardingDescriptor(
            protocol = ProtocolType.IRC,
            title = "IRC / IRCv3 (soju & ZNC)",
            summary = "Pure Kotlin TLS IRCv3 engine with SASL SCRAM-SHA-256, chathistory, multiline, and bouncers.",
            fields =
                listOf(
                    OnboardingField(
                        key = "server",
                        label = "Server hostname",
                        required = true,
                        placeholder = "irc.libera.chat",
                    ),
                    OnboardingField(
                        key = "port",
                        label = "TLS port",
                        required = true,
                        defaultValue = "6697",
                    ),
                    OnboardingField(
                        key = "nick",
                        label = "Nickname",
                        required = true,
                    ),
                    OnboardingField(
                        key = "username",
                        label = "Username / bouncer login",
                        required = false,
                    ),
                    OnboardingField(
                        key = "saslPassword",
                        label = "SASL / bouncer password",
                        required = false,
                        isSecret = true,
                    ),
                    OnboardingField(
                        key = "autoJoinChannels",
                        label = "Auto-join channels (comma separated)",
                        required = false,
                        placeholder = "#birmessenger,#kotlin",
                    ),
                ),
        )

    override fun extensions(): List<ProtocolExtensionDescriptor> =
        listOf(
            ProtocolExtensionDescriptor(
                id = "irc_bouncer",
                label = "soju & ZNC Bouncers",
                description = "CHATHISTORY backfill, server-time, and batch playback over strict TLS.",
            ),
        )
}
