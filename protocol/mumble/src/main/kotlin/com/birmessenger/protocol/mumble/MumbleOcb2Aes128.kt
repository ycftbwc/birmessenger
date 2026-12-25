package com.birmessenger.protocol.mumble

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Pure Kotlin OCB2-AES128 authenticated encryption for Mumble UDP voice packets (3-byte tag).
 * Uses AES/ECB/NoPadding via standard JCE so it works identically on Android 8+ and JVM tests.
 */
@Suppress("MagicNumber")
class MumbleOcb2Aes128(
    keyBytes: ByteArray,
) {
    private val keySpec = SecretKeySpec(keyBytes.copyOf(BLOCK_SIZE), "AES")
    private val encCipher = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, keySpec) }
    private val decCipher = Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.DECRYPT_MODE, keySpec) }

    @Synchronized
    fun encrypt(
        plaintext: ByteArray,
        nonce: ByteArray,
    ): ByteArray {
        val delta = encCipher.doFinal(nonce.copyOf(BLOCK_SIZE))
        val checksum = ByteArray(BLOCK_SIZE)
        val out = ByteArray(plaintext.size)
        var offset = 0
        var remaining = plaintext.size

        while (remaining > BLOCK_SIZE) {
            s2(delta)
            val block = plaintext.copyOfRange(offset, offset + BLOCK_SIZE)
            xorInto(checksum, block)
            val tmp = xorBytes(delta, block)
            val enc = encCipher.doFinal(tmp)
            val ctBlock = xorBytes(delta, enc)
            System.arraycopy(ctBlock, 0, out, offset, BLOCK_SIZE)
            offset += BLOCK_SIZE
            remaining -= BLOCK_SIZE
        }

        s2(delta)
        val lenBlock = ByteArray(BLOCK_SIZE)
        lenBlock[BLOCK_SIZE - 1] = ((remaining * BITS_PER_BYTE) and BYTE_MASK).toByte()
        lenBlock[BLOCK_SIZE - 2] = (((remaining * BITS_PER_BYTE) ushr 8) and BYTE_MASK).toByte()
        val pad = encCipher.doFinal(xorBytes(delta, lenBlock))
        for (i in 0 until remaining) {
            out[offset + i] = (plaintext[offset + i].toInt() xor pad[i].toInt()).toByte()
            checksum[i] = (checksum[i].toInt() xor plaintext[offset + i].toInt()).toByte()
        }
        for (i in remaining until BLOCK_SIZE) {
            checksum[i] = (checksum[i].toInt() xor pad[i].toInt()).toByte()
        }
        s3(delta)
        val tagFull = encCipher.doFinal(xorBytes(delta, checksum))
        return tagFull.copyOf(TAG_SIZE) + out
    }

    @Synchronized
    fun decrypt(
        tagAndCiphertext: ByteArray,
        nonce: ByteArray,
    ): ByteArray? {
        if (tagAndCiphertext.size < TAG_SIZE) return null
        val receivedTag = tagAndCiphertext.copyOfRange(0, TAG_SIZE)
        val ct = tagAndCiphertext.copyOfRange(TAG_SIZE, tagAndCiphertext.size)
        val delta = encCipher.doFinal(nonce.copyOf(BLOCK_SIZE))
        val checksum = ByteArray(BLOCK_SIZE)
        val out = ByteArray(ct.size)
        var offset = 0
        var remaining = ct.size

        while (remaining > BLOCK_SIZE) {
            s2(delta)
            val block = ct.copyOfRange(offset, offset + BLOCK_SIZE)
            val tmp = decCipher.doFinal(xorBytes(delta, block))
            val plainBlock = xorBytes(delta, tmp)
            xorInto(checksum, plainBlock)
            System.arraycopy(plainBlock, 0, out, offset, BLOCK_SIZE)
            offset += BLOCK_SIZE
            remaining -= BLOCK_SIZE
        }

        s2(delta)
        val lenBlock = ByteArray(BLOCK_SIZE)
        lenBlock[BLOCK_SIZE - 1] = ((remaining * BITS_PER_BYTE) and BYTE_MASK).toByte()
        lenBlock[BLOCK_SIZE - 2] = (((remaining * BITS_PER_BYTE) ushr 8) and BYTE_MASK).toByte()
        val pad = encCipher.doFinal(xorBytes(delta, lenBlock))
        for (i in 0 until remaining) {
            val pt = (ct[offset + i].toInt() xor pad[i].toInt()).toByte()
            out[offset + i] = pt
            checksum[i] = (checksum[i].toInt() xor pt.toInt()).toByte()
        }
        for (i in remaining until BLOCK_SIZE) {
            checksum[i] = (checksum[i].toInt() xor pad[i].toInt()).toByte()
        }
        s3(delta)
        val expectedTag = encCipher.doFinal(xorBytes(delta, checksum)).copyOf(TAG_SIZE)
        return if (MessageDigest.isEqual(receivedTag, expectedTag)) out else null
    }

    private fun s2(block: ByteArray) {
        val carry = (block[0].toInt() and BYTE_MASK) ushr 7
        for (i in 0 until BLOCK_SIZE - 1) {
            val cur = (block[i].toInt() and BYTE_MASK) shl 1
            val next = (block[i + 1].toInt() and BYTE_MASK) ushr 7
            block[i] = (cur or next).toByte()
        }
        val last = ((block[BLOCK_SIZE - 1].toInt() and BYTE_MASK) shl 1) xor (carry * GF128_POLY)
        block[BLOCK_SIZE - 1] = last.toByte()
    }

    private fun s3(block: ByteArray) {
        val orig = block.copyOf()
        s2(block)
        xorInto(block, orig)
    }

    private fun xorBytes(
        a: ByteArray,
        b: ByteArray,
    ): ByteArray = ByteArray(BLOCK_SIZE) { i -> (a[i].toInt() xor b[i].toInt()).toByte() }

    private fun xorInto(
        target: ByteArray,
        other: ByteArray,
    ) {
        for (i in 0 until BLOCK_SIZE) {
            target[i] = (target[i].toInt() xor other[i].toInt()).toByte()
        }
    }

    companion object {
        const val BLOCK_SIZE = 16
        const val TAG_SIZE = 3
        private const val BITS_PER_BYTE = 8
        private const val BYTE_MASK = 0xFF
        private const val GF128_POLY = 0x87
    }
}
