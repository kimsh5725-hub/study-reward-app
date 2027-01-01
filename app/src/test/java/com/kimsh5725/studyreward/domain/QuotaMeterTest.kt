package com.kimsh5725.studyreward.domain

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class QuotaMeterTest {

    private val seoul: ZoneId = ZoneId.of("Asia/Seoul")

    private fun kstMs(text: String): Long =
        java.time.LocalDateTime.parse(text).atZone(seoul)
            .toInstant().toEpochMilli()

    @Test
    fun guardThresholdsTripAtCaps() {
        assertEquals(false, QuotaMeter.softTripped(3_999, 1_499))
        assertEquals(true, QuotaMeter.softTripped(4_000, 0))
        assertEquals(true, QuotaMeter.softTripped(0, 1_500))
        assertEquals(false, QuotaMeter.hardTripped(7_999, 2_999))
        assertEquals(true, QuotaMeter.hardTripped(8_000, 0))
        assertEquals(true, QuotaMeter.hardTripped(0, 3_000))
        // Four devices at the hard cap stay under the family quota.
        assertEquals(true, 4 * QuotaMeter.HARD_READS < 50_000)
        assertEquals(true, 4 * QuotaMeter.HARD_WRITES < 20_000)
    }

    @Test
    fun labelsArePrefsKeySafe() {
        assertEquals("ledger_sync", QuotaMeter.label("Ledger_Sync"))
        assertEquals("other", QuotaMeter.label("!!!"))
        assertEquals("other", QuotaMeter.label(""))
    }

    @Test
    fun quotaDayRollsOverAt1700KstInWinter() {
        // Pacific midnight = 17:00 KST in winter.
        assertEquals(
            "2026-12-31",
            QuotaMeter.dayKey(kstMs("2027-01-01T16:59")),
        )
        assertEquals(
            "2027-01-01",
            QuotaMeter.dayKey(kstMs("2027-01-01T17:01")),
        )
    }
}
