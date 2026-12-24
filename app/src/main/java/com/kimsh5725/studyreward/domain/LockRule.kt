package com.kimsh5725.studyreward.domain

/**
 * Pure lock-state rule (#1 P0-1, full review 2026-12-24).
 *
 * Before v0.10.35 the lock was a second boolean that drifted from the
 * remaining time: a bonus or problem reward could add an hour while the
 * flag stayed true, so leaving the lock screen re-locked immediately.
 * The lock is now a derived value of the usable remaining seconds:
 *
 *   locked = no active profile (fail-closed) OR usable <= 0
 *
 * with one explicit exception: while a parent has unlocked the lock
 * screen with the parent PIN, the lock stays off for
 * [PARENT_UNLOCK_GRACE_MS] so the parent can reach the settings screen
 * or grant time. When that window ends the next reconcile derives the
 * lock from the time again.
 */
object LockRule {
    /** Why the lock is up (displayed on the lock screen). */
    const val REASON_TIME = "time"
    const val REASON_NO_PROFILE = "no-profile"

    /** Parent PIN unlock on the lock screen lasts this long. */
    const val PARENT_UNLOCK_GRACE_MS = 5 * 60_000L

    data class Decision(
        val locked: Boolean,
        val usableRemainingSec: Int,
        val hasProfile: Boolean,
        val reason: String,
        val parentUnlock: Boolean = false,
    )

    fun decide(
        usableRemainingSec: Int,
        hasProfile: Boolean,
        parentUnlockActive: Boolean = false,
    ): Decision {
        val safeSec = usableRemainingSec.coerceAtLeast(0)
        val locked = !hasProfile || (!parentUnlockActive && safeSec <= 0)
        return Decision(
            locked = locked,
            usableRemainingSec = safeSec,
            hasProfile = hasProfile,
            reason = if (!hasProfile) REASON_NO_PROFILE else REASON_TIME,
            parentUnlock = parentUnlockActive,
        )
    }

    /** A time-gain path (bonus/reward/ledger merge/06:00) must release a stale lock. */
    fun releasesOnTimeGain(usableRemainingSec: Int): Boolean = usableRemainingSec > 0
}
