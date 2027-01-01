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
