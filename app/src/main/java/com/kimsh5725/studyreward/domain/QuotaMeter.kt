package com.kimsh5725.studyreward.domain

import java.time.Instant
import java.time.ZoneId

/**
 * Local Firestore usage estimate + runaway guard thresholds
 * (v0.10.201 계측, v0.10.204 경로별 계측·차단기).
 *
 * The Spark free quota (50,000 reads / 20,000 writes a day) is
 * shared by every device in the family and resets at Pacific
 * midnight, so one looping device can starve the whole family
 * until 17:00 KST. Each device therefore meters its own reads /
 * writes per call path per quota day and trips a local guard
 * well before it alone could burn the family quota: at the soft
 * cap it reports its meter once (diagnostics), at the hard cap
 * non-essential downloads/listeners pause until the reset while
 * essential paths (lock/policy) keep working. Four devices at
 * the hard cap still leave headroom (4 x 8,000 reads < 50,000,
 * 4 x 3,000 writes < 20,000).
 *
 * It is an estimate: cache hits may not bill and cold paths may
 * be uncounted, so thresholds keep a wide margin.
 */
object QuotaMeter {

    private val PACIFIC: ZoneId = ZoneId.of("America/Los_Angeles")

    /** Per-device daily soft caps: report the meter once. */
    const val SOFT_READS: Long = 4_000L
    const val SOFT_WRITES: Long = 1_500L

    /** Per-device daily hard caps: pause non-essential sync. */
    const val HARD_READS: Long = 8_000L
    const val HARD_WRITES: Long = 3_000L

    /** Quota-day key (Pacific date) for [nowMs]. */
    fun dayKey(nowMs: Long): String =
        Instant.ofEpochMilli(nowMs).atZone(PACIFIC)
            .toLocalDate().toString()

    /** Keep meter labels short and prefs-key safe. */
    fun label(raw: String): String =
        raw.lowercase()
            .filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }
            .take(24)
            .ifBlank { "other" }

    fun softTripped(reads: Long, writes: Long): Boolean =
        reads >= SOFT_READS || writes >= SOFT_WRITES

    fun hardTripped(reads: Long, writes: Long): Boolean =
        reads >= HARD_READS || writes >= HARD_WRITES
}
