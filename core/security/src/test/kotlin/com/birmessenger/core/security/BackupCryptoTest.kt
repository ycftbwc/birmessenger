package com.birmessenger.core.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import javax.crypto.AEADBadTagException

class BackupCryptoTest {
    private val fastConfig = Argon2Config(memoryKiB = 1024, iterations = 1, parallelism = 1)

    @Test
    fun `encrypt and decrypt round trip succeeds`() {
        val payload = "BirMessenger encrypted backup payload".encodeToByteArray()
        val passphrase = "correct horse battery staple".toCharArray()
        val envelope = BackupCrypto.encrypt(payload, passphrase, fastConfig)
        val restored = BackupCrypto.decrypt(envelope, passphrase)
        assertArrayEquals(payload, restored)
    }

    @Test
    fun `wrong passphrase fails authentication`() {
        val payload = "sensitive identity data".encodeToByteArray()
        val envelope = BackupCrypto.encrypt(payload, "good-pass".toCharArray(), fastConfig)
        assertThrows(AEADBadTagException::class.java) {
            BackupCrypto.decrypt(envelope, "wrong-pass".toCharArray())
        }
    }

    @Test
    fun `tampered ciphertext or header fails authentication`() {
        val payload = "tamper check".encodeToByteArray()
        val passphrase = "pass".toCharArray()
        val envelope = BackupCrypto.encrypt(payload, passphrase, fastConfig)
        val flipped = envelope.copyOf()
        flipped[flipped.lastIndex] = (flipped[flipped.lastIndex].toInt() xor 0x01).toByte()
        assertThrows(AEADBadTagException::class.java) {
            BackupCrypto.decrypt(flipped, passphrase)
        }
    }
}
