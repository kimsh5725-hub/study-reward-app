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
        // Manual grant/adjustment: no quiz, no bonus- prefix.
        val manual = entry("manual-1")
        assertEquals(true, RecordFilters.matches(manual, RecordFilter.BONUS_PENALTY))
        assertEquals(false, RecordFilters.matches(manual, RecordFilter.QUIZ))
        assertEquals(false, RecordFilters.matches(manual, RecordFilter.USAGE))
        assertEquals(false, RecordFilters.matches(settle, RecordFilter.BONUS_PENALTY))
        assertEquals(true, RecordFilters.policyRowVisible(RecordFilter.ALL))
        assertEquals(true, RecordFilters.policyRowVisible(RecordFilter.BONUS_PENALTY))
        assertEquals(false, RecordFilters.policyRowVisible(RecordFilter.QUIZ))
        assertEquals(false, RecordFilters.policyRowVisible(RecordFilter.USAGE))
        // 위치 하위탭은 원장 행이 아니라 입출입 이벤트를 그린다.
        assertEquals(false, RecordFilters.matches(quiz, RecordFilter.LOCATION))
        assertEquals(false, RecordFilters.policyRowVisible(RecordFilter.LOCATION))
        // 공부하기 레슨 완료 보상은 학습·풀이 탭에 들어간다
        // (2026-12-28 사용자 지시).
        val lesson = entry("lesson-child-1-g2s2_u1_l2", credited = 5, computed = 5)
        assertEquals(true, RecordFilters.matches(lesson, RecordFilter.QUIZ))
        assertEquals(false, RecordFilters.matches(lesson, RecordFilter.BONUS_PENALTY))
        assertEquals(false, RecordFilters.matches(lesson, RecordFilter.USAGE))
        assertEquals("학습·풀이", RecordFilter.QUIZ.label)
    }

    @Test
    fun capTrimNoteOnlyWhenTrimmed() {
        assertEquals(
            "상한에 걸려 30분 중 10분만 지급",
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
