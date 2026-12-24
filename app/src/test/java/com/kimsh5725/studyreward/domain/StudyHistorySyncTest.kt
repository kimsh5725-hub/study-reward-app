package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyHistorySyncTest {

    private fun record(id: String, created: Long = 1000L) = StudyRecord(
        sessionId = id, childId = "c1", dayKey = "2026-12-24", createdAtMs = created,
        score = 80, totalQuestions = 5, firstCorrect = 4, retryCorrect = 1,
        creditedMinutes = 20, allowanceWon = 200, perfectBonusMinutes = 0,
        perfectBonusWon = 0, wrongQuestionIds = listOf("q2"),
        firstAnswers = mapOf("q1" to "10"), retryAnswers = emptyMap(),
        questionIds = listOf("q1", "q2"), noteStrokes = mapOf("q1" to "1,2;3,4"),
        durationSeconds = 95L,
    )

    @Test
    fun syncPlanCarriesDurationAndRecordExtras() {
        val docs = SyncPlan.pendingDocuments(
            familyId = "fam", ledger = RewardLedger(), wallet = TimeWalletState(),
            lockEvents = emptyList(), deviceId = "dev",
            history = StudyHistory(listOf(record("s1"))),
        )
        val doc = docs.single { it.path == "families/fam/studyHistory/s1" }
        assertEquals(95L, doc.fields["durationSeconds"])
        assertEquals(20L, doc.fields["creditedMinutes"])
        assertEquals(200L, doc.fields["allowanceWon"])
        assertTrue((doc.fields["questionIds"] as String).contains("q2"))
    }

    @Test
    fun mergedWithAddsOnlyUnknownSessions() {
        val local = StudyHistory(listOf(record("s1")))
        val (merged, fresh) = local.mergedWith(listOf(record("s2", 2000L), record("s1")))
        assertEquals(1, fresh)
        assertEquals(listOf("s1", "s2"), merged.records.map { it.sessionId })
    }
}
