package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class RewardLimitsTest {

    @Test
    fun oneCreditEntryClampsAtFullDay() {
        val result = RewardLedger().credit(
            sessionId = "s1", childId = "c1", computedMinutes = 5000,
            score = 100, totalQuestions = 10, firstCorrect = 10, retryCorrect = 0,
            practice = false, createdAtMs = 1L, dayKey = "2026-12-24",
        ) as RewardLedger.CreditResult.Credited
        assertEquals(1440, result.entry.creditedMinutes)
        assertEquals(1440, result.entry.computedMinutes)
        assertEquals(1440, RewardLimits.MAX_CREDIT_MINUTES_PER_ENTRY)
    }

    @Test
    fun normalRewardIsUnchanged() {
        val result = RewardLedger().credit(
            sessionId = "s2", childId = "c1", computedMinutes = 120,
            score = 90, totalQuestions = 10, firstCorrect = 9, retryCorrect = 0,
            practice = false, createdAtMs = 1L, dayKey = "2026-12-24",
        ) as RewardLedger.CreditResult.Credited
        assertEquals(120, result.entry.creditedMinutes)
    }
}
