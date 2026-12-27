package com.kimsh5725.studyreward.domain

import kotlin.math.roundToInt

/**
 * Allowance (용돈) accrual settings owned by the parent (2026-12-23).
 *
 * Whether allowance accrual is on, which accrual mode applies, and every
 * amount are all parent-mode settings; the app hard-codes none of them
 * and the child cannot change them. The mode choice is independent of
 * the time-reward mode, so time can be per-point while allowance uses
 * score bands, for example.
 *
 * Modes mirror the time-reward modes:
 *  - [AllowanceMode.PER_POINT]: score * wonPerPoint
 *  - [AllowanceMode.THRESHOLD]: fixed won at/above a threshold score
 *  - [AllowanceMode.SCORE_BANDS]: won of the highest band reached
 *  - [AllowanceMode.MIXED_LARGEST]: largest of the three (never the sum)
 *
 * All modes' amounts are preserved when switching, changes apply from
 * the next scoring onward, and accrual is 0 while disabled or while the
 * selected mode's amount has not been entered. This only computes the
 * accrued amount; actual payout is a parent-approved ledger entry
 * outside this pure calculation.
 */
data class AllowanceSettings(
    val enabled: Boolean = false,
    val mode: AllowanceMode = AllowanceMode.PER_POINT,
    val wonPerPoint: Double? = null,
    val thresholdScore: Int? = null,
    val thresholdWon: Int? = null,
    val scoreBands: List<WonBand> = emptyList(),
    val capWonPerAttempt: Int? = null,
    val capWonPerDay: Int? = null,
) {
    enum class AllowanceMode { PER_POINT, THRESHOLD, SCORE_BANDS, MIXED_LARGEST }

    /** One score band: at/above [minScore], accrues [won]. */
    data class WonBand(val minScore: Int, val won: Int) {
        init {
            require(minScore >= 0) { "band minScore must be >= 0" }
            require(won >= 0) { "band won must be >= 0" }
        }
    }

    init {
        require(wonPerPoint == null || wonPerPoint >= 0.0) { "wonPerPoint must be >= 0" }
        require(thresholdScore == null || thresholdScore >= 0) {
            "thresholdScore must be >= 0"
        }
        require(thresholdWon == null || thresholdWon >= 0) { "thresholdWon must be >= 0" }
        require(capWonPerAttempt == null || capWonPerAttempt >= 0) {
            "capWonPerAttempt must be >= 0"
        }
        require(capWonPerDay == null || capWonPerDay >= 0) { "capWonPerDay must be >= 0" }
    }

    /** Parent switches the active mode; all modes' amounts are preserved. */
    fun withMode(newMode: AllowanceMode): AllowanceSettings = copy(mode = newMode)

    /**
     * Won accrued for one attempt. The retry 50% rule must already be
     * reflected in [score]; [alreadyAccruedTodayWon] counts against the
     * parent-set daily cap, so repeated challenges cannot exceed it.
     */
    fun accruedWon(
        score: Int,
        alreadyAccruedTodayWon: Int = 0,
        perfectBonusWon: Int = 0,
        perfectBonusCapExempt: Boolean = false,
        studyProblemWon: Int = 0,
    ): Int {
        require(score >= 0) { "score must be >= 0" }
        require(alreadyAccruedTodayWon >= 0) { "alreadyAccruedTodayWon must be >= 0" }
        if (!enabled) return 0

        val perPoint = wonPerPoint?.let { (score * it).roundToInt() } ?: 0
        val threshold = if (
            thresholdScore != null && thresholdWon != null && score >= thresholdScore
        ) {
            thresholdWon
        } else {
            0
        }
        val banded = scoreBands
            .filter { score >= it.minScore }
            .maxWithOrNull(compareBy({ it.minScore }, { it.won }))
            ?.won ?: 0

        var accrued = when (mode) {
            AllowanceMode.PER_POINT -> perPoint
            AllowanceMode.THRESHOLD -> threshold
            AllowanceMode.SCORE_BANDS -> banded
            AllowanceMode.MIXED_LARGEST -> maxOf(perPoint, threshold, banded)
        }
        // 공부 문제 보너스 용돈은 상한 안에서만 지급한다.
        accrued += studyProblemWon.coerceAtLeast(0)
        if (perfectBonusCapExempt) {
            capWonPerAttempt?.let { accrued = minOf(accrued, it) }
            capWonPerDay?.let {
                accrued = minOf(accrued, maxOf(0, it - alreadyAccruedTodayWon))
            }
            return accrued + perfectBonusWon.coerceAtLeast(0)
        }
        accrued += perfectBonusWon.coerceAtLeast(0)
        capWonPerAttempt?.let { accrued = minOf(accrued, it) }
        capWonPerDay?.let {
            accrued = minOf(accrued, maxOf(0, it - alreadyAccruedTodayWon))
        }
        return accrued
    }

    /** (0, largest) won one attempt can accrue today: 0점 is 0원 (user 2026-12-25). */
    fun expectedRangeWon(
        alreadyAccruedTodayWon: Int = 0,
        perfectBonusWon: Int = 0,
        perfectBonusCapExempt: Boolean = false,
        studyProblemWon: Int = 0,
    ): Pair<Int, Int> {
        if (!enabled) return 0 to 0
        val values = (0..100).map { accruedWon(it, alreadyAccruedTodayWon) }
        val perfect = accruedWon(
            100, alreadyAccruedTodayWon, perfectBonusWon,
            perfectBonusCapExempt, studyProblemWon,
        )
        val max = maxOf(values.maxOrNull() ?: 0, perfect)
        return 0 to max
    }
}