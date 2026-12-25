package com.birmessenger.protocol.sms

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
import com.birmessenger.core.security.AppLockPreferences

class SmsProtocolPlugin(
    private val context: Context,
    private val clock: AppClock,
    private val dispatchers: AppDispatchers,
    private val appLockPreferences: AppLockPreferences? = null,
) : ProtocolPlugin {
    override val type: ProtocolType = ProtocolType.SMS
    override val displayName: String = "SMS / MMS"
    override val capabilities: ProtocolCapabilities =
        ProtocolCapabilities(
            supportsE2ee = true,
            supportsGroups = true,
            supportsThreads = false,
            supportsReplies = false,
            supportsReactions = false,
            supportsEdits = false,
            supportsRetractions = false,
            supportsTyping = false,
            supportsReadReceipts = false,
            supportsMedia = true,
            supportsVoiceNotes = false,
            supportsAudioCalls = false,
            supportsVideoCalls = false,
            supportsSearchRemote = false,
        )

    override fun createSession(
        account: Account,
        host: ProtocolHost,
    ): ProtocolSession =
        SmsSession(
            context = context.applicationContext,
            account = account,
            host = host,
            clock = clock,
            dispatchers = dispatchers,
            appLockPreferences = appLockPreferences,
        )

    override fun onboardingSchema(): OnboardingDescriptor =
        OnboardingDescriptor(
            protocol = ProtocolType.SMS,
            title = "SMS / MMS + Encrypted SMS",
            summary = "Supports ROLE_SMS plus BOTH SMSecure/Silence v3 (text) and DekuSMS (binary data SMS).",
            fields =
                listOf(
                    OnboardingField(
                        key = "phone",
                        label = "Phone number / SIM label",
                        required = true,
                        placeholder = "+15551234567",
                    ),
                    OnboardingField(
                        key = "defaultFormat",
                        label = "Encrypted format (SMSECURE_V3, DEKUSMS, or AUTO_DETECT)",
                        required = false,
                        defaultValue = "SMSECURE_V3",
                    ),
                ),
        )

    override fun extensions(): List<ProtocolExtensionDescriptor> =
        listOf(
            ProtocolExtensionDescriptor(
                id = "sms_smsecure_v3",
                label = "SMSecure / Silence v3",
                description = "GSM-7 Base64 + WirePrefix (?TSK/?TSM) + 153-char app-level multipart E2EE.",
            ),
            ProtocolExtensionDescriptor(
                id = "sms_dekusms",
                label = "DekuSMS Data-SMS",
                description = "Binary DATA_SMS_RECEIVED framing (carrier/iOS data-SMS drop caveats apply).",
            ),
        )
}
