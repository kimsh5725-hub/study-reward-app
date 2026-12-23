package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingCodeTest {

    @Test
    fun generatedCodesAreSixDigits() {
        repeat(200) {
            val code = PairingCode.generate()
            assertEquals(6, code.length)
            assertTrue(PairingCode.isValid(code))
        }
    }

    @Test
    fun rejectsMalformedCodes() {
        assertFalse(PairingCode.isValid(""))
        assertFalse(PairingCode.isValid("12345"))
        assertFalse(PairingCode.isValid("1234567"))
        assertFalse(PairingCode.isValid("12345a"))
        assertFalse(PairingCode.isValid(" 123456"))
        assertTrue(PairingCode.isValid("000000"))
    }
}
