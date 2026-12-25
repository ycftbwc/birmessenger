package com.birmessenger.protocol.email

import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import okhttp3.OkHttpClient
import okhttp3.Request
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.CMSAlgorithm
import org.bouncycastle.cms.CMSEnvelopedData
import org.bouncycastle.cms.CMSEnvelopedDataGenerator
import org.bouncycastle.cms.KeyTransRecipientInformation
import org.bouncycastle.cms.jcajce.JceCMSContentEncryptorBuilder
import org.bouncycastle.cms.jcajce.JceKeyTransEnvelopedRecipient
import org.bouncycastle.cms.jcajce.JceKeyTransRecipientInfoGenerator
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date
import java.util.Properties

/**
 * Advanced email crypto extensions:
 * - PGP/MIME (`RFC 3156` multipart/encrypted)
 * - `Autocrypt-Gossip` multi-recipient header encode/parse
 * - S/MIME CMS (`CMSEnvelopedData`) via `bcpkix-jdk18on:1.87`
 * - Privacy-preserving opt-in OpenPGP WKD (Z-Base-32) & HKP key lookup
 */
object EmailCryptoExtensions {
    private const val ZBASE32_ALPHABET = "ybndrfg8ejkmcpqxot1uwisza345h769"
    private const val RSA_BITS = 2048
    private const val SERIAL_BITS = 64
    private const val ARMOR_LINE_LEN = 64
    private const val BYTE_MASK = 0xFF
    private const val Z32_BITS = 5
    private const val Z32_MASK = 0x1F
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val YEAR_MS = 365L * DAY_MS
    private val bcProvider = BouncyCastleProvider()

    fun buildPgpMimeEncryptedMessage(
        session: Session,
        from: String,
        to: String,
        subject: String,
        armoredCiphertext: String,
    ): MimeMessage {
        val versionPart =
            MimeBodyPart().apply {
                setContent("Version: 1\r\n", "application/pgp-encrypted")
                setHeader("Content-Description", "PGP/MIME version identification")
            }
        val payloadPart =
            MimeBodyPart().apply {
                setContent(armoredCiphertext, "application/octet-stream; name=\"encrypted.asc\"")
                setHeader("Content-Description", "OpenPGP encrypted message")
                setHeader("Content-Disposition", "inline; filename=\"encrypted.asc\"")
            }
        val multipart =
            MimeMultipart("encrypted; protocol=\"application/pgp-encrypted\"").apply {
                addBodyPart(versionPart)
                addBodyPart(payloadPart)
            }
        return MimeMessage(session).apply {
            setFrom(InternetAddress(from))
            setRecipients(jakarta.mail.Message.RecipientType.TO, InternetAddress.parse(to))
            this.subject = subject
            setContent(multipart)
            saveChanges()
        }
    }

    fun extractPgpMimeArmoredPayload(message: MimeMessage): String? {
        val mp = message.content as? MimeMultipart ?: return null
        val isEncrypted =
            message.contentType
                .lowercase()
                .contains("application/pgp-encrypted") ||
                mp.contentType
                    .lowercase()
                    .contains("application/pgp-encrypted")
        if (!isEncrypted) return null
        for (i in 0 until mp.count) {
            val part = mp.getBodyPart(i)
            val txt =
                when (val content = runCatching { part.content }.getOrNull()) {
                    is String -> content
                    is InputStream ->
                        content
                            .bufferedReader(Charsets.UTF_8)
                            .use { it.readText() }
                    else ->
                        runCatching {
                            part.inputStream
                                .bufferedReader(Charsets.UTF_8)
                                .use { it.readText() }
                        }.getOrDefault("")
                }
            if (txt.contains("BEGIN PGP MESSAGE")) return txt
        }
        return null
    }

    fun buildAutocryptGossipHeaders(peers: Map<String, String>): List<String> =
        peers.map { (addr, armoredPub) -> OpenPgpEngine.buildAutocryptHeader(addr, armoredPub, preferMutual = true) }

    fun parseAutocryptGossipHeaders(headers: Array<String>?): List<AutocryptHeader> =
        headers?.mapNotNull { OpenPgpEngine.parseAutocryptHeader(it) }.orEmpty()

