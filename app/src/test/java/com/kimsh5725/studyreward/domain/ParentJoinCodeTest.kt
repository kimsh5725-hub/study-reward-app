package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParentJoinCodeTest {

    @Test
    fun generatedCodesArePrefixedEightDigits() {
        repeat(200) {
            val code = ParentJoinCode.generate()
            assertEquals(10, code.length)
            assertTrue(code.startsWith("P-"))
            assertTrue(ParentJoinCode.isValid(code))
        }
    }

    @Test
    fun rejectsChildPairingCodesAndMalformed() {
        // The 6-digit child-device code must never pass as a
        // co-parent code, and vice versa.
        assertFalse(ParentJoinCode.isValid("123456"))
        assertFalse(PairingCode.isValid("P-12345678"))
        assertFalse(ParentJoinCode.isValid("P-1234567"))
        assertFalse(ParentJoinCode.isValid("P-123456789"))
        assertFalse(ParentJoinCode.isValid("P-1234567a"))
        assertFalse(ParentJoinCode.isValid(""))
        assertTrue(ParentJoinCode.isValid("P-00000000"))
    }

    @Test
    fun normalizeAcceptsTypingVariants() {
        assertEquals("P-12345678", ParentJoinCode.normalize("P-12345678"))
        assertEquals("P-12345678", ParentJoinCode.normalize(" p12345678 "))
        assertEquals("P-12345678", ParentJoinCode.normalize("12345678"))
        assertNull(ParentJoinCode.normalize("123456"))
        assertNull(ParentJoinCode.normalize("P-123"))
    }
}
