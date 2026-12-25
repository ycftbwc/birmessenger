package com.birmessenger.core.protocol

import com.birmessenger.core.model.Account
import com.birmessenger.core.model.ProtocolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProtocolRegistryTest {
    private fun stubPlugin(type: ProtocolType): ProtocolPlugin =
        object : ProtocolPlugin {
            override val type: ProtocolType = type
            override val displayName: String = type.displayName
            override val capabilities: ProtocolCapabilities =
                ProtocolCapabilities(
                    supportsE2ee = true,
                    supportsGroups = true,
                    supportsThreads = false,
                    supportsReplies = true,
                    supportsReactions = true,
                    supportsEdits = false,
                    supportsRetractions = false,
                    supportsTyping = true,
                    supportsReadReceipts = true,
                    supportsMedia = true,
                    supportsVoiceNotes = false,
                    supportsAudioCalls = false,
                    supportsVideoCalls = false,
                    supportsSearchRemote = false,
                )

            override fun createSession(
                account: Account,
                host: ProtocolHost,
            ): ProtocolSession = error("Unused in registry test")

            override fun onboardingSchema(): OnboardingDescriptor =
                OnboardingDescriptor(
                    protocol = type,
                    title = type.displayName,
                    summary = "Test",
                    fields = emptyList(),
                )
        }

    @Test
    fun `registry indexes plugins deterministically by protocol type`() {
        val registry = ProtocolRegistry(listOf(stubPlugin(ProtocolType.IRC), stubPlugin(ProtocolType.MATRIX)))
        assertEquals(listOf(ProtocolType.MATRIX, ProtocolType.IRC), registry.all().map { it.type })
        assertEquals("Matrix", registry.get(ProtocolType.MATRIX)?.displayName)
        assertNull(registry.get(ProtocolType.MUMBLE))
    }
}
