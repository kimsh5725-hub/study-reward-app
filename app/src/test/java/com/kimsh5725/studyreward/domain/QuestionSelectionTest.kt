package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class QuestionSelectionTest {

    private fun question(id: String) = Question(
        id = id,
        subject = Subject.MATH,
        grade = 2,
        unit = "단위",
        difficulty = 1,
        prompt = "문제 $id",
        answer = "1",
        solutionSteps = listOf("풀이"),
        source = QuestionSource.TEMPLATE,
        level = 1,
        kind = QuestionKind.SHORT,
    )

    @Test
    fun `최근 푼 문제는 뒤로 밀린다`() {
        val pool = (1..10).map { question("q$it") }
        val picked = QuestionSelection.pick(
            pool, 5, listOf("q1", "q2", "q3"), Random(7),
        )
        assertEquals(5, picked.size)
        assertTrue(picked.none { it.id in setOf("q1", "q2", "q3") })
    }

    @Test
    fun `신선한 문제가 부족하면 오래된 최근 문제부터 채운다`() {
        val pool = (1..5).map { question("q$it") }
        // q1 newest, q5 oldest of the recent set.
        val picked = QuestionSelection.pick(
            pool, 5, listOf("q1", "q2", "q3", "q4", "q5"), Random(7),
        )
        assertEquals(listOf("q5", "q4", "q3", "q2", "q1"), picked.map { it.id })
    }

    @Test
    fun `기록이 없으면 그냥 뽑는다`() {
        val pool = (1..4).map { question("q$it") }
        val picked = QuestionSelection.pick(pool, 3, emptyList(), Random(7))
        assertEquals(3, picked.size)
        assertEquals(3, picked.distinctBy { it.id }.size)
    }

    @Test
    fun `최근 문제 목록은 최신 세션부터 중복 없이`() {
        val history = StudyHistory(
            listOf(
                record("s1", "child", 100L, listOf("a", "b")),
                record("s2", "child", 200L, listOf("b", "c")),
                record("s3", "other", 300L, listOf("z")),
            ),
        )
        assertEquals(
            listOf("b", "c", "a"),
            history.recentQuestionIds("child"),
        )
    }

    private fun record(
        sessionId: String,
        childId: String,
        createdAtMs: Long,
        questionIds: List<String>,
    ) = StudyRecord(
        sessionId = sessionId,
        childId = childId,
        dayKey = "2026-12-26",
        createdAtMs = createdAtMs,
        score = 100,
        totalQuestions = questionIds.size,
        firstCorrect = questionIds.size,
        retryCorrect = 0,
        creditedMinutes = 10,
        allowanceWon = 0,
        perfectBonusMinutes = 0,
        perfectBonusWon = 0,
        wrongQuestionIds = emptyList(),
        firstAnswers = emptyMap(),
        retryAnswers = emptyMap(),
        questionIds = questionIds,
    )
}
