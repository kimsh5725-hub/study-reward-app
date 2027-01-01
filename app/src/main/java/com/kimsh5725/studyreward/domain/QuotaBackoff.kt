package com.kimsh5725.studyreward.domain

import java.time.Instant
import java.time.ZoneId

/**
 * Firestore Spark daily quota reset (v0.10.200). The free daily
 * read quota resets at midnight Pacific Time (17:00 KST in
 * winter, 16:00 in US daylight time). Once a download gets
 * RESOURCE_EXHAUSTED, retrying before the reset cannot succeed,
 * so downloads pause until just after it. Uploads are not gated
 * by this: recording a parent bonus must not wait for the reset.
 */
object QuotaBackoff {

    private val PACIFIC: ZoneId = ZoneId.of("America/Los_Angeles")

    /**
     * Pause downloads until this epoch ms after a quota failure.
     * Staged by consecutive failures (2027-01-02 전수점검): one
     * RESOURCE_EXHAUSTED used to freeze every download until the
     * Pacific-midnight reset (up to ~24h), so a transient 429 --
     * or a write-quota 429 -- silently stalled 문항 기록/보너스
     * 동기화 all day. The first failures only pause briefly; if
     * the daily quota is really gone the retries 429 again and
     * the streak reaches the full freeze. Read and write streaks
     * are separate: a successful download clears only the read
     * streak, a successful write only the write streak.
     */
    fun untilMs(nowMs: Long, consecutiveFailures: Int): Long =
        when {
            consecutiveFailures <= 1 -> nowMs + 10 * 60_000L
            consecutiveFailures == 2 -> nowMs + 30 * 60_000L
            else -> untilMs(nowMs)
        }

    /** Full freeze until just after the daily reset. */
    fun untilMs(nowMs: Long): Long {
        val now = Instant.ofEpochMilli(nowMs).atZone(PACIFIC)
        val reset = now.toLocalDate().plusDays(1)
            .atStartOfDay(PACIFIC)
            .plusMinutes(2)
        // Never resume in under 2 minutes, even right at the reset
        // boundary, so a burst of devices does not stampede.
        return maxOf(reset.toInstant().toEpochMilli(), nowMs + 120_000L)
    }
}
