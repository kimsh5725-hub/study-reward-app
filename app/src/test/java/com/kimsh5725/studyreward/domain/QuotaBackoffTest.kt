package com.kimsh5725.studyreward.domain

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaBackoffTest {

    private val seoul: ZoneId = ZoneId.of("Asia/Seoul")

    private fun kstMs(text: String): Long =
        java.time.LocalDateTime.parse(text).atZone(seoul)
            .toInstant().toEpochMilli()

    private fun kstText(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(seoul).toLocalDateTime().toString()

    @Test
    fun morningQuotaFailureWaitsForSameDay1700Reset() {
        // 2027-01-01 08:30 KST: quota gone, reset 17:00 KST.
        val until = QuotaBackoff.untilMs(kstMs("2027-01-01T08:30"))
        assertEquals("2027-01-01T17:02", kstText(until))
    }

    @Test
    fun afterResetWaitsForNextDay() {
        val until = QuotaBackoff.untilMs(kstMs("2027-01-01T17:30"))
        assertEquals("2027-01-02T17:02", kstText(until))
    }

    @Test
    fun neverResumesWithinTwoMinutes() {
        val now = kstMs("2027-01-01T16:59:30")
        assertTrue(QuotaBackoff.untilMs(now) >= now + 120_000L)
    }

    @Test
    fun firstFailuresPauseBrieflyNotUntilReset() {
        // 2027-01-02: one 429 froze downloads until 17:00 KST.
        val now = kstMs("2027-01-01T08:30")
        assertEquals(now + 10 * 60_000L, QuotaBackoff.untilMs(now, 1))
        assertEquals(now + 30 * 60_000L, QuotaBackoff.untilMs(now, 2))
        assertEquals(
            "2027-01-01T17:02",
            kstText(QuotaBackoff.untilMs(now, 3)),
        )
    }
}
