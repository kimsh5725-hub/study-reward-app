package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuizSessionTest {

    private fun question(
        id: String,
        answer: String,
        kind: QuestionKind = QuestionKind.SHORT,
        unitFields: List<UnitField> = emptyList(),
    ) = Question(
        id = id,
        subject = Subject.MATH,
        grade = 2,
        unit = "test",
        difficulty = 2,
        prompt = "prompt $id",
        answer = answer,
        solutionSteps = listOf("answer is $answer"),
        source = QuestionSource.TEMPLATE,
        lifecycle = QuestionLifecycle.ACTIVE,
        independentlyVerified = true,
        kind = kind,
        unitFields = unitFields,
    )

    @Test
    fun `all correct on first pass scores 100`() {
        val session = QuizSession(listOf(question("a", "7"), question("b", "12")))
        session.answerFirst("a", "7")
        session.answerFirst("b", " 12 ")
        assertTrue(session.wrongQuestions().isEmpty())
        assertEquals(100, session.result().score)
        assertEquals(2, session.result().firstCorrect)
    }

    @Test
    fun `retry fix earns half share`() {
        val session = QuizSession(
            listOf(question("a", "7"), question("b", "12"), question("c", "3"), question("d", "9")),
        )
        session.answerFirst("a", "7")
        session.answerFirst("b", "11")
        session.answerFirst("c", "3")
        session.answerFirst("d", "8")
        assertEquals(listOf("b", "d"), session.wrongQuestions().map { it.id })
        session.answerRetry("b", "12")
        session.answerRetry("d", "1")
        // 2 full shares (50) + 1 half share (12.5) = 62.5 -> 63
        assertEquals(63, session.result().score)
        assertEquals(1, session.result().retryCorrect)
    }

    @Test
    fun `numeric answers compare by value and ignore separators`() {
        val q = question("a", "1000")
        assertTrue(QuizSession.isCorrect(q, "1,000"))
        assertTrue(QuizSession.isCorrect(q, "1000.0"))
        assertFalse(QuizSession.isCorrect(q, "100"))
        assertFalse(QuizSession.isCorrect(q, null))
        assertFalse(QuizSession.isCorrect(q, " "))
    }

    @Test
    fun `unit split answers compare box by box`() {
        val q = question(
            id = "time",
            answer = "15시간 30분",
            kind = QuestionKind.UNIT_SPLIT,
            unitFields = listOf(UnitField("시간", "15"), UnitField("분", "30")),
        )
        assertTrue(QuizSession.isCorrect(q, "15|30"))
        assertTrue(QuizSession.isCorrect(q, "15 | 30"))
        assertTrue(QuizSession.isCorrect(q, "15시간 30분"))
        assertFalse(QuizSession.isCorrect(q, "15|3"))
        assertFalse(QuizSession.isCorrect(q, "15.5|0"))
        assertFalse(QuizSession.isCorrect(q, "15"))
    }

    @Test
    fun `unit split grading policy carry hint blanks and leading zeros`() {
        val q = question(
            id = "time2",
            answer = "2시간 30분",
            kind = QuestionKind.UNIT_SPLIT,
            unitFields = listOf(UnitField("시간", "2"), UnitField("분", "30")),
        )
        // Standard normalized form only; equivalent carry is not correct
        // but asks for a hint instead of an immediate wrong mark.
        assertTrue(QuizSession.isCorrect(q, "2|30"))
        assertFalse(QuizSession.isCorrect(q, "1|90"))
        assertTrue(QuizSession.needsCarryHint(q, "1|90"))
        assertFalse(QuizSession.needsCarryHint(q, "1|80"))
        assertFalse(QuizSession.needsCarryHint(q, "2|30"))
        // Leading zeros allowed, single blank box counts as 0,
        // all-blank is blocked (never correct).
        assertTrue(QuizSession.isCorrect(q, "02|030"))
        val zeroMin = question(
            id = "time3",
            answer = "2시간 0분",
            kind = QuestionKind.UNIT_SPLIT,
            unitFields = listOf(UnitField("시간", "2"), UnitField("분", "0")),
        )
        assertTrue(QuizSession.isCorrect(zeroMin, "2|"))
        assertFalse(QuizSession.isCorrect(zeroMin, "|0"))
        assertFalse(QuizSession.isCorrect(q, "|"))
        assertTrue(QuizSession.isAllBlankUnitInput(" | "))
        assertFalse(QuizSession.isAllBlankUnitInput("2|"))
    }

    @Test
    fun `submitted answer cannot be changed by going back`() {
        val session = QuizSession(listOf(question("a", "7"), question("b", "12")))
        session.submitFirst("a", "8")
        // 18: before final submit, going back and fixing counts.
        session.answerFirst("a", "7")
        session.submitFirst("a", "8")
        assertEquals("8", session.firstAnswer("a"))
        assertFalse(session.isFirstSubmitted("a"))
        session.submitFirst("b", "12")
        // After grading starts the first pass locks as a whole.
        session.lockFirstPass()
        session.answerFirst("a", "7")
        assertEquals("8", session.firstAnswer("a"))
        assertTrue(session.isFirstSubmitted("a"))
        assertEquals(50, session.result().score)
        // Retry answers lock the same way.
        session.submitRetry("a", "9")
        session.answerRetry("a", "7")
        assertEquals("9", session.retryAnswer("a"))
        assertEquals(50, session.result().score)
    }

    @Test
    fun `unanswered questions count as wrong`() {
        val session = QuizSession(listOf(question("a", "7"), question("b", "12")))
        session.answerFirst("a", "7")
        assertEquals(listOf("b"), session.wrongQuestions().map { it.id })
        assertEquals(50, session.result().score)
    }
}
