package com.kimsh5725.studyreward.domain

import kotlin.math.roundToInt

/**
 * Pure reward calculation. Keeping this free of Android/Firebase types
 * lets unit tests pin the rules before any backend wiring exists.
 *
 * Reward rules are parent-configured (2026-12-23). The parent selects
 * exactly ONE of four modes:
 *  - [RewardMode.PER_POINT]: score-proportional minutes
 *    (e.g. 1 point = 2 min)
 *  - [RewardMode.THRESHOLD]: a fixed reward once the score reaches a
 *    threshold (e.g. 70+ points earns 60 min, below earns nothing)
 *  - [RewardMode.SCORE_BANDS]: minutes by score band
 *    (e.g. 90+ earns 60 min, 70+ earns 30 min)
 *  - [RewardMode.MIXED_LONGEST]: the longest of the three rules above
 *    (never their sum)
 */
object RewardCalculator {

    enum class RewardMode {
        /** Score-proportional: score * minutesPerPoint. */
        PER_POINT,

        /** Fixed minutes at/above the threshold score, otherwise 0. */
        THRESHOLD,

        /** Minutes of the highest score band reached, otherwise 0. */
        SCORE_BANDS,

        /** Longest of per-point / threshold / score-band results. */
        MIXED_LONGEST,
    }

    /** One score band: at/above [minScore], earns [minutes]. */
    data class ScoreBand(val minScore: Int, val minutes: Int) {
        init {
            require(minScore >= 0) { "band minScore must be >= 0" }
            require(minutes >= 0) { "band minutes must be >= 0" }
        }
    }

    /**
     * Minutes earned for one attempt from its final score.
     *
     * The retry 50% rule must already be reflected in [score] before calling.
     * Only the selected [mode]'s inputs are used; the other mode's values
     * are ignored even if present, so a stale setting cannot leak in when
     * the parent switches modes.
     *
     * @param score final score, must be >= 0
     * @param mode which single reward rule the parent selected
     * @param minutesPerPoint per-point reward (PER_POINT mode)
     * @param thresholdScore minimum score for the reward (THRESHOLD mode)
     * @param thresholdMinutes minutes earned at/above the threshold
     * @param scoreBands score bands (SCORE_BANDS / MIXED_LONGEST modes)
     * @param capMinutes per-attempt cap; null means no cap
     */
    fun earnedMinutesForScore(
        score: Int,
        mode: RewardMode = RewardMode.PER_POINT,
        minutesPerPoint: Double? = null,
        thresholdScore: Int? = null,
        thresholdMinutes: Int? = null,
        scoreBands: List<ScoreBand> = emptyList(),
        capMinutes: Int? = null,
    ): Int {
        require(score >= 0) { "score must be >= 0" }
        require(minutesPerPoint == null || minutesPerPoint >= 0.0) {
            "minutesPerPoint must be >= 0"
        }
        require(thresholdScore == null || thresholdScore >= 0) {
            "thresholdScore must be >= 0"
        }
        require(thresholdMinutes == null || thresholdMinutes >= 0) {
            "thresholdMinutes must be >= 0"
        }
        require(capMinutes == null || capMinutes >= 0) { "capMinutes must be >= 0" }

        val perPoint =
            minutesPerPoint?.let { (score * it).roundToInt() } ?: 0
        val threshold =
            if (
                thresholdScore != null &&
                thresholdMinutes != null &&
                score >= thresholdScore
            ) {
                thresholdMinutes
            } else {
                0
            }
        // Highest band reached wins; on a tied minScore the larger
        // minutes value wins so duplicate rows cannot shrink a reward.
        val banded = scoreBands
            .filter { score >= it.minScore }
            .maxWithOrNull(compareBy({ it.minScore }, { it.minutes }))
            ?.minutes ?: 0

        val raw = when (mode) {
            RewardMode.PER_POINT -> perPoint
            RewardMode.THRESHOLD -> threshold
            RewardMode.SCORE_BANDS -> banded
            RewardMode.MIXED_LONGEST -> maxOf(perPoint, threshold, banded)
        }
        return if (capMinutes == null) raw else minOf(raw, capMinutes)
    }
}
