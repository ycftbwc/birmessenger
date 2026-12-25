package com.birmessenger.protocol.email

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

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

        val mime =
            EmailCryptoExtensions.buildPgpMimeEncryptedMessage(
                EmailCryptoExtensions.defaultEmptySession(),
                "alice@example.org",
                "bob@example.org",
                "PGP/MIME Test",
                armored,
            )
        val extracted = EmailCryptoExtensions.extractPgpMimeArmoredPayload(mime)
        assertNotNull(extracted)
        assertTrue(extracted!!.contains("BEGIN PGP MESSAGE"))

        val gossip = EmailCryptoExtensions.buildAutocryptGossipHeaders(mapOf("bob@example.org" to bob.armoredPublicKey))
        val parsedGossip = EmailCryptoExtensions.parseAutocryptGossipHeaders(gossip.toTypedArray())
        assertEquals(1, parsedGossip.size)
        assertEquals("bob@example.org", parsedGossip.first().addr)
    }

    @Test
    fun encodesWkdZBase32AndRoundTripsSmimeCms() {
        val sha1 = MessageDigest.getInstance("SHA-1").digest("joe.doe".toByteArray(Charsets.UTF_8))
        assertEquals("iy9q119eutrkn8s1mk4r39qejnbu3n5q", EmailCryptoExtensions.encodeWkdZBase32(sha1))
        val wkdUrl = EmailCryptoExtensions.buildWkdUrl("Joe.Doe@Example.ORG")
        assertTrue(wkdUrl!!.startsWith("https://example.org/.well-known/openpgpkey/hu/"))
        assertTrue(EmailCryptoExtensions.buildHkpUrl("joe@example.org").contains("keys.openpgp.org"))

        val (cert, key) = EmailCryptoExtensions.generateSelfSignedSmimeIdentity("alice@example.org")
        val plain = "Confidential S/MIME payload".toByteArray(Charsets.UTF_8)
        val cms = EmailCryptoExtensions.encryptSmimeCms(plain, cert)
        assertArrayEquals(plain, EmailCryptoExtensions.decryptSmimeCms(cms, key))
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
