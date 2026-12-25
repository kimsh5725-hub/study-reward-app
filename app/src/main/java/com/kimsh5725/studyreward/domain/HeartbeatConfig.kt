package com.kimsh5725.studyreward.domain

/**
 * Variable heartbeat (SCREEN_PLAN §0.2-19): a battery-light liveness
 * ping from the child device whose interval the parent can change in
 * common settings (P08). Test presets are 5/15 minutes; the operating
 * defaults are 120/180 minutes.
 *
 * The child device reports the interval it actually applied
 * ([appliedIntervalMinutes]) and when ([appliedAtMs]) on its next
 * ping, so the parent home can tell "setting changed" apart from
 * "applied on the device". The unverifiable-gap threshold is derived,
 * never hand-set: interval * 2 + 15 minutes. A gap is shown with the
 * last heartbeat time and never triggers an automatic penalty.
 * Anomaly events (ADMIN_DISABLED, core permission revoked, service
 * restart) are logged immediately regardless of this interval.
 */
data class HeartbeatConfig(
    val intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
) {
    init {
        require(intervalMinutes in MIN_INTERVAL_MINUTES..MAX_INTERVAL_MINUTES) {
            "intervalMinutes must be $MIN_INTERVAL_MINUTES..$MAX_INTERVAL_MINUTES"
        }
    }

    /** Silence longer than this is "확인 불가" (unverifiable gap). */
    val unverifiableAfterMinutes: Int get() = intervalMinutes * 2 + 15

    companion object {
        const val DEFAULT_INTERVAL_MINUTES = 120
        const val MIN_INTERVAL_MINUTES = 5
        const val MAX_INTERVAL_MINUTES = 24 * 60

        /** Parent-facing presets: test 5/15, operating 120/180. */
        val PRESET_MINUTES = listOf(5, 15, 120, 180)
    }
}

enum class HeartbeatStatus { NORMAL, DELAYED, UNVERIFIABLE }

/** Grace past one interval before a ping counts as delayed (SCREEN_PLAN P02). */
const val HEARTBEAT_GRACE_MINUTES = 5

/**
 * Send throttle for the guard-service remote heartbeat (#207 follow-up,
 * Gemini review 2026-12-25): the 15-minute interval counts from the
 * last SUCCESS, never from the attempt. A failed send (offline, auth)
 * retries after [RETRY_MS] instead of being silenced for the whole
 * interval, and an in-flight send blocks duplicates. A forced send
 * (screen on, service connect) bypasses both waits but not in-flight.
 */
object RemoteHeartbeatThrottle {
    const val INTERVAL_MS = 15 * 60_000L
    const val RETRY_MS = 2 * 60_000L

    fun shouldSend(
        nowMs: Long,
        lastSuccessAtMs: Long,
        lastFailureAtMs: Long,
        inFlight: Boolean,
        force: Boolean = false,
    ): Boolean {
        if (inFlight) return false
        if (force) return true
        if (lastSuccessAtMs > 0 && nowMs - lastSuccessAtMs < INTERVAL_MS) {
            return false
        }
        if (lastFailureAtMs > 0 && nowMs - lastFailureAtMs < RETRY_MS) {
            return false
        }
        return true
    }
}

object Heartbeat {

    /**
     * Classify liveness from the last ping. [lastHeartbeatAtMs] null
     * (never heard from the device) is unverifiable, not normal.
     * Within one interval is normal; past one interval but within
     * [HeartbeatConfig.unverifiableAfterMinutes] is delayed (one interval
     * plus [HEARTBEAT_GRACE_MINUTES] of grace still counts as normal); beyond
     * that the parent home must show "확인 불가 · 마지막 확인 HH:MM"
     * instead of stale numbers.
     */
    fun status(
        config: HeartbeatConfig,
        lastHeartbeatAtMs: Long?,
        nowMs: Long,
    ): HeartbeatStatus {
        if (lastHeartbeatAtMs == null) return HeartbeatStatus.UNVERIFIABLE
        val silentMinutes = (nowMs - lastHeartbeatAtMs) / 60_000L
        return when {
            silentMinutes <= config.intervalMinutes + HEARTBEAT_GRACE_MINUTES -> HeartbeatStatus.NORMAL
            silentMinutes <= config.unverifiableAfterMinutes -> HeartbeatStatus.DELAYED
            else -> HeartbeatStatus.UNVERIFIABLE
        }
    }
}
