package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class AllowanceSettingsTest {

    private val settings = AllowanceSettings(
        enabled = true,
        mode = AllowanceSettings.AllowanceMode.PER_POINT,
        wonPerPoint = 10.0,
        thresholdScore = 70,
        thresholdWon = 500,
        scoreBands = listOf(
            AllowanceSettings.WonBand(minScore = 70, won = 300),
            AllowanceSettings.WonBand(minScore = 90, won = 1000),
        ),
    )

    @Test
    fun disabledAccruesNothing() {
        assertEquals(0, settings.copy(enabled = false).accruedWon(score = 100))
    }

    @Test
    fun parentSelectsModeAndAmountsArePreserved() {
        // Per-point: 80 * 10 = 800 (threshold/band amounts ignored).
        assertEquals(800, settings.accruedWon(score = 80))
        // Threshold: fixed 500 at/above 70, 0 below.
        val threshold = settings.withMode(AllowanceSettings.AllowanceMode.THRESHOLD)
        assertEquals(500, threshold.accruedWon(score = 80))
        assertEquals(0, threshold.accruedWon(score = 69))
        // Bands: highest band reached.
        val banded = settings.withMode(AllowanceSettings.AllowanceMode.SCORE_BANDS)
        assertEquals(300, banded.accruedWon(score = 80))
        assertEquals(1000, banded.accruedWon(score = 95))
        // Mixed: largest of the three, never the sum (800/500/300 -> 800).
        val mixed = settings.withMode(AllowanceSettings.AllowanceMode.MIXED_LARGEST)
        assertEquals(800, mixed.accruedWon(score = 80))
        // Switching back needs no re-entry.
        assertEquals(800, mixed.withMode(AllowanceSettings.AllowanceMode.PER_POINT).accruedWon(80))
    }

    @Test
    fun capsBoundRepeatedChallenges() {
        val capped = settings.copy(capWonPerAttempt = 600, capWonPerDay = 1000)
        assertEquals(600, capped.accruedWon(score = 80, alreadyAccruedTodayWon = 0))
        assertEquals(400, capped.accruedWon(score = 80, alreadyAccruedTodayWon = 600))
        assertEquals(0, capped.accruedWon(score = 80, alreadyAccruedTodayWon = 1000))
    }

    @Test
    fun perfectBonusWonRespectsCapsUnlessExempt() {
        val capped = settings.copy(capWonPerAttempt = 1200)
        // 100 * 10 = 1000 + 500 bonus bounded to 1200 inside the cap.
        assertEquals(1200, capped.accruedWon(100, perfectBonusWon = 500))
        assertEquals(
            1500,
            capped.accruedWon(100, perfectBonusWon = 500, perfectBonusCapExempt = true),
        )
        assertEquals(1500, capped.expectedRangeWon(perfectBonusWon = 500, perfectBonusCapExempt = true).second)
    }

    @Test
    fun unsetAmountAccruesNothing() {
        assertEquals(0, AllowanceSettings(enabled = true).accruedWon(score = 100))
    }
}
