package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuizDraftTest {

    private fun draft() = QuizDraft(
        childId = "child-1",
        sessionId = "session-1",
        dayKey = "2026-12-23",
        questionIds = listOf("q1", "q2", "q3"),
        queueIds = listOf("q1", "q2", "q3"),
        queueIndex = 1,
        retryPhase = false,
        firstAnswers = mapOf("q1" to "15|30"),
        retryAnswers = emptyMap(),
        currentInput = "7",
        savedAtMs = 1234L,
        elapsedSeconds = 95L,
        submittedFirstIds = listOf("q1"),
    )

    @Test
    fun roundTripKeepsAnswersAndPosition() {
        val restored = QuizDraft.deserialize(draft().serialize())
        assertEquals(draft(), restored)
        assertEquals("2/3", restored!!.progressLabel)
    }

    @Test
    fun staleOrBrokenDraftIsDiscarded() {
        assertFalse(draft().isForToday("2026-12-24"))
        assertTrue(draft().isForToday("2026-12-23"))
        assertNull(QuizDraft.deserialize(null))
        assertNull(QuizDraft.deserialize("garbage"))
        assertNull(QuizDraft.deserialize(draft().serialize().replace("v1", "v9")))
    }
}
