package com.birmessenger.core.security

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Generates self-signed RSA-2048 X.509 client certificates, imports/exports PKCS#12 bundles,
 * and builds mutual-TLS SSLContexts with TOFU server certificate pinning (Mumble & IRC EXTERNAL).
 */
object X509ClientCertManager {
    private const val RSA_KEY_BITS = 2048
    private const val VALIDITY_MS = 10L * 365L * 24L * 60L * 60L * 1000L
    private const val SERIAL_BYTES = 16
    private const val BYTE_MASK = 0xFF
    private const val DEFAULT_ALIAS = "birmessenger-client"

    fun generatePkcs12(
        commonName: String,
        password: CharArray,
    ): ByteArray {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(RSA_KEY_BITS, SecureRandom())
        val pair = kpg.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - DAY_MS)
        val notAfter = Date(now + VALIDITY_MS)
        val serial = BigInteger(SERIAL_BYTES * 8, SecureRandom()).abs().max(BigInteger.ONE)
        val subject = X500Name("CN=${commonName.ifBlank { "BirMessenger" }}")
        val builder =
            JcaX509v3CertificateBuilder(
                subject,
                serial,
                notBefore,
                notAfter,
                subject,
                pair.public,
            )
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(pair.private)
        val holder = builder.build(signer)
        val cert: X509Certificate = JcaX509CertificateConverter().getCertificate(holder)

        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, password)
        ks.setKeyEntry(DEFAULT_ALIAS, pair.private, password, arrayOf(cert))
        return ByteArrayOutputStream().use { out ->
            ks.store(out, password)
            out.toByteArray()
        }
    }

    fun sha256Fingerprint(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return digest.joinToString(":") { "%02X".format(it.toInt() and BYTE_MASK) }
    }

    fun extractCertFingerprint(
        pkcs12Bytes: ByteArray,
        password: CharArray,
    ): String {
        val ks = KeyStore.getInstance("PKCS12")
        ks.load(ByteArrayInputStream(pkcs12Bytes), password)
        val alias = ks.aliases().toList().firstOrNull() ?: error("PKCS#12 contains no entries")
        val cert = ks.getCertificate(alias) as? X509Certificate ?: error("Entry is not an X.509 certificate")
        return sha256Fingerprint(cert)
    }

    fun createMutualTlsContext(
        pkcs12Bytes: ByteArray?,
        password: CharArray,
        host: String? = null,
        port: Int = 0,
        pinStore: TlsPinStore? = null,
    ): SSLContext {
        val keyManagers =
            if (pkcs12Bytes != null && pkcs12Bytes.isNotEmpty()) {
                val ks = KeyStore.getInstance("PKCS12")
                ks.load(ByteArrayInputStream(pkcs12Bytes), password)
                val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
                kmf.init(ks, password)
                kmf.keyManagers
            } else {
                null
            }
        val trustManagers: Array<TrustManager> =
            if (host != null && port > 0 && pinStore != null) {
                arrayOf(TofuTrustManager(host, port, pinStore))
            } else {
                defaultTrustManagers()
            }
        return SSLContext.getInstance("TLS").apply {
            init(keyManagers, trustManagers, SecureRandom())
        }
    }

    private fun defaultTrustManagers(): Array<TrustManager> {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(null as KeyStore?)
        return tmf.trustManagers
    }

    private const val DAY_MS = 24L * 60L * 60L * 1000L
}

private class TofuTrustManager(
    private val host: String,
    private val port: Int,
    private val pinStore: TlsPinStore,
) : X509TrustManager {
    private val systemTm: X509TrustManager =
        TrustManagerFactory
            .getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as KeyStore?) }
            .trustManagers
            .filterIsInstance<X509TrustManager>()
            .first()

    override fun checkClientTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
    ) = systemTm.checkClientTrusted(chain, authType)

    override fun checkServerTrusted(
        chain: Array<out X509Certificate>?,
        authType: String?,
    ) {
        require(!chain.isNullOrEmpty()) { "Empty TLS certificate chain" }
        val leaf = chain[0]
        val systemOk = runCatching { systemTm.checkServerTrusted(chain, authType) }.isSuccess
        if (systemOk) return
        val fpr = X509ClientCertManager.sha256Fingerprint(leaf)
        when (pinStore.verify(host, port, fpr)) {
            PinVerificationResult.MATCHED -> Unit
            PinVerificationResult.UNPINNED -> pinStore.pin(host, port, fpr)
            PinVerificationResult.MISMATCH -> error("TLS certificate fingerprint mismatch for $host:$port")
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = systemTm.acceptedIssuers
}
