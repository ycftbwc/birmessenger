package com.birmessenger.core.security

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Keystore-encrypted file-backed secret store for account credentials, tokens, and keys.
 * Each secret key is hashed to a safe filename inside noBackupFilesDir/secrets/.
 */
class SecretVault(
    private val context: Context,
    private val keyWrapper: KeyWrapper,
) {
    private val secretsDir: File
        get() = File(context.noBackupFilesDir, "secrets").apply { if (!exists()) mkdirs() }

    @Synchronized
    fun put(
        ref: String,
        secret: String,
    ) {
        val file = fileFor(ref)
        val blob = keyWrapper.wrap(secret.toByteArray(StandardCharsets.UTF_8))
        val encoded =
            ByteBuffer
                .allocate(Int.SIZE_BYTES + blob.iv.size + blob.ciphertext.size)
                .putInt(blob.iv.size)
                .put(blob.iv)
                .put(blob.ciphertext)
                .array()
        file.writeBytes(encoded)
        file.setReadable(false, false)
        file.setReadable(true, true)
        file.setWritable(false, false)
        file.setWritable(true, true)
    }

    @Synchronized
    fun get(ref: String): String? {
        val file = fileFor(ref)
        if (!file.exists()) return null
        val bytes = file.readBytes()
        if (bytes.size <= Int.SIZE_BYTES) return null
        val buf = ByteBuffer.wrap(bytes)
        val ivLen = buf.int
        if (ivLen !in 1..MAX_IV_BYTES || buf.remaining() <= ivLen) return null
        val iv = ByteArray(ivLen)
        buf.get(iv)
        val ct = ByteArray(buf.remaining())
        buf.get(ct)
        return String(keyWrapper.unwrap(EncryptedBlob(iv, ct)), StandardCharsets.UTF_8)
    }

    @Synchronized
    fun delete(ref: String) {
        val file = fileFor(ref)
        if (file.exists()) {
            file.delete()
        }
    }

    private fun fileFor(ref: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(ref.toByteArray(StandardCharsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return File(secretsDir, "$hex.bin")
    }

    companion object {
        private const val MAX_IV_BYTES = 64
    }
}
