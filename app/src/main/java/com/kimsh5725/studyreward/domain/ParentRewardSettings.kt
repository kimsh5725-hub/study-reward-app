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
    }

    /** Parent switches the active mode; both modes' values are preserved. */
    fun withMode(newMode: RewardCalculator.RewardMode): ParentRewardSettings =
        copy(mode = newMode)

    /**
     * Minutes earned for one attempt under the currently selected mode.
     * The retry 50% rule must already be reflected in [score].
     * [alreadyEarnedTodayMinutes] is applied against the daily cap.
     */
    fun earnedMinutes(score: Int, alreadyEarnedTodayMinutes: Int = 0): Int {
        require(alreadyEarnedTodayMinutes >= 0) {
            "alreadyEarnedTodayMinutes must be >= 0"
        }
        val earned = RewardCalculator.earnedMinutesForScore(
            score = score,
            mode = mode,
            minutesPerPoint = minutesPerPoint,
            thresholdScore = thresholdScore,
            thresholdMinutes = thresholdMinutes,
            scoreBands = scoreBands,
            capMinutes = capMinutesPerAttempt,
        )
        val dailyRemaining = capMinutesPerDay?.let {
            maxOf(0, it - alreadyEarnedTodayMinutes)
        }
        return if (dailyRemaining == null) earned else minOf(earned, dailyRemaining)
    }
}
