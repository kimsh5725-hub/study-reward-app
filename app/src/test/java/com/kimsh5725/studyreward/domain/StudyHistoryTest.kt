package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class StudyHistoryTest {

    private fun record(id: String, day: String = "2026-12-23") = StudyRecord(
        sessionId = id, childId = "child-a", dayKey = day,
        createdAtMs = 1000L, score = 80, totalQuestions = 5,
        firstCorrect = 3, retryCorrect = 1, creditedMinutes = 20,
        allowanceWon = 300, perfectBonusMinutes = 0, perfectBonusWon = 0,
        wrongQuestionIds = listOf("q2", "q4"),
        firstAnswers = mapOf("q2" to "1|2", "q4" to "답;예시=값"),
        retryAnswers = mapOf("q2" to "3"),
        durationSeconds = 200L,
    )

    @Test
    fun roundTripKeepsAnswersAndWrongIds() {
        val history = StudyHistory().add(record("s1"))
        val restored = StudyHistory.deserialize(history.serialize())
        assertEquals(history.records, restored.records)
        assertEquals(2, restored.todayWrongCount("child-a", "2026-12-23"))
        assertEquals(300, restored.allowanceBalanceWon("child-a"))
        assertEquals("3분 20초", restored.records[0].durationText)
    }

    @Test
    fun legacyRecordWithoutDurationStillLoads() {
        // Strip duration + the two v0.10.81 parent-mark fields.
        val raw = StudyHistory().add(record("s1")).serialize()
            .substringBeforeLast("|").substringBeforeLast("|")
            .substringBeforeLast("|")
        val restored = StudyHistory.deserialize(raw)
        assertEquals(1, restored.records.size)
        assertEquals(0L, restored.records[0].durationSeconds)
        assertEquals(null, restored.records[0].durationText)
    }

    @Test
    fun addIsIdempotentAndTodayIsScoped() {
        val history = StudyHistory().add(record("s1")).add(record("s1"))
            .add(record("s2", day = "2026-12-22"))
        assertEquals(2, history.records.size)
        assertEquals(1, history.today("child-a", "2026-12-23").size)
        assertEquals(0, history.today("child-b", "2026-12-23").size)
    }

    @Test
    fun parentMarksRoundTripAndMergeByUnion() {
        val marked = record("s1").copy(
            parentCorrectQuestionIds = listOf("q2"),
            reportedQuestionIds = listOf("q4"),
        )
        val restored = StudyHistory.deserialize(
            StudyHistory().add(marked).serialize(),
        )
        assertEquals(listOf("q2"), restored.records[0].parentCorrectQuestionIds)
        assertEquals(listOf("q4"), restored.records[0].reportedQuestionIds)
        assertEquals(setOf("q4"), restored.reportedQuestionIds("child-a"))
        // A mark that only exists remotely unions into the local copy.
        val (merged, changed) = StudyHistory().add(record("s1"))
            .mergedWith(listOf(marked))
        assertEquals(1, changed)
        assertEquals(
            listOf("q2"), merged.records[0].parentCorrectQuestionIds,
        )
    }

    @Test
    fun malformedLinesAreSkipped() {
        val raw = "broken|line\n" + StudyHistory().add(record("s1")).serialize()
        assertEquals(1, StudyHistory.deserialize(raw).records.size)
    }
}