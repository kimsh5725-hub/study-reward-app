package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyBonusSettingsTest {

    @Test
    fun defaultsAreZeroSoExistingRewardsAreUnchanged() {
        val settings = StudyBonusSettings()
        assertFalse(settings.isConfigured)
        assertEquals(
            StudyBonusSettings.CompletionReward(0, 0),
            settings.completionReward(
                firstCompletion = true, allowanceEnabled = true,
            ),
        )
    }

    @Test
    fun completionRewardOnlyOnFirstCompletion() {
        val settings = StudyBonusSettings(
            completionMinutes = 10,
            problemMinutes = 5,
            completionWon = 500,
            problemWon = 100,
        )
        assertTrue(settings.isConfigured)
        assertEquals(
            StudyBonusSettings.CompletionReward(10, 500),
            settings.completionReward(
                firstCompletion = true, allowanceEnabled = true,
            ),
        )
        // 이미 완료한 레슨 재시청은 보상 없음.
        assertEquals(
            StudyBonusSettings.CompletionReward(0, 0),
            settings.completionReward(
                firstCompletion = false, allowanceEnabled = true,
            ),
        )
        // 용돈 적립이 꺼져 있으면 완료 용돈도 붙지 않는다.
        assertEquals(
            StudyBonusSettings.CompletionReward(10, 0),
            settings.completionReward(
                firstCompletion = true, allowanceEnabled = false,
            ),
        )
    }

    @Test
    fun problemBonusIsInsideTimeCaps() {
        val settings = ParentRewardSettings(
            mode = RewardCalculator.RewardMode.PER_POINT,
            minutesPerPoint = 0.5,
            capMinutesPerAttempt = 55,
            perfectBonusEnabled = false,
        )
        // 기본 50분 + 공부 문제 보너스 10분, 1회 상한 55분 안에서 지급.
        val capped = settings.breakdown(
            score = 100, studyProblemMinutes = 10,
        )
        assertEquals(50, capped.baseMinutes)
        assertEquals(5, capped.studyProblemMinutes)
        assertEquals(55, capped.totalMinutes)
        // 상한이 없으면 보너스가 그대로 더해진다.
        val uncapped = settings.copy(capMinutesPerAttempt = null)
            .breakdown(score = 100, studyProblemMinutes = 10)
        assertEquals(10, uncapped.studyProblemMinutes)
        assertEquals(60, uncapped.totalMinutes)
    }

    @Test
    fun problemBonusIsInsideAllowanceCapAndNeedsAllowanceOn() {
        val allowance = AllowanceSettings(
            enabled = true,
            mode = AllowanceSettings.AllowanceMode.PER_POINT,
            wonPerPoint = 10.0,
            capWonPerAttempt = 900,
        )
        // 기본 800원 + 공부 문제 보너스 300원, 1회 상한 900원 안.
        assertEquals(
            900,
            allowance.accruedWon(score = 80, studyProblemWon = 300),
        )
        assertEquals(
            0,
            allowance.copy(enabled = false)
                .accruedWon(score = 80, studyProblemWon = 300),
        )
    }
}
