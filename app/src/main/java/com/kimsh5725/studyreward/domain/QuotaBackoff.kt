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

    /** Pause downloads until this epoch ms after a quota failure. */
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
