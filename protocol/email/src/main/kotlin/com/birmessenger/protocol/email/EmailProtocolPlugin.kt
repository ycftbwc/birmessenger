package com.birmessenger.protocol.email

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

class EmailProtocolPlugin(
    @Suppress("unused") private val context: Context,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
) : ProtocolPlugin {
    override val type: ProtocolType = ProtocolType.EMAIL
    override val displayName: String = "Email"
    override val capabilities: ProtocolCapabilities =
        ProtocolCapabilities(
            supportsE2ee = true,
            supportsGroups = false,
            supportsThreads = true,
            supportsReplies = true,
            supportsReactions = false,
            supportsEdits = false,
            supportsRetractions = false,
            supportsTyping = false,
            supportsReadReceipts = false,
            supportsMedia = true,
            supportsVoiceNotes = false,
            supportsAudioCalls = false,
            supportsVideoCalls = false,
            supportsSearchRemote = true,
        )

    override fun createSession(
        account: Account,
        host: ProtocolHost,
    ): ProtocolSession = EmailSession(account, host, clock, dispatchers)

    override fun onboardingSchema(): OnboardingDescriptor =
        OnboardingDescriptor(
            protocol = ProtocolType.EMAIL,
            title = "Email (IMAP/SMTP/JMAP + OpenPGP)",
            summary = "Built-in OpenPGP & Autocrypt via PGPainless (no OpenKeychain), OAuth2 Custom Tabs.",
            fields =
                listOf(
                    OnboardingField(
                        key = "email",
                        label = "Email address",
                        required = true,
                        placeholder = "alice@example.org",
                    ),
                    OnboardingField(
                        key = "mode",
                        label = "Transport (imap or jmap)",
                        required = true,
                        defaultValue = "imap",
                    ),
                    OnboardingField(
                        key = "imapHost",
                        label = "IMAP host",
                        required = false,
                        placeholder = "imap.example.org",
                    ),
                    OnboardingField(
                        key = "smtpHost",
                        label = "SMTP host",
                        required = false,
                        placeholder = "smtp.example.org",
                    ),
                    OnboardingField(
                        key = "jmapUrl",
                        label = "JMAP URL (optional)",
                        required = false,
                        placeholder = "https://api.fastmail.com",
                    ),
                    OnboardingField(
                        key = "password",
                        label = "Password or app password",
                        required = false,
                        isSecret = true,
                    ),
                    OnboardingField(
                        key = "oauthToken",
                        label = "OAuth2 access token (optional)",
                        required = false,
                        isSecret = true,
                    ),
                ),
            supportsOAuthCustomTab = true,
        )

    override fun extensions(): List<ProtocolExtensionDescriptor> =
        listOf(
            ProtocolExtensionDescriptor(
                id = "email_openpgp",
                label = "Built-in OpenPGP & Autocrypt",
                description = "PGPainless 2.0.5 encryption/signing without OpenKeychain.",
            ),
            ProtocolExtensionDescriptor(
                id = "email_jmap",
                label = "JMAP (RFC 8620/8621)",
                description = "Fast stateless sync over HTTPS.",
            ),
        )
}
