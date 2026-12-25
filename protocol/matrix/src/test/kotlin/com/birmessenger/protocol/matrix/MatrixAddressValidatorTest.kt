package com.birmessenger.protocol.matrix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatrixAddressValidatorTest {
    @Test
    fun validatesMxidsRoomIdsAndAliases() {
        assertTrue(MatrixAddressValidator.isValidUserId("@alice:matrix.org"))
        assertTrue(MatrixAddressValidator.isValidUserId("@bob_1:example.org:8448"))
        assertFalse(MatrixAddressValidator.isValidUserId("alice:matrix.org"))
        assertTrue(MatrixAddressValidator.isValidRoomId("!abcdef:matrix.org"))
        assertTrue(MatrixAddressValidator.isValidRoomAlias("#general:matrix.org"))
        assertTrue(MatrixAddressValidator.isValidTarget("@alice:matrix.org"))
        assertFalse(MatrixAddressValidator.isValidTarget("not-a-matrix-id"))
    }

    @Test
    fun extractsServerName() {
        assertEquals("matrix.org", MatrixAddressValidator.extractServerName("@alice:matrix.org"))
        assertEquals("example.org:8448", MatrixAddressValidator.extractServerName("#room:example.org:8448"))
        assertNull(MatrixAddressValidator.extractServerName("invalid"))
    }

    @Test
    fun normalizesHomeserverUrlsAndRejectsCleartextHttp() {
        assertEquals("https://matrix.org", MatrixAddressValidator.normalizeHomeserverUrl("matrix.org/"))
        assertEquals(
            "https://hs.example.org",
            MatrixAddressValidator.normalizeHomeserverUrl("https://hs.example.org///"),
        )
        assertNull(MatrixAddressValidator.normalizeHomeserverUrl("http://insecure.example.org"))
        assertNull(MatrixAddressValidator.normalizeHomeserverUrl("   "))
    }
}
