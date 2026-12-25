package com.birmessenger.app

import com.birmessenger.core.model.ProtocolType
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMetadataTest {
    @Test
    fun `application includes core messaging protocols`() {
        val entries = ProtocolType.entries.toSet()
        assertTrue(ProtocolType.MATRIX in entries)
        assertTrue(ProtocolType.XMPP in entries)
        assertTrue(ProtocolType.SMS in entries)
    }
}
