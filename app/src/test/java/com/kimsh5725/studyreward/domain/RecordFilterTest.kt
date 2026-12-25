package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordFilterTest {

    private fun entry(
        sessionId: String,
        kind: RewardEntryKind = RewardEntryKind.CREDIT,
        credited: Int = 20,
        computed: Int = 20,
        questions: Int = 0,
    ) = RewardEntry(
        sessionId = sessionId,
        childId = "child-1",
        creditedMinutes = credited,
        computedMinutes = computed,
        score = 90,
        totalQuestions = questions,
        firstCorrect = 9,
        retryCorrect = 1,
        practice = false,
        createdAtMs = 1_000L,
        dayKey = "2026-12-25",
        kind = kind,
    )

    @Test
    fun filtersClassifyTimelineRows() {
        val quiz = entry("quiz-1", questions = 10)
        val bonus = entry("bonus-1")
        val penalty = entry("penalty-1", RewardEntryKind.PENALTY)
        val spend = entry("spend-1", RewardEntryKind.SPEND)
        val settle = entry("settle-child-1-2026-12-24")
        assertEquals(true, RecordFilters.matches(quiz, RecordFilter.QUIZ))
        assertEquals(false, RecordFilters.matches(bonus, RecordFilter.QUIZ))
        assertEquals(true, RecordFilters.matches(bonus, RecordFilter.BONUS_PENALTY))
        assertEquals(true, RecordFilters.matches(penalty, RecordFilter.BONUS_PENALTY))
        assertEquals(false, RecordFilters.matches(spend, RecordFilter.BONUS_PENALTY))
        assertEquals(true, RecordFilters.matches(spend, RecordFilter.USAGE))
        assertEquals(true, RecordFilters.matches(settle, RecordFilter.USAGE))
        assertEquals(false, RecordFilters.matches(quiz, RecordFilter.USAGE))
        for (e in listOf(quiz, bonus, penalty, spend, settle)) {
            assertEquals(true, RecordFilters.matches(e, RecordFilter.ALL))
        }
        assertEquals(true, RecordFilters.policyRowVisible(RecordFilter.ALL))
        assertEquals(true, RecordFilters.policyRowVisible(RecordFilter.BONUS_PENALTY))
        assertEquals(false, RecordFilters.policyRowVisible(RecordFilter.QUIZ))
        assertEquals(false, RecordFilters.policyRowVisible(RecordFilter.USAGE))
    }

    @Test
    fun capTrimNoteOnlyWhenTrimmed() {
        assertEquals(
            "하루 최대 보상에 걸려 30분 중 10분만 지급",
            RecordFilters.capTrimNote(
                entry("quiz-1", credited = 10, computed = 30, questions = 10),
            ),
        )
        assertNull(RecordFilters.capTrimNote(
            entry("quiz-1", credited = 30, computed = 30, questions = 10)))
        assertNull(RecordFilters.capTrimNote(
            entry("bonus-1", credited = 10, computed = 30)))
    }
}
