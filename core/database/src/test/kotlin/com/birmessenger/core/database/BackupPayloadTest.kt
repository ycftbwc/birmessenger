package com.birmessenger.core.database

import com.birmessenger.core.model.Identity
import com.birmessenger.core.model.IdentityId
import com.birmessenger.core.security.Argon2Config
import com.birmessenger.core.security.BackupCrypto
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupPayloadTest {
    @Test
    fun roundTripsBackupPayloadThroughArgon2AesGcm() {
        val payload =
            BackupPayload(
                exportedAtMs = 1_700_000_000_000L,
                identities =
                    listOf(
                        Identity(
                            id = IdentityId("id-1"),
                            displayName = "Personal",
                            colorSeed = 2,
                            isDefault = true,
                            createdAtMs = 1_700_000_000_000L,
                        ),
                    ),
            )
        val json = Json { ignoreUnknownKeys = true }
        val encoded = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val fastConfig = Argon2Config(memoryKiB = 8_192, iterations = 1, parallelism = 1)
        val archive = BackupCrypto.encrypt(encoded, "correct horse battery staple".toCharArray(), fastConfig)
        val decrypted = BackupCrypto.decrypt(archive, "correct horse battery staple".toCharArray())
        val restored = json.decodeFromString<BackupPayload>(String(decrypted, Charsets.UTF_8))
        assertEquals(1, restored.identities.size)
        assertEquals("Personal", restored.identities.first().displayName)

        val wrong = runCatching { BackupCrypto.decrypt(archive, "wrong-pass".toCharArray()) }
        assertTrue(wrong.isFailure)
    }
}
