package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteStrokesLimitTest {

    private fun record(notes: Map<String, String>) = StudyRecord(
        sessionId = "s1", childId = "c1", dayKey = "2026-12-24", createdAtMs = 1L,
        score = 80, totalQuestions = 5, firstCorrect = 4, retryCorrect = 1,
        creditedMinutes = 20, allowanceWon = 0, perfectBonusMinutes = 0,
        perfectBonusWon = 0, wrongQuestionIds = emptyList(),
        firstAnswers = emptyMap(), retryAnswers = emptyMap(),
        questionIds = notes.keys.toList(), noteStrokes = notes, durationSeconds = 30L,
    )

    @Test
    fun oversizedNotesAreCutToRuleLimitAtEntryBoundary() {
        // Each entry encodes to ~180k wire chars; two of them exceed the
        // 200k rule cap, so the second entry is dropped at the boundary.
        val big = "1,2;".repeat(20_000)
        val notes = mapOf("q1" to big, "q2" to big)
        val doc = SyncPlan.pendingDocuments(
            familyId = "fam", ledger = RewardLedger(), wallet = TimeWalletState(),
            lockEvents = emptyList(), deviceId = "dev",
            history = StudyHistory(listOf(record(notes))),
        ).single { it.path == "families/fam/studyHistory/s1" }
        val wire = doc.fields["noteStrokes"] as String
        assertTrue(wire.length <= SyncPlan.MAX_NOTE_STROKES_WIRE_CHARS)
        // First entry stays complete and parseable; the cut entry is dropped.
        assertTrue(wire.startsWith("q1="))
        assertTrue("q2=" !in wire)
        assertTrue(wire.split(";").all { it.indexOf('=') > 0 })
    }

    @Test
    fun oneEntryLargerThanTheCapFallsBackToEmpty() {
        val huge = "1,2;".repeat(40_000)
        val doc = SyncPlan.pendingDocuments(
            familyId = "fam", ledger = RewardLedger(), wallet = TimeWalletState(),
            lockEvents = emptyList(), deviceId = "dev",
            history = StudyHistory(listOf(record(mapOf("q1" to huge)))),
        ).single { it.path == "families/fam/studyHistory/s1" }
        assertEquals("", doc.fields["noteStrokes"])
    }

    @Test
    fun normalNotesPassThroughUnchanged() {
        val notes = mapOf("q1" to "1,2;3,4")
        val doc = SyncPlan.pendingDocuments(
            familyId = "fam", ledger = RewardLedger(), wallet = TimeWalletState(),
            lockEvents = emptyList(), deviceId = "dev",
            history = StudyHistory(listOf(record(notes))),
        ).single { it.path == "families/fam/studyHistory/s1" }
        assertEquals("q1=1%2C2%3B3%2C4", doc.fields["noteStrokes"])
    }
}
