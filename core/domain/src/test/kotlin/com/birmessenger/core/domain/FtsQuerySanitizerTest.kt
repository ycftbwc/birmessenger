package com.birmessenger.core.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class FtsQuerySanitizerTest {
    @Test
    fun `strips dangerous FTS punctuation and appends prefix wildcards`() {
        assertEquals("hello* world*", FtsQuerySanitizer.sanitize("hello\" --- world!"))
        assertEquals("", FtsQuerySanitizer.sanitize("*** --- ()"))
    }
}
