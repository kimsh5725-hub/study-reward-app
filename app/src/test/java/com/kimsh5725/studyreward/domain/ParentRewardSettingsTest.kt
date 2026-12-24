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
    fun parentCanSwitchAmongAllThreeModes() {
        // Bands: 70 -> 30, 90 -> 90.
        val banded = settings.withMode(RewardCalculator.RewardMode.SCORE_BANDS)
        assertEquals(30, banded.earnedMinutes(score = 70))
        assertEquals(90, banded.earnedMinutes(score = 90))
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
    fun perfectBonusOnlyOnFirstPassAllCorrect() {
        // Default ON +10: 100 * 0.5 = 50 base + 10 bonus.
        val perfect = settings.breakdown(100, firstCorrect = 5, totalQuestions = 5)
        assertEquals(50, perfect.baseMinutes)
        assertEquals(10, perfect.perfectBonusMinutes)
        assertEquals(60, perfect.totalMinutes)
        // Retry-fixed to 100 earns no bonus.
        val retried = settings.breakdown(100, firstCorrect = 4, totalQuestions = 5)
        assertEquals(0, retried.perfectBonusMinutes)
        // Parent can turn it off.
        val off = settings.copy(perfectBonusEnabled = false)
            .breakdown(100, firstCorrect = 5, totalQuestions = 5)
        assertEquals(50, off.totalMinutes)
    }

    @Test
    fun perfectBonusCapHandling() {
        val capped = settings.copy(capMinutesPerAttempt = 55)
        // Inside cap by default: 50 + 10 bounded to 55.
        assertEquals(55, capped.breakdown(100, firstCorrect = 5, totalQuestions = 5).totalMinutes)
        // Cap-exempt pays the bonus on top.
        val exempt = capped.copy(perfectBonusCapExempt = true)
        assertEquals(60, exempt.breakdown(100, firstCorrect = 5, totalQuestions = 5).totalMinutes)
    }

    @Test
    fun expectedRangeIncludesPerfectBonus() {
        val (min, max) = settings.expectedRangeMinutes()
        assertEquals(60, max)
        assertEquals(true, min in 1..60)
    }

    @Test
    fun policyLinesUseLiveParentNumbers() {
        // PER_POINT 0.5분/점 + 스페셜 10분: 100점이면 50분.
        val perPoint = settings.policyLines(questionsPerRun = 10)
        assertEquals(true, perPoint.any { it.contains("문제 10개") })
        assertEquals(true, perPoint.any { it.contains("1점마다 약 0.5분") })
        assertEquals(true, perPoint.any { it.contains("100점이면 +50분") })
        assertEquals(true, perPoint.any { it.contains("스페셜 +10분") })

        val threshold = settings.copy(
            mode = RewardCalculator.RewardMode.THRESHOLD,
        ).policyLines(questionsPerRun = 5)
        assertEquals(true, threshold.any { it.contains("70점 이상이면 +60분") })

        val bands = settings.copy(
            mode = RewardCalculator.RewardMode.SCORE_BANDS,
        ).policyLines(questionsPerRun = 5)
        // 높은 구간부터 보여준다.
        val bandLines = bands.filter { it.contains("점 이상이면") }
        assertEquals(listOf(true, true), listOf(
            bandLines[0].contains("90점"), bandLines[1].contains("70점"),
        ))

        val capped = settings.copy(capMinutesPerAttempt = 30)
            .policyLines(questionsPerRun = 5)
        assertEquals(true, capped.any { it.contains("한 번에 최대 +30분") })
        assertEquals(true, capped.any { it.contains("100점이면 +30분") })
    }

    @Test
    fun policySummaryMatchesExpectedRange() {
        val (min, max) = settings.expectedRangeMinutes()
        assertEquals("다 풀면 +${min}~${max}분 받아요", settings.policySummary())
        val unset = ParentRewardSettings(minutesPerPoint = null)
        assertEquals("보상 규칙이 아직 설정되지 않았어요", unset.policySummary())
    }

    @Test
    fun dailyCapLimitsEarning() {
        val capped = settings.copy(capMinutesPerDay = 40)
        assertEquals(35, capped.earnedMinutes(score = 70, alreadyEarnedTodayMinutes = 0))
        assertEquals(5, capped.earnedMinutes(score = 70, alreadyEarnedTodayMinutes = 35))
        assertEquals(0, capped.earnedMinutes(score = 70, alreadyEarnedTodayMinutes = 50))
    }
}