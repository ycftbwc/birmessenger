package com.birmessenger.protocol.xmpp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XmppJidValidatorTest {
    @Test
    fun validatesBareAndFullJids() {
        assertTrue(XmppJidValidator.isValidBareJid("alice@example.org"))
        assertTrue(XmppJidValidator.isValidFullJid("alice@example.org/phone"))
        assertTrue(XmppJidValidator.isValidJid("alice@example.org/desk"))
        assertFalse(XmppJidValidator.isValidBareJid("alice@localhost"))
        assertEquals("alice@example.org", XmppJidValidator.toBareJid("alice@example.org/phone"))
        assertEquals("example.org", XmppJidValidator.extractDomain("alice@EXAMPLE.ORG/phone"))
    }
}

class XmppCustomXepsTest {
    @Test
    fun buildsEscapedXepPayloads() {
        val reactions = XmppCustomXeps.buildReactionsXml("m\"1", listOf("👍", "<3"))
        assertTrue(reactions.contains("urn:xmpp:reactions:0"))
        assertTrue(reactions.contains("id=\"m&quot;1\""))
        assertTrue(reactions.contains("&lt;3"))

        val reply = XmppCustomXeps.buildReplyXml("bob@example.org", "msg-42")
        assertTrue(reply.contains("urn:xmpp:message-reply:0"))
        assertTrue(reply.contains("id=\"msg-42\""))

        val retract = XmppCustomXeps.buildRetractXml("origin-9")
        assertTrue(retract.contains("urn:xmpp:message-retract:1"))

        val propose = XmppCustomXeps.buildJingleProposeXml("call-1", withVideo = true)
        assertTrue(propose.contains("media=\"video\""))
        val accept = XmppCustomXeps.buildJingleActionXml("proceed", "call-1")
        assertTrue(accept.contains("<proceed"))
    }
}

class OmemoAesGcmMediaTest {
    @Test
    fun roundTripsEncryptionAndAesGcmUrl() {
        val sample = "Secret OMEMO attachment payload".encodeToByteArray()
        val encrypted = XmppCustomXeps.encryptAesGcmMedia(sample)
        val url = encrypted.buildAesGcmUrl("https://upload.example.org/slot/file.bin")
        assertTrue(url.startsWith("aesgcm://upload.example.org/slot/file.bin#"))

        val parsed = XmppCustomXeps.parseAesGcmUrl(url)
        assertNotNull(parsed)
        assertEquals("https://upload.example.org/slot/file.bin", parsed!!.httpsUrl)
        val decrypted = XmppCustomXeps.decryptAesGcmMedia(encrypted.ciphertextAndTag, parsed.key, parsed.iv)
        assertArrayEquals(sample, decrypted)
        assertNull(XmppCustomXeps.parseAesGcmUrl("https://not-aesgcm.example.org/a"))
    }
}
