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
    fun issuedExpiryKeepsClockSkewMargin() {
        // Rules cap expiresAtMs at server-now + 15min; issuing at
        // 9min leaves room for a fast child clock (2026-12-25).
        assertEquals(9 * 60 * 1000L, PairingCode.ISSUE_TTL_MS)
        assertTrue(PairingCode.ISSUE_TTL_MS < PairingCode.TTL_MS)
        assertEquals(PairingCode.ISSUE_TTL_MS, ParentJoinCode.ISSUE_TTL_MS)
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
