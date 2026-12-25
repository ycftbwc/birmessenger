package com.birmessenger.protocol.email

import org.pgpainless.PGPainless
import org.pgpainless.decryption_verification.ConsumerOptions
import org.pgpainless.encryption_signing.EncryptionOptions
import org.pgpainless.encryption_signing.ProducerOptions
import org.pgpainless.encryption_signing.SigningOptions
import org.pgpainless.key.protection.SecretKeyRingProtector
import org.pgpainless.util.Passphrase
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64

data class GeneratedPgpKey(
    val armoredSecretKey: String,
    val armoredPublicKey: String,
    val fingerprint: String,
    val autocryptHeader: String,
)

data class DecryptedPgpMessage(
    val plaintext: String,
    val isEncrypted: Boolean,
    val isSignatureVerified: Boolean,
)

data class AutocryptHeader(
    val addr: String,
    val preferEncryptMutual: Boolean,
    val keyDataBase64: String,
) {
    fun toArmoredKeyBlock(): String {
        val wrapped = keyDataBase64.chunked(ARMOR_LINE_LEN).joinToString("\n")
        return "-----BEGIN PGP PUBLIC KEY BLOCK-----\n\n$wrapped\n-----END PGP PUBLIC KEY BLOCK-----"
    }

    companion object {
        private const val ARMOR_LINE_LEN = 64
    }
}

/**
 * Self-contained OpenPGP and Autocrypt Level 1 engine backed by PGPainless 2.0.5.
 * Zero OpenKeychain or external crypto app required.
 */
object OpenPgpEngine {
    private val pgp: PGPainless
        get() = PGPainless.getInstance()

    fun generateKeyPair(email: String): GeneratedPgpKey {
        val secretKey = PGPainless.generateKeyRing().modernKeyRing(email, Passphrase.emptyPassphrase())
        val secretRing = secretKey.pgpSecretKeyRing
        val certRing = PGPainless.extractCertificate(secretRing)
        val armoredSecret = PGPainless.asciiArmor(secretRing)
        val armoredPublic = PGPainless.asciiArmor(certRing)
        val fpr = PGPainless.inspectKeyRing(certRing).fingerprint.toString()
        val autocrypt = buildAutocryptHeader(email, armoredPublic, preferMutual = true)
        return GeneratedPgpKey(
            armoredSecretKey = armoredSecret,
            armoredPublicKey = armoredPublic,
            fingerprint = fpr,
            autocryptHeader = autocrypt,
        )
    }

    fun encryptAndSign(
        plaintext: String,
        recipientArmoredCert: String,
        senderArmoredSecretKey: String,
    ): String {
        val recipientCert =
            PGPainless.readKeyRing().publicKeyRing(recipientArmoredCert)
                ?: error("Invalid recipient OpenPGP public key")
        val senderSecret =
            PGPainless.readKeyRing().secretKeyRing(senderArmoredSecretKey)
                ?: error("Invalid sender OpenPGP secret key")
        val encOptions =
            EncryptionOptions
                .encryptCommunications()
                .addRecipient(recipientCert)
        val signOptions =
            SigningOptions
                .get()
                .addSignature(SecretKeyRingProtector.unprotectedKeys(), senderSecret)
        val producerOptions = ProducerOptions.signAndEncrypt(encOptions, signOptions).setAsciiArmor(true)
        val out = ByteArrayOutputStream()
        pgp
            .generateMessage()
            .onOutputStream(out)
            .withOptions(producerOptions)
            .use { stream ->
                stream.write(plaintext.toByteArray(Charsets.UTF_8))
            }
        return out.toString(Charsets.UTF_8.name())
    }

    fun decryptAndVerify(
        armoredCiphertext: String,
        recipientArmoredSecretKey: String,
        senderArmoredCert: String? = null,
    ): DecryptedPgpMessage {
        val secret =
            PGPainless.readKeyRing().secretKeyRing(recipientArmoredSecretKey)
                ?: error("Invalid recipient OpenPGP secret key")
        val consumerOptions =
            ConsumerOptions
                .get()
                .addDecryptionKey(secret, SecretKeyRingProtector.unprotectedKeys())
        if (!senderArmoredCert.isNullOrBlank()) {
            PGPainless.readKeyRing().publicKeyRing(senderArmoredCert)?.let { cert ->
                consumerOptions.addVerificationCert(cert)
            }
        }
        val input = ByteArrayInputStream(armoredCiphertext.toByteArray(Charsets.UTF_8))
        val out = ByteArrayOutputStream()
        val decryptionStream =
            pgp
                .processMessage()
                .onInputStream(input)
                .withOptions(consumerOptions)
        decryptionStream.use { stream ->
            stream.copyTo(out)
        }
        val meta = decryptionStream.metadata
        return DecryptedPgpMessage(
            plaintext = out.toString(Charsets.UTF_8.name()),
            isEncrypted = meta.isEncrypted,
            isSignatureVerified = meta.isVerifiedSigned(),
        )
    }

    fun buildAutocryptHeader(
        email: String,
        armoredPublicKey: String,
        preferMutual: Boolean,
    ): String {
        val b64 = extractBase64Body(armoredPublicKey)
        val pref = if (preferMutual) "mutual" else "nopreference"
        return "addr=${email.trim()}; prefer-encrypt=$pref; keydata=$b64"
    }

    fun parseAutocryptHeader(headerValue: String?): AutocryptHeader? {
        if (headerValue.isNullOrBlank()) return null
        val normalized = headerValue.replace(Regex("\\s+"), " ")
        val parts =
            normalized
                .split(';')
                .mapNotNull { entry ->
                    val eq = entry.indexOf('=')
                    if (eq <= 0) null else entry.substring(0, eq).trim().lowercase() to entry.substring(eq + 1).trim()
                }.toMap()
        val addr = parts["addr"] ?: return null
        val keyData = parts["keydata"]?.replace(" ", "") ?: return null
        val validB64 = runCatching { Base64.getDecoder().decode(keyData) }.isSuccess
        if (!validB64 || keyData.isEmpty()) return null
        return AutocryptHeader(
            addr = addr,
            preferEncryptMutual = parts["prefer-encrypt"]?.equals("mutual", ignoreCase = true) == true,
            keyDataBase64 = keyData,
        )
    }

    private fun extractBase64Body(armoredKey: String): String =
        armoredKey
            .lineSequence()
            .map { it.trim() }
            .filter {
                it.isNotEmpty() &&
                    !it.startsWith("-----") &&
                    !it.contains(':') &&
                    !it.startsWith("=")
            }.joinToString("")
}
