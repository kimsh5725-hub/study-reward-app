package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RewardCalculatorTest {

    @Test
    fun perPointReward() {
        // 80 points at 2 minutes per point.
        assertEquals(
            160,
            RewardCalculator.earnedMinutesForScore(score = 80, minutesPerPoint = 2.0),
        )
    }

    @Test
    fun perPointModeIgnoresThresholdSettings() {
        // Parent selected per-point only: 70 * 0.5 = 35, the 60-minute
        // threshold setting must not act as a floor.
        assertEquals(
            35,
            RewardCalculator.earnedMinutesForScore(
                score = 70,
                mode = RewardCalculator.RewardMode.PER_POINT,
                minutesPerPoint = 0.5,
                thresholdScore = 70,
                thresholdMinutes = 60,
            ),
        )
    }

    @Test
    fun thresholdModeIgnoresPerPointSettings() {
        // Parent selected threshold only: 70+ earns exactly 60,
        // not 140 (per-point) and not 200 (sum).
        assertEquals(
            60,
            RewardCalculator.earnedMinutesForScore(
                score = 70,
                mode = RewardCalculator.RewardMode.THRESHOLD,
                minutesPerPoint = 2.0,
                thresholdScore = 70,
                thresholdMinutes = 60,
            ),
        )
    }

    @Test
    fun belowThresholdGetsNothing() {
        assertEquals(
            0,
            RewardCalculator.earnedMinutesForScore(
                score = 69,
                mode = RewardCalculator.RewardMode.THRESHOLD,
                minutesPerPoint = 2.0,
                thresholdScore = 70,
                thresholdMinutes = 60,
            ),
        )
    }

    private val bands = listOf(
        RewardCalculator.ScoreBand(minScore = 70, minutes = 30),
        RewardCalculator.ScoreBand(minScore = 90, minutes = 60),
    )

    @Test
    fun scoreBandReward() {
        fun earned(score: Int) = RewardCalculator.earnedMinutesForScore(
            score = score,
            mode = RewardCalculator.RewardMode.SCORE_BANDS,
            minutesPerPoint = 2.0,
            thresholdScore = 70,
            thresholdMinutes = 45,
            scoreBands = bands,
        )
        assertEquals(0, earned(69))
        assertEquals(30, earned(70))
        assertEquals(30, earned(89))
        assertEquals(60, earned(90))
    }

    @Test
    fun mixedLongestPicksLongestNotSum() {
        // 80 points: per-point 40, threshold 45, band 30 -> longest 45.
        assertEquals(
            45,
            RewardCalculator.earnedMinutesForScore(
                score = 80,
                mode = RewardCalculator.RewardMode.MIXED_LONGEST,
                minutesPerPoint = 0.5,
                thresholdScore = 70,
                thresholdMinutes = 45,
                scoreBands = bands,
            ),
        )
        // 95 points: per-point 47.5->48, threshold 45, band 60 -> 60.
        assertEquals(
            60,
            RewardCalculator.earnedMinutesForScore(
                score = 95,
                mode = RewardCalculator.RewardMode.MIXED_LONGEST,
                minutesPerPoint = 0.5,
                thresholdScore = 70,
                thresholdMinutes = 45,
                scoreBands = bands,
            ),
        )
        // Below every rule except per-point: only per-point counts.
        assertEquals(
            30,
            RewardCalculator.earnedMinutesForScore(
                score = 60,
                mode = RewardCalculator.RewardMode.MIXED_LONGEST,
                minutesPerPoint = 0.5,
                thresholdScore = 70,
                thresholdMinutes = 45,
                scoreBands = bands,
            ),
        )
    }

    @Test
    fun capLimitsEarning() {
        assertEquals(
            90,
            RewardCalculator.earnedMinutesForScore(
                score = 100,
                minutesPerPoint = 2.0,
                capMinutes = 90,
            ),
        )
    }

    @Test
    fun unconfiguredModeEarnsNothing() {
        assertEquals(0, RewardCalculator.earnedMinutesForScore(score = 100))
        assertEquals(
            0,
            RewardCalculator.earnedMinutesForScore(
                score = 100,
                mode = RewardCalculator.RewardMode.THRESHOLD,
            ),
        )
    }

    @Test
    fun negativeScoreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            RewardCalculator.earnedMinutesForScore(score = -1, minutesPerPoint = 2.0)
        }
    }
}