    fun generateSelfSignedSmimeIdentity(email: String): Pair<X509Certificate, PrivateKey> {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(RSA_BITS, SecureRandom()) }
        val pair = kpg.generateKeyPair()
        val now = System.currentTimeMillis()
        val subject = X500Name("CN=$email")
        val builder =
            JcaX509v3CertificateBuilder(
                subject,
                BigInteger(SERIAL_BITS, SecureRandom()).abs().max(BigInteger.ONE),
                Date(now - DAY_MS),
                Date(now + YEAR_MS),
                subject,
                pair.public,
            )
        val signer =
            JcaContentSignerBuilder("SHA256withRSA")
                .setProvider(bcProvider)
                .build(pair.private)
        val cert =
            JcaX509CertificateConverter()
                .setProvider(bcProvider)
                .getCertificate(builder.build(signer))
        return cert to pair.private
    }

    fun encryptSmimeCms(
        plaintext: ByteArray,
        recipientCert: X509Certificate,
    ): ByteArray {
        val gen = CMSEnvelopedDataGenerator()
        gen.addRecipientInfoGenerator(
            JceKeyTransRecipientInfoGenerator(recipientCert)
                .setProvider(bcProvider),
        )
        val encryptor =
            JceCMSContentEncryptorBuilder(CMSAlgorithm.AES256_CBC)
                .setProvider(bcProvider)
                .build()
        val data = gen.generate(org.bouncycastle.cms.CMSProcessableByteArray(plaintext), encryptor)
        return data.encoded
    }

    fun decryptSmimeCms(
        cmsBytes: ByteArray,
        privateKey: PrivateKey,
    ): ByteArray {
        val enveloped = CMSEnvelopedData(cmsBytes)
        val recipient =
            enveloped.recipientInfos.recipients.firstOrNull() as? KeyTransRecipientInformation
                ?: error("No S/MIME recipient info")
        val decryptor =
            JceKeyTransEnvelopedRecipient(privateKey)
                .setProvider(bcProvider)
        return recipient.getContent(decryptor)
    }

    fun encodeWkdZBase32(bytes: ByteArray): String {
        val out = StringBuilder()
        var buffer = 0
        var bitsLeft = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and BYTE_MASK)
            bitsLeft += 8
            while (bitsLeft >= Z32_BITS) {
                bitsLeft -= Z32_BITS
                out.append(ZBASE32_ALPHABET[(buffer shr bitsLeft) and Z32_MASK])
            }
        }
        if (bitsLeft > 0) {
            out.append(ZBASE32_ALPHABET[(buffer shl (Z32_BITS - bitsLeft)) and Z32_MASK])
        }
        return out.toString()
    }

    fun buildWkdUrl(email: String): String? {
        val trimmed = email.trim()
        val at = trimmed.indexOf('@')
        if (at <= 0 || at == trimmed.lastIndex) return null
        val local = trimmed.substring(0, at)
        val domain = trimmed.substring(at + 1).lowercase()
        val sha1 = MessageDigest.getInstance("SHA-1").digest(local.lowercase().toByteArray(Charsets.UTF_8))
        val z32 = encodeWkdZBase32(sha1)
        return "https://$domain/.well-known/openpgpkey/hu/$z32?l=$local"
    }

    fun buildHkpUrl(
        email: String,
        serverHost: String = "keys.openpgp.org",
    ): String = "https://$serverHost/pks/lookup?op=get&options=mr&search=${email.trim()}"

    fun fetchKeyFromUrl(
        url: String,
        client: OkHttpClient = OkHttpClient(),
    ): Result<String> =
        runCatching {
            val req =
                Request
                    .Builder()
                    .url(url)
                    .get()
                    .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Keyserver HTTP ${resp.code}" }
                val bytes = resp.body.bytes()
                val text = String(bytes, Charsets.UTF_8)
                if (text.contains("BEGIN PGP PUBLIC KEY BLOCK")) {
                    text
                } else {
                    val b64 =
                        Base64
                            .getEncoder()
                            .encodeToString(bytes)
                            .chunked(ARMOR_LINE_LEN)
                            .joinToString("\n")
                    "-----BEGIN PGP PUBLIC KEY BLOCK-----\n\n$b64\n-----END PGP PUBLIC KEY BLOCK-----"
                }
            }
        }

    fun defaultEmptySession(): Session = Session.getInstance(Properties())

    fun serializeMime(message: MimeMessage): ByteArray =
        ByteArrayOutputStream().use { out ->
            message.writeTo(out)
            out.toByteArray()
        }
}
