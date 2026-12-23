package com.kimsh5725.studyreward.domain

/**
 * Reward settings owned by the parent (2026-12-23).
 *
 * Which reward mode applies is itself a parent-mode setting: the parent
 * picks exactly one of the four modes (per-point, threshold, score
 * bands, mixed-longest) and can switch at any time.
 * The app never hard-codes the mode, and the child cannot change it
 * (enforced by only exposing this from parent mode).
 *
 * All modes' values are kept when switching, so going back does not
 * require re-entering them; only the selected mode's values are used.
 * A change applies from the next scoring onward — already-granted
 * rewards are never recalculated.
 */
data class ParentRewardSettings(
    val mode: RewardCalculator.RewardMode = RewardCalculator.RewardMode.PER_POINT,
    val minutesPerPoint: Double? = null,
    val thresholdScore: Int? = null,
    val thresholdMinutes: Int? = null,
    val scoreBands: List<RewardCalculator.ScoreBand> = emptyList(),
    val capMinutesPerAttempt: Int? = null,
    val capMinutesPerDay: Int? = null,
    /** 100점 스페셜 보너스 (v0.10.5): first-pass all-correct only. */
    val perfectBonusEnabled: Boolean = true,
    val perfectBonusMinutes: Int = 10,
    val perfectBonusWon: Int = 0,
    /** True: bonus is paid on top of the caps; false: inside them. */
    val perfectBonusCapExempt: Boolean = false,
) {
    init {
        require(minutesPerPoint == null || minutesPerPoint >= 0.0) {
            "minutesPerPoint must be >= 0"
        }
        require(thresholdScore == null || thresholdScore >= 0) {
            "thresholdScore must be >= 0"
        }
        require(thresholdMinutes == null || thresholdMinutes >= 0) {
            "thresholdMinutes must be >= 0"
        }
        require(capMinutesPerAttempt == null || capMinutesPerAttempt >= 0) {
            "capMinutesPerAttempt must be >= 0"
        }
        require(capMinutesPerDay == null || capMinutesPerDay >= 0) {
            "capMinutesPerDay must be >= 0"
        }
        require(perfectBonusMinutes >= 0) { "perfectBonusMinutes must be >= 0" }
        require(perfectBonusWon >= 0) { "perfectBonusWon must be >= 0" }
    }

    data class Breakdown(
        val baseMinutes: Int,
        val perfectBonusMinutes: Int,
        val perfectAchieved: Boolean,
    ) {
        val totalMinutes: Int get() = baseMinutes + perfectBonusMinutes
    }

    /** First attempt all correct; retry fixes never earn the bonus. */
    fun perfectAchieved(firstCorrect: Int, totalQuestions: Int): Boolean =
        perfectBonusEnabled && totalQuestions > 0 && firstCorrect == totalQuestions

    /**
     * Base reward plus the perfect bonus. Caps bound the base first;
     * the bonus is then added in full only when [perfectBonusCapExempt],
     * otherwise the caps bound base+bonus together.
     */
    fun breakdown(
        score: Int,
        alreadyEarnedTodayMinutes: Int = 0,
        firstCorrect: Int = 0,
        totalQuestions: Int = 0,
    ): Breakdown {
        val achieved = perfectAchieved(firstCorrect, totalQuestions)
        val bonus = if (achieved) perfectBonusMinutes else 0
        val base = earnedMinutes(score, alreadyEarnedTodayMinutes)
        if (bonus == 0 || perfectBonusCapExempt) {
            return Breakdown(base, bonus, achieved)
        }
        val cappedTotal = earnedMinutes(
            score, alreadyEarnedTodayMinutes, extraMinutes = bonus,
        )
        return Breakdown(
            baseMinutes = minOf(base, cappedTotal),
            perfectBonusMinutes = (cappedTotal - minOf(base, cappedTotal))
                .coerceAtLeast(0),
            perfectAchieved = achieved,
        )
    }

    /** (smallest positive, largest) minutes one attempt can earn today. */
    fun expectedRangeMinutes(alreadyEarnedTodayMinutes: Int = 0): Pair<Int, Int> {
        val values = (0..100).map { earnedMinutes(it, alreadyEarnedTodayMinutes) }
        val perfect = breakdown(
            score = 100,
            alreadyEarnedTodayMinutes = alreadyEarnedTodayMinutes,
            firstCorrect = 1, totalQuestions = 1,
        ).totalMinutes
        val max = maxOf(values.maxOrNull() ?: 0, perfect)
        val minPositive = values.filter { it > 0 }.minOrNull() ?: 0
        return minPositive to max
    }

    /** Parent switches the active mode; both modes' values are preserved. */
    fun withMode(newMode: RewardCalculator.RewardMode): ParentRewardSettings =
        copy(mode = newMode)

    /**
     * Minutes earned for one attempt under the currently selected mode.
     * The retry 50% rule must already be reflected in [score].
     * [alreadyEarnedTodayMinutes] is applied against the daily cap.
     */
    fun earnedMinutes(
        score: Int,
        alreadyEarnedTodayMinutes: Int = 0,
        extraMinutes: Int = 0,
    ): Int {
        require(alreadyEarnedTodayMinutes >= 0) {
            "alreadyEarnedTodayMinutes must be >= 0"
        }
        val earned = extraMinutes + RewardCalculator.earnedMinutesForScore(
            score = score,
            mode = mode,
            minutesPerPoint = minutesPerPoint,
            thresholdScore = thresholdScore,
            thresholdMinutes = thresholdMinutes,
            scoreBands = scoreBands,
            capMinutes = capMinutesPerAttempt?.let {
                (it - extraMinutes).coerceAtLeast(0)
            },
        )
        val dailyRemaining = capMinutesPerDay?.let {
            maxOf(0, it - alreadyEarnedTodayMinutes)
        }
        return if (dailyRemaining == null) earned else minOf(earned, dailyRemaining)
    }
}
