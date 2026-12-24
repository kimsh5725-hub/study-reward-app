package com.kimsh5725.studyreward.domain

/**
 * Shared reward caps (#12 P1-8, full review 2026-12-24).
 *
 * firestore.rules rejects a child CREDIT entry whose deltaMinutes /
 * computedMinutes / creditedMinutes exceed its cap. The rule used to be
 * 240 minutes while the reward settings allowed larger values (perfect
 * 600, challenge 600, per-point unlimited), so such a reward stayed
 * pending forever (PERMISSION_DENIED). Both sides are aligned on one
 * full day: 1440 minutes.
 */
object RewardLimits {
    /** Mirrors the `<= 1440` caps in firestore.rules ledger credit. */
    const val MAX_CREDIT_MINUTES_PER_ENTRY = 1440
}
