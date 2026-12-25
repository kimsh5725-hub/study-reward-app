package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #184: option별 필수값 — missing required values block the save. */
class RewardSettingsValidationTest {

    private fun valid(
        mode: RewardCalculator.RewardMode =
            RewardCalculator.RewardMode.PER_POINT,
    ) = RewardSettingsInput(
        mode = mode,
        minutesPerPoint = "1",
        thresholdScore = "80",
        thresholdMinutes = "30",
        scoreBands = "90:60,70:30",
        questionsPerRun = "5",
        perfectBonusEnabled = true,
        perfectBonusMinutes = "10",
        perfectBonusWon = "0",
    )

    private fun fields(input: RewardSettingsInput): List<String> =
        RewardSettingsValidation.validate(input).map { it.field }

    @Test
    fun completeSettingsPassForEveryMode() {
        for (mode in RewardCalculator.RewardMode.entries) {
            assertTrue(
                "$mode: ${fields(valid(mode))}",
                fields(valid(mode)).isEmpty(),
            )
        }
    }

    @Test
    fun perPointRequiresPositiveMinutesPerPoint() {
        val mode = RewardCalculator.RewardMode.PER_POINT
        assertEquals(
            listOf(RewardSettingsValidation.Field.MINUTES_PER_POINT),
            fields(valid(mode).copy(minutesPerPoint = "")),
        )
        assertEquals(
            listOf(RewardSettingsValidation.Field.MINUTES_PER_POINT),
            fields(valid(mode).copy(minutesPerPoint = "0")),
        )
    }

    @Test
    fun thresholdRequiresScoreAndMinutes() {
        // The reported case: 기준 점수 80, 기준 도달 시 분 미설정.
        val mode = RewardCalculator.RewardMode.THRESHOLD
        assertEquals(
            listOf(RewardSettingsValidation.Field.THRESHOLD_MINUTES),
            fields(valid(mode).copy(thresholdMinutes = "")),
        )
        assertEquals(
            listOf(RewardSettingsValidation.Field.THRESHOLD_SCORE),
            fields(valid(mode).copy(thresholdScore = "")),
        )
        assertEquals(
            listOf(RewardSettingsValidation.Field.THRESHOLD_SCORE),
            fields(valid(mode).copy(thresholdScore = "101")),
        )
    }

    @Test
    fun bandsRequireValidUniqueTable() {
        val mode = RewardCalculator.RewardMode.SCORE_BANDS
        for (bad in listOf("", "90", "90:0", "101:30", "90:60,90:30", "x:y")) {
            assertEquals(
                bad,
                listOf(RewardSettingsValidation.Field.SCORE_BANDS),
                fields(valid(mode).copy(scoreBands = bad)),
            )
        }
        assertTrue(fields(valid(mode).copy(scoreBands = "0:5")).isEmpty())
    }

    @Test
    fun allowanceOnRequiresWonPerPoint() {
        assertEquals(
            listOf(RewardSettingsValidation.Field.ALLOWANCE_WON_PER_POINT),
            fields(valid().copy(allowanceEnabled = true)),
        )
        assertTrue(
            fields(
                valid().copy(
                    allowanceEnabled = true,
                    allowanceWonPerPoint = "10",
                ),
            ).isEmpty(),
        )
    }

    @Test
    fun optionalCapsMayStayBlankButNotZero() {
        assertTrue(fields(valid()).isEmpty())
        assertEquals(
            listOf(RewardSettingsValidation.Field.CAP_MINUTES),
            fields(valid().copy(capMinutesPerAttempt = "0")),
        )
        assertEquals(
            listOf(RewardSettingsValidation.Field.CAP_MINUTES_PER_DAY),
            fields(valid().copy(capMinutesPerDay = "0")),
        )
        assertTrue(fields(valid().copy(capMinutesPerDay = "120")).isEmpty())
        assertEquals(
            listOf(RewardSettingsValidation.Field.ALLOWANCE_CAP),
            fields(valid().copy(allowanceCapPerAttempt = "-5")),
        )
    }

    @Test
    fun challengeAndPerfectAndQuestionsRules() {
        assertEquals(
            listOf(RewardSettingsValidation.Field.CHALLENGE_BONUS),
            fields(
                valid().copy(
                    challengeEnabled = true,
                    challengeBonusMinutes = "0",
                ),
            ),
        )
        assertEquals(
            listOf(RewardSettingsValidation.Field.PERFECT_BONUS),
            fields(
                valid().copy(
                    perfectBonusMinutes = "0",
                    perfectBonusWon = "0",
                ),
            ),
        )
        // Won-only perfect bonus is meaningful on its own.
        assertTrue(
            fields(
                valid().copy(
                    perfectBonusMinutes = "0",
                    perfectBonusWon = "500",
                ),
            ).isEmpty(),
        )
        assertEquals(
            listOf(RewardSettingsValidation.Field.QUESTIONS_PER_RUN),
            fields(valid().copy(questionsPerRun = "31")),
        )
    }

    @Test
    fun carryoverRulesOnlyWhileOn() {
        assertTrue(
            RewardSettingsValidation.validateCarryover(false, "", "")
                .isEmpty(),
        )
        assertEquals(
            listOf(RewardSettingsValidation.Field.CARRY_RATIO),
            RewardSettingsValidation.validateCarryover(true, "", "")
                .map { it.field },
        )
        assertEquals(
            listOf(RewardSettingsValidation.Field.CARRY_MIN_SCORE),
            RewardSettingsValidation.validateCarryover(true, "50", "0")
                .map { it.field },
        )
        assertTrue(
            RewardSettingsValidation.validateCarryover(true, "100", "70")
                .isEmpty(),
        )
    }
}
