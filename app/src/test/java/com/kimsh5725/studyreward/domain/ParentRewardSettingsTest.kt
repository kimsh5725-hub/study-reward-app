package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ParentRewardSettingsTest {

    private val settings = ParentRewardSettings(
        mode = RewardCalculator.RewardMode.PER_POINT,
        minutesPerPoint = 0.5,
        thresholdScore = 70,
        thresholdMinutes = 60,
        scoreBands = listOf(
            RewardCalculator.ScoreBand(minScore = 70, minutes = 30),
            RewardCalculator.ScoreBand(minScore = 90, minutes = 90),
        ),
    )

    @Test
    fun parentCanSwitchModeAndValuesArePreserved() {
        // Per-point selected: 70 * 0.5 = 35 (threshold value ignored).
        assertEquals(35, settings.earnedMinutes(score = 70))

        // Parent switches to threshold: same values, now 60 fixed.
        val switched = settings.withMode(RewardCalculator.RewardMode.THRESHOLD)
        assertEquals(60, switched.earnedMinutes(score = 70))
        assertEquals(0, switched.earnedMinutes(score = 69))

        // Switching back needs no re-entry.
        val back = switched.withMode(RewardCalculator.RewardMode.PER_POINT)
        assertEquals(35, back.earnedMinutes(score = 70))
    }

    @Test
    fun parentCanSwitchAmongAllFourModes() {
        // Bands: 70 -> 30, 90 -> 90.
        val banded = settings.withMode(RewardCalculator.RewardMode.SCORE_BANDS)
        assertEquals(30, banded.earnedMinutes(score = 70))
        assertEquals(90, banded.earnedMinutes(score = 90))
        // Mixed-longest at 90: per-point 45, threshold 60, band 90 -> 90.
        val mixed = settings.withMode(RewardCalculator.RewardMode.MIXED_LONGEST)
        assertEquals(90, mixed.earnedMinutes(score = 90))
        assertEquals(60, mixed.earnedMinutes(score = 70))
    }

    @Test
    fun repeatedAttemptsEarnUntilDailyCap() {
        // Solving is not once-a-day: each lock can be challenged again,
        // but the parent-set daily cap bounds total earnings.
        val capped = settings.copy(capMinutesPerDay = 100)
        var earnedToday = 0
        repeat(5) {
            earnedToday += capped.earnedMinutes(
                score = 80,
                alreadyEarnedTodayMinutes = earnedToday,
            )
        }
        // 80 * 0.5 = 40 per attempt: 40 + 40 + 20 (capped) + 0 + 0.
        assertEquals(100, earnedToday)
    }

    @Test
    fun dailyCapLimitsEarning() {
        val capped = settings.copy(capMinutesPerDay = 40)
        assertEquals(35, capped.earnedMinutes(score = 70, alreadyEarnedTodayMinutes = 0))
        assertEquals(5, capped.earnedMinutes(score = 70, alreadyEarnedTodayMinutes = 35))
        assertEquals(0, capped.earnedMinutes(score = 70, alreadyEarnedTodayMinutes = 50))
    }
}
