package com.birmessenger.protocol.email

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailTests {
    @Test
    fun roundTripsOpenPgpAndAutocryptHeaders() {
        val alice = OpenPgpEngine.generateKeyPair("alice@example.org")
        val bob = OpenPgpEngine.generateKeyPair("bob@example.org")
        assertTrue(alice.armoredSecretKey.contains("BEGIN PGP PRIVATE KEY BLOCK"))
        assertTrue(bob.armoredPublicKey.contains("BEGIN PGP PUBLIC KEY BLOCK"))

        val parsedHeader = OpenPgpEngine.parseAutocryptHeader(bob.autocryptHeader)
        assertNotNull(parsedHeader)
        assertEquals("bob@example.org", parsedHeader!!.addr)
        assertTrue(parsedHeader.preferEncryptMutual)

        val secretText = "Hello Bob via built-in PGPainless!"
        val armored = OpenPgpEngine.encryptAndSign(secretText, bob.armoredPublicKey, alice.armoredSecretKey)
        assertTrue(armored.contains("BEGIN PGP MESSAGE"))

        val decrypted = OpenPgpEngine.decryptAndVerify(armored, bob.armoredSecretKey, alice.armoredPublicKey)
        assertTrue(decrypted.isEncrypted)
        assertTrue(decrypted.isSignatureVerified)
        assertEquals(secretText, decrypted.plaintext)
    }

    @Test
    fun resolvesJwzThreadsByReferencesAndSubject() {
        val nodes =
            listOf(
                EmailThreadNode("<m1@ex>", "Hello World"),
                EmailThreadNode("<m2@ex>", "Re: Hello World", inReplyTo = "<m1@ex>"),
                EmailThreadNode("<m3@ex>", "Fwd: Re: Hello World", references = listOf("<m1@ex>", "<m2@ex>")),
                EmailThreadNode("<m4@ex>", "Unrelated topic"),
            )
        val threads = EmailThreadResolver.assignThreads(nodes)
        assertEquals(threads["m1@ex"], threads["m2@ex"])
        assertEquals(threads["m1@ex"], threads["m3@ex"])
        assertTrue(threads["m1@ex"] != threads["m4@ex"])
    }

    @Test
    fun sanitizesHtmlAndBlocksRemoteImagesByDefault() {
        val raw =
            "<div><p>Hi</p><script>alert(1)</script>" +
                "<img src=\"https://track.example/pixel.gif\" /></div>"
        val blocked = EmailHtmlSanitizer.sanitize(raw, allowRemoteImages = false)
        assertFalse(blocked.html.contains("<script"))
        assertFalse(blocked.html.contains("track.example"))
        assertEquals(1, blocked.blockedRemoteImageCount)

        val allowed = EmailHtmlSanitizer.sanitize(raw, allowRemoteImages = true)
        assertEquals(0, allowed.blockedRemoteImageCount)
        assertTrue(allowed.html.contains("track.example"))
    }
}
