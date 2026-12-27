package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class BonusSourcesTest {

    private fun entry(
        sessionId: String,
        minutes: Int,
        atMs: Long,
        kind: RewardEntryKind = RewardEntryKind.CREDIT,
        dayKey: String = "2026-12-27",
        penaltyLedgerSec: Int = 0,
        penaltyBaseSec: Int = 0,
    ) = RewardEntry(
        sessionId = sessionId,
        childId = "child-1",
        creditedMinutes = minutes,
        computedMinutes = minutes,
        score = 0,
        totalQuestions = 0,
        firstCorrect = 0,
        retryCorrect = 0,
        practice = false,
        createdAtMs = atMs,
        dayKey = dayKey,
        kind = kind,
        penaltyLedgerSec = penaltyLedgerSec,
        penaltyBaseSec = penaltyBaseSec,
    )

    @Test
    fun spentParentBonusIsNotReattributedToNewQuizCredit() {
        // #243: parent gave 50 long ago and it was spent; a fresh
        // 60-minute quiz credit must read as 문제 60, not 문제 5 +
        // 부모 50 (the old all-time-total attribution).
        val entries = listOf(
            entry("bonus-1", 50, 1_000L),
            entry("spend-1", 50, 2_000L, RewardEntryKind.SPEND),
            entry("quiz-1", 60, 3_000L),
        )
        // The spend eats the parent 50 first, so only the fresh
        // quiz minutes remain.
        assertEquals(
            listOf(60, 0, 0, 0),
            BonusSources.remainingBySource(entries, "child-1"),
        )
    }

    @Test
    fun fifoConsumesOldestSourceFirst() {
        val entries = listOf(
            entry("quiz-1", 30, 1_000L),
            entry("bonus-1", 20, 2_000L),
            entry("challenge-1", 10, 3_000L),
            entry("spend-1", 40, 4_000L, RewardEntryKind.SPEND),
        )
        assertEquals(
            listOf(0, 10, 10, 0),
            BonusSources.remainingBySource(entries, "child-1"),
        )
    }

    @Test
    fun legacyPenaltyDoesNotConsumeSources() {
        val entries = listOf(
            entry("bonus-1", 20, 1_000L),
            entry("pen-1", 20, 2_000L, RewardEntryKind.PENALTY),
        )
        assertEquals(
            listOf(0, 20, 0, 0),
            BonusSources.remainingBySource(entries, "child-1"),
        )
    }

    @Test
    fun breakdownPenaltyConsumesSources() {
        val entries = listOf(
            entry("quiz-1", 20, 1_000L),
            entry(
                "pen-1", 5, 2_000L, RewardEntryKind.PENALTY,
                penaltyLedgerSec = 300,
            ),
        )
        assertEquals(
            listOf(15, 0, 0, 0),
            BonusSources.remainingBySource(entries, "child-1"),
        )
    }

    @Test
    fun breakdownPenaltyConsumesOnlyLedgerMinutes() {
        // 제미나이 리뷰 대조 (2026-12-28): breakdown PENALTY의
        // creditedMinutes는 총 벌점이 아니라 원장 몫
        // (ceil(penaltyLedgerSec/60))만이다 — RewardLedger
        // .penaltyBreakdown이 그렇게 만들고 balanceMinutes도
        // 같은 값을 뺀다. 기본시간 몫(penaltyBaseSec)이 섞여도
        // 출처 큐는 원장 몫만큼만 줄어야 한다.
        val entries = listOf(
            entry("quiz-1", 20, 1_000L),
            entry(
                "pen-1", 5, 2_000L, RewardEntryKind.PENALTY,
                penaltyLedgerSec = 300, penaltyBaseSec = 1_800,
            ),
        )
        assertEquals(
            listOf(15, 0, 0, 0),
            BonusSources.remainingBySource(entries, "child-1"),
        )
    }

    @Test
    fun todayCreditedIsCumulativeBySource() {
        val entries = listOf(
            entry("quiz-1", 30, 1_000L, dayKey = "2026-12-28"),
            entry("lesson-child-1-g2s2_u1_l1", 5, 2_000L, dayKey = "2026-12-28"),
            entry("bonus-1", 20, 3_000L, dayKey = "2026-12-28"),
            entry("challenge-1", 10, 4_000L, dayKey = "2026-12-27"),
            entry("spend-1", 40, 5_000L, RewardEntryKind.SPEND, dayKey = "2026-12-28"),
        )
        assertEquals(
            listOf(35, 20, 0, 0),
            BonusSources.creditedOnBySource(entries, "child-1", "2026-12-28"),
        )
    }
}