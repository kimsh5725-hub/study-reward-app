package com.kimsh5725.studyreward.domain

/**
 * Upload retry backoff (2026-12-30 safety patch): when an upload
 * round fails outright (e.g. Firestore quota 429), immediate
 * reruns only burn quota and main-thread time. Delay doubles
 * from [BASE_MS] up to [MAX_MS]; any success resets it.
 */
object UploadBackoff {
    const val BASE_MS = 30_000L
    const val MAX_MS = 15 * 60_000L

    /** Delay before the next attempt after [consecutiveFailures]. */
    fun delayMs(consecutiveFailures: Int): Long {
        if (consecutiveFailures <= 0) return 0L
        var delay = BASE_MS
        repeat(consecutiveFailures - 1) {
            delay = minOf(delay * 2, MAX_MS)
        }
        return delay
    }

    fun nextAllowedAtMs(nowMs: Long, consecutiveFailures: Int): Long =
        nowMs + delayMs(consecutiveFailures)
}
