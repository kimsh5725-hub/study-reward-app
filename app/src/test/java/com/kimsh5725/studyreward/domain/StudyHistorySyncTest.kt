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
        // 풀이노트도 같은 문서에 실려 부모 기기로 간다 (#204).
        assertTrue(
            (doc.fields["noteStrokes"] as String).contains("q1="),
        )
    }

    @Test
    fun mergedWithFillsNoteStrokesFromRemote() {
        // 부모 기기가 노트 없는 기록을 먼저 받아 둔 상태 (#204):
        // 같은 세션의 원격 기록이 노트를 담고 오면 채워져야 한다.
        val local = StudyHistory(
            listOf(
                record("s1").copy(
                    noteStrokes = emptyMap(),
                    questionIds = emptyList(),
                    durationSeconds = 0L,
                ),
            ),
        )
        val (merged, fresh) = local.mergedWith(listOf(record("s1")))
        assertEquals(1, fresh)
        val filled = merged.records.single()
        assertEquals(mapOf("q1" to "1,2;3,4"), filled.noteStrokes)
        assertEquals(listOf("q1", "q2"), filled.questionIds)
        assertEquals(95L, filled.durationSeconds)
        // 이미 노트가 있는 로컬 기록은 원격으로 덮지 않는다.
        val (again, freshAgain) = merged.mergedWith(
            listOf(record("s1").copy(noteStrokes = mapOf("q1" to "9,9"))),
        )
        assertEquals(0, freshAgain)
        assertEquals(
            mapOf("q1" to "1,2;3,4"),
            again.records.single().noteStrokes,
        )
    }

    @Test
    fun mergedWithAddsOnlyUnknownSessions() {
        val local = StudyHistory(listOf(record("s1")))
        val (merged, fresh) = local.mergedWith(listOf(record("s2", 2000L), record("s1")))
        assertEquals(1, fresh)
        assertEquals(listOf("s1", "s2"), merged.records.map { it.sessionId })
    }
}
