package com.kimsh5725.studyreward.domain

/**
 * Residual-time carryover (SCREEN_PLAN §0.2-21, §6.1): the two-bucket
 * model confirmed 2026-12-23.
 *
 * Two buckets per child:
 *  - [CarryoverBuckets.carriedMinutes]: past carryover balance. It is
 *    never re-halved and survives days where the condition is missed,
 *    so a week of saving is not wiped by one missed day.
 *  - [CarryoverBuckets.todayRemainingMinutes]: today's allowance
 *    (today's base + bonus - today's use).
 *
 * Spending drains today's bucket first; the carried bucket is touched
 * only after today's bucket reaches zero, which is what makes
 * "past balance is preserved" true in practice.
 *
 * At the 06:00 reset ([settle]):
 *  - condition met: carried += todayRemaining * ratio (no cap), e.g.
 *    carried 200 + today 30 at 50% -> 215. (The one-bucket formula
 *    (200+30)*50% = 115 would punish the day the child did study.)
 *  - condition missed: carried is unchanged, today resets to 0.
 *
 * Condition: at least one session submitted to the end that day
 * (question count is parent-configured per child; abandoning midway
 * does not count, and score is separate from completion). When the
 * optional score condition is on, the best session score of the day
 * must reach the parent-set threshold; a later low session never
 * revokes eligibility already earned.
 */
data class CarryoverConfig(
    val enabled: Boolean = true,
    /** Percent of today's remaining that is added to carried. */
    val ratioPercent: Int = 50,
    /** Optional score condition; null = off. */
    val minScorePercent: Int? = null,
) {
    init {
        require(ratioPercent in 0..100) { "ratioPercent must be 0..100" }
        require(minScorePercent == null || minScorePercent in 0..100) {
            "minScorePercent must be 0..100"
        }
    }
}

data class CarryoverBuckets(
    val carriedMinutes: Int = 0,
    val todayRemainingMinutes: Int = 0,
) {
    init {
        require(carriedMinutes >= 0) { "carriedMinutes must be >= 0" }
        require(todayRemainingMinutes >= 0) { "todayRemainingMinutes must be >= 0" }
    }

    val totalMinutes: Int get() = carriedMinutes + todayRemainingMinutes
}

/** One submitted-to-the-end session of the day (score 0..100). */
data class CompletedSession(val scorePercent: Int) {
    init {
        require(scorePercent in 0..100) { "scorePercent must be 0..100" }
    }
}

object Carryover {

    /** True when today's sessions satisfy the carryover condition. */
    fun conditionMet(
        config: CarryoverConfig,
        completedSessions: List<CompletedSession>,
    ): Boolean {
        if (!config.enabled) return false
        if (completedSessions.isEmpty()) return false
        val minScore = config.minScorePercent ?: return true
        return completedSessions.maxOf { it.scorePercent } >= minScore
    }

    /**
     * Minutes that would be added to the carried bucket at reset if
     * the condition is met (for the child-home "내일로 +N분 이월 예정"
     * notice). No cap.
     */
    fun plannedCarryMinutes(
        config: CarryoverConfig,
        buckets: CarryoverBuckets,
    ): Int =
        if (!config.enabled) 0
        else buckets.todayRemainingMinutes * config.ratioPercent / 100

    /**
     * Child-home notice for tomorrow's carryover. [plannedMinutes] is
     * only the amount added at reset; the existing carried balance is
     * preserved untouched, so the headline number must be the total
     * (existing + planned) or it reads as if the balance shrinks to
     * the added amount (2026-12-30 user report: existing 58 + added
     * 24 showed as "+24분" and looked wrong at an 80% ratio). The
     * breakdown is spelled out when there is an existing balance.
     */
    fun plannedCarryLabel(
        existingCarriedMinutes: Int,
        plannedMinutes: Int,
        forChild: Boolean = false,
    ): String {
        val existing = existingCarriedMinutes.coerceAtLeast(0)
        val planned = plannedMinutes.coerceAtLeast(0)
        val total = existing + planned
        // 2027-01-02 user wording: 어제 남은 시간 (incoming tile) /
        // 내일로 넘어가는 시간 (this outgoing notice), same for
        // child and parent preview.
        return when {
            forChild && existing > 0 ->
                "내일로 넘어가는 시간 총 ${total}분 " +
                    "(기존 ${existing} + 추가 ${planned})"
            forChild -> "내일로 넘어가는 시간 총 ${total}분"
            existing > 0 ->
                "내일로 넘어가는 시간 총 ${total}분 (기존 ${existing} + 추가 ${planned})"
            else -> "내일로 넘어가는 시간 총 ${total}분"
        }
    }

    /**
     * 06:00 settlement. Returns the buckets for the new day before
     * today's base grant is added to [CarryoverBuckets.todayRemainingMinutes]
     * by the caller: today's bucket always resets to 0 here, and the
     * carried bucket only ever grows by [plannedCarryMinutes] on a
     * condition-met day.
     */
    fun settle(
        config: CarryoverConfig,
        buckets: CarryoverBuckets,
        completedSessions: List<CompletedSession>,
    ): CarryoverBuckets {
        val added = if (conditionMet(config, completedSessions)) {
            plannedCarryMinutes(config, buckets)
        } else {
            0
        }
        return CarryoverBuckets(
            carriedMinutes = buckets.carriedMinutes + added,
            todayRemainingMinutes = 0,
        )
    }

    data class SpendResult(
        val buckets: CarryoverBuckets,
        val fromTodayMinutes: Int,
        val fromCarriedMinutes: Int,
        /** Requested minutes that no bucket could cover. */
        val shortfallMinutes: Int,
    )

    /** Spend [minutes]: today's bucket first, carried only after it empties. */
    fun spend(buckets: CarryoverBuckets, minutes: Int): SpendResult {
        require(minutes >= 0) { "minutes must be >= 0" }
        val fromToday = minOf(minutes, buckets.todayRemainingMinutes)
        val rest = minutes - fromToday
        val fromCarried = minOf(rest, buckets.carriedMinutes)
        return SpendResult(
            buckets = CarryoverBuckets(
                carriedMinutes = buckets.carriedMinutes - fromCarried,
                todayRemainingMinutes = buckets.todayRemainingMinutes - fromToday,
            ),
            fromTodayMinutes = fromToday,
            fromCarriedMinutes = fromCarried,
            shortfallMinutes = rest - fromCarried,
        )
    }
}