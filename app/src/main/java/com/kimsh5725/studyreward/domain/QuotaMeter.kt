package com.kimsh5725.studyreward.domain

import java.time.Instant
import java.time.ZoneId

/**
 * Local Firestore read estimate (v0.10.201, 제미나이 제안).
 * Counts documents this device requested on the hot paths per
 * Pacific quota day (the Spark daily read quota resets at
 * Pacific midnight), so a quota incident can be attributed to
 * a device/path without waiting for the Firebase console.
 * It is an estimate: cache hits may not bill and some cold
 * paths are not counted yet.
 */
object QuotaMeter {

    private val PACIFIC: ZoneId = ZoneId.of("America/Los_Angeles")

    /** Quota-day key (Pacific date) for [nowMs]. */
    fun dayKey(nowMs: Long): String =
        Instant.ofEpochMilli(nowMs).atZone(PACIFIC)
            .toLocalDate().toString()
}
