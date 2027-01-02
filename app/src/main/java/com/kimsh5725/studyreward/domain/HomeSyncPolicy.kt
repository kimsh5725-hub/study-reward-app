package com.kimsh5725.studyreward.domain

/**
 * Parent-home remaining-time sync display (v0.10.216).
 *
 * Plain time spend is not pushed in the background: the parent
 * only reads the remaining time on the home screen, so entering
 * the home (app start, foreground return, or coming back from
 * another in-app screen) shows "싱크 중…" instead of the previous
 * figure and swaps in the fetched value once. Event data
 * (messages, bonus/penalty, study, lock, policy) stays realtime
 * through listeners/hints and is not gated by this.
 *
 * A return within [FRESH_WINDOW_MS] of the last completed sync
 * keeps the current figure (no flicker for a quick detour into a
 * detail screen); a sync that does not finish within
 * [TIMEOUT_MS] falls back to the previous figure labelled with
 * its basis time instead of spinning forever.
 */
object HomeSyncPolicy {

    const val FRESH_WINDOW_MS = 20_000L
    const val TIMEOUT_MS = 5_000L

    /**
     * Whether entering the parent home should start a sync (and
     * hide the previous remaining-time figure meanwhile).
     * [lastDoneMs] is the last completed home sync, 0 if none this
     * process. A clock rollback counts as stale.
     */
    fun shouldSyncOnEntry(
        nowMs: Long,
        lastDoneMs: Long,
        alreadySyncing: Boolean,
    ): Boolean {
        if (alreadySyncing) return false
        if (lastDoneMs <= 0L) return true
        if (lastDoneMs > nowMs) return true
        return nowMs - lastDoneMs >= FRESH_WINDOW_MS
    }

    /** Whether a foreground return was away long enough to sync. */
    fun shouldSyncOnResume(
        nowMs: Long,
        pausedAtMs: Long,
        lastDoneMs: Long,
        alreadySyncing: Boolean,
    ): Boolean {
        if (alreadySyncing) return false
        if (pausedAtMs > 0L && nowMs - pausedAtMs >= FRESH_WINDOW_MS) {
            return true
        }
        return shouldSyncOnEntry(nowMs, lastDoneMs, alreadySyncing)
    }
}
