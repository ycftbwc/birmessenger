package com.birmessenger.core.security

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class Argon2Config(
    val memoryKiB: Int = DEFAULT_MEMORY_KIB,
    val iterations: Int = DEFAULT_ITERATIONS,
    val parallelism: Int = DEFAULT_PARALLELISM,
) {
    companion object {
        const val DEFAULT_MEMORY_KIB = 65_536
        const val DEFAULT_ITERATIONS = 3
        const val DEFAULT_PARALLELISM = 1
    }
}

/**
 * Encrypts and decrypts `.birmbak` local backup archives using Argon2id + AES-256-GCM.
 * Wire header: MAGIC("BRMB", 4B) | VERSION(u16 BE) | memKiB(i32) | iter(i32) | par(i32) |
 * saltLen(u8) | salt | ivLen(u8) | iv | ciphertext+tag.
 */
object BackupCrypto {
    private val MAGIC = byteArrayOf('B'.code.toByte(), 'R'.code.toByte(), 'M'.code.toByte(), 'B'.code.toByte())
    private const val VERSION: Short = 1
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BYTES = 32
    private const val GCM_TAG_BITS = 128

    fun encrypt(
        plaintext: ByteArray,
        passphrase: CharArray,
        config: Argon2Config = Argon2Config(),
    ): ByteArray {
        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(rng::nextBytes)
        val iv = ByteArray(IV_BYTES).also(rng::nextBytes)
        val key = deriveKey(passphrase, salt, config)
        return try {
            val header = buildHeader(config, salt, iv)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(header)
            val ciphertext = cipher.doFinal(plaintext)
            ByteBuffer
                .allocate(header.size + ciphertext.size)
                .put(header)
                .put(ciphertext)
                .array()
        } finally {
            key.fill(0)
        }
    }

    fun decrypt(
        envelope: ByteArray,
        passphrase: CharArray,
    ): ByteArray {
        require(envelope.size > HEADER_FIXED_SIZE) { "Backup archive too short" }
        val buf = ByteBuffer.wrap(envelope)
        val magic = ByteArray(MAGIC.size)
        buf.get(magic)
        require(magic.contentEquals(MAGIC)) { "Invalid backup magic header" }
        val version = buf.short
        require(version == VERSION) { "Unsupported backup version: $version" }
        val memKiB = buf.int
        val iter = buf.int
        val par = buf.int
        val saltLen = buf.get().toInt() and BYTE_MASK
        require(saltLen in MIN_SALT_BYTES..MAX_SALT_BYTES && buf.remaining() > saltLen) { "Invalid salt length" }
        val salt = ByteArray(saltLen)
        buf.get(salt)
        val ivLen = buf.get().toInt() and BYTE_MASK
        require(ivLen in MIN_IV_BYTES..MAX_IV_BYTES && buf.remaining() > ivLen) { "Invalid IV length" }
        val iv = ByteArray(ivLen)
        buf.get(iv)
        val headerEnd = buf.position()
        val header = envelope.copyOfRange(0, headerEnd)
        val ciphertext = envelope.copyOfRange(headerEnd, envelope.size)
        val key = deriveKey(passphrase, salt, Argon2Config(memKiB, iter, par))
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(header)
            cipher.doFinal(ciphertext)
        } finally {
            key.fill(0)
        }
    }

    private fun buildHeader(
        config: Argon2Config,
        salt: ByteArray,
        iv: ByteArray,
    ): ByteArray =
        ByteBuffer
            .allocate(HEADER_FIXED_SIZE + salt.size + iv.size)
            .put(MAGIC)
            .putShort(VERSION)
            .putInt(config.memoryKiB)
            .putInt(config.iterations)
            .putInt(config.parallelism)
            .put(salt.size.toByte())
            .put(salt)
            .put(iv.size.toByte())
            .put(iv)
            .array()

    private fun deriveKey(
        passphrase: CharArray,
        salt: ByteArray,
        config: Argon2Config,
    ): ByteArray {
        val params =
            Argon2Parameters
                .Builder(Argon2Parameters.ARGON2_id)
                .withSalt(salt)
                .withMemoryAsKB(config.memoryKiB)
                .withIterations(config.iterations)
                .withParallelism(config.parallelism)
                .build()
        val generator = Argon2BytesGenerator()
        generator.init(params)
        val out = ByteArray(KEY_BYTES)
        generator.generateBytes(passphrase, out, 0, out.size)
        return out
    }

    private const val HEADER_FIXED_SIZE = 20
    private const val BYTE_MASK = 0xFF
    private const val MIN_SALT_BYTES = 8
    private const val MAX_SALT_BYTES = 64
    private const val MIN_IV_BYTES = 12
    private const val MAX_IV_BYTES = 32
}
