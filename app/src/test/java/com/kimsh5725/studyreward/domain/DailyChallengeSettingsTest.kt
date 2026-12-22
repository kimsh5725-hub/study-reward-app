package com.kimsh5725.studyreward.domain

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyChallengeSettingsTest {

    private val settings = DailyChallengeSettings(bonusMinutes = 60, bonusWon = 1000)
    private val today: LocalDate = LocalDate.of(2026, 12, 23)

    @Test
    fun difficultyIsTwoLevelsUpClampedToMax() {
        assertEquals(5, settings.challengeLevel(currentLevel = 3, maxLevel = 10))
        assertEquals(10, settings.challengeLevel(currentLevel = 9, maxLevel = 10))
    }

    @Test
    fun exactlyOneAttemptPerDay() {
        assertTrue(settings.canAttempt(today, lastAttempt = null))
        assertTrue(
            settings.canAttempt(
                today,
                DailyChallengeSettings.Attempt(today.minusDays(1), succeeded = true),
            ),
        )
        // Same day: consumed whether it succeeded or failed.
        assertFalse(
            settings.canAttempt(
                today,
                DailyChallengeSettings.Attempt(today, succeeded = true),
            ),
        )
        assertFalse(
            settings.canAttempt(
                today,
                DailyChallengeSettings.Attempt(today, succeeded = false),
            ),
        )
        assertFalse(settings.copy(enabled = false).canAttempt(today, lastAttempt = null))
    }

    @Test
    fun largeBonusOnlyOnSuccess() {
        assertEquals(
            DailyChallengeSettings.Reward(minutes = 60, won = 1000),
            settings.rewardFor(succeeded = true),
        )
        assertEquals(
            DailyChallengeSettings.Reward(minutes = 0, won = 0),
            settings.rewardFor(succeeded = false),
        )
        // Parent has not entered a bonus yet: success pays nothing.
        assertEquals(
            DailyChallengeSettings.Reward(minutes = 0, won = 0),
            DailyChallengeSettings().rewardFor(succeeded = true),
        )
    }

    @Test
    fun bonusCapModeIsParentChoice() {
        // Default: bonus is separate from the daily caps, paid in
        // full even when the caps are already reached.
        assertEquals(
            DailyChallengeSettings.CapMode.SEPARATE_FROM_DAILY_CAP,
            settings.capMode,
        )
        assertEquals(
            DailyChallengeSettings.Reward(minutes = 60, won = 1000),
            settings.payableReward(
                succeeded = true,
                grantedMinutesToday = 120,
                dailyCapMinutes = 120,
                grantedWonToday = 3000,
                dailyCapWon = 3000,
            ),
        )
        // Parent switched to within-cap: trimmed to whatever remains
        // on each axis.
        val within = settings.copy(
            capMode = DailyChallengeSettings.CapMode.WITHIN_DAILY_CAP,
        )
        assertEquals(
            DailyChallengeSettings.Reward(minutes = 20, won = 0),
            within.payableReward(
                succeeded = true,
                grantedMinutesToday = 100,
                dailyCapMinutes = 120,
                grantedWonToday = 3000,
                dailyCapWon = 3000,
            ),
        )
        // Uncapped axis (null cap) pays in full even in within-cap mode.
        assertEquals(
            DailyChallengeSettings.Reward(minutes = 60, won = 1000),
            within.payableReward(
                succeeded = true,
                grantedMinutesToday = 100,
                dailyCapMinutes = null,
                grantedWonToday = 3000,
                dailyCapWon = null,
            ),
        )
        // Parent switched to separate: full bonus on top of the caps.
        val separate = settings.copy(
            capMode = DailyChallengeSettings.CapMode.SEPARATE_FROM_DAILY_CAP,
        )
        assertEquals(
            DailyChallengeSettings.Reward(minutes = 60, won = 1000),
            separate.payableReward(
                succeeded = true,
                grantedMinutesToday = 120,
                dailyCapMinutes = 120,
                grantedWonToday = 3000,
                dailyCapWon = 3000,
            ),
        )
        // Failure pays nothing in either mode.
        assertEquals(
            DailyChallengeSettings.Reward(minutes = 0, won = 0),
            separate.payableReward(
                succeeded = false,
                grantedMinutesToday = 0,
                dailyCapMinutes = 120,
                grantedWonToday = 0,
                dailyCapWon = 3000,
            ),
        )
    }
}
