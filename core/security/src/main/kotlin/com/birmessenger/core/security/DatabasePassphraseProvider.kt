package com.birmessenger.core.security

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.security.SecureRandom

/**
 * Generates and persists a 256-bit SQLCipher passphrase wrapped with Android Keystore AES-GCM.
 */
class DatabasePassphraseProvider(
    private val context: Context,
    private val keyWrapper: KeyWrapper,
) {
    private val keyFile: File
        get() = File(context.noBackupFilesDir, KEY_FILE_NAME)

    @Synchronized
    fun getOrCreatePassphrase(): ByteArray {
        val file = keyFile
        if (file.exists()) {
            val bytes = file.readBytes()
            val blob = decodeBlob(bytes)
            return keyWrapper.unwrap(blob)
        }
        val passphrase = ByteArray(PASSPHRASE_BYTES)
        SecureRandom().nextBytes(passphrase)
        val wrapped = keyWrapper.wrap(passphrase)
        val parent = file.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        file.writeBytes(encodeBlob(wrapped))
        file.setReadable(false, false)
        file.setReadable(true, true)
        file.setWritable(false, false)
        file.setWritable(true, true)
        return passphrase
    }

    internal fun encodeBlob(blob: EncryptedBlob): ByteArray =
        ByteBuffer
            .allocate(Int.SIZE_BYTES + blob.iv.size + blob.ciphertext.size)
            .putInt(blob.iv.size)
            .put(blob.iv)
            .put(blob.ciphertext)
            .array()

    internal fun decodeBlob(bytes: ByteArray): EncryptedBlob {
        require(bytes.size > Int.SIZE_BYTES) { "Corrupted wrapped key file" }
        val buf = ByteBuffer.wrap(bytes)
        val ivLen = buf.int
        require(ivLen in 1..MAX_IV_BYTES && buf.remaining() > ivLen) { "Invalid IV length: $ivLen" }
        val iv = ByteArray(ivLen)
        buf.get(iv)
        val ciphertext = ByteArray(buf.remaining())
        buf.get(ciphertext)
        return EncryptedBlob(iv = iv, ciphertext = ciphertext)
    }

    companion object {
        private const val KEY_FILE_NAME = "birmessenger_db_key.bin"
        private const val PASSPHRASE_BYTES = 32
        private const val MAX_IV_BYTES = 64
    }
}
