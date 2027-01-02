package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarryoverTest {

    private val config = CarryoverConfig()

    @Test
    fun conditionMetAddsHalfOfTodayOnly() {
        // The reversal case: carried 200 + today 30 must become 215,
        // never (200 + 30) * 50% = 115.
        val settled = Carryover.settle(
            config,
            CarryoverBuckets(carriedMinutes = 200, todayRemainingMinutes = 30),
            listOf(CompletedSession(80)),
        )
        assertEquals(215, settled.carriedMinutes)
        assertEquals(0, settled.todayRemainingMinutes)
    }

    @Test
    fun missedDayKeepsCarriedAndResetsToday() {
        val settled = Carryover.settle(
            config,
            CarryoverBuckets(carriedMinutes = 200, todayRemainingMinutes = 30),
            emptyList(),
        )
        assertEquals(200, settled.carriedMinutes)
        assertEquals(0, settled.todayRemainingMinutes)
    }

    @Test
    fun scoreConditionUsesBestSessionOfTheDay() {
        val scored = CarryoverConfig(minScorePercent = 80)
        assertTrue(
            Carryover.conditionMet(
                scored,
                listOf(CompletedSession(90), CompletedSession(40)),
            ),
        )
        assertFalse(
            Carryover.conditionMet(
                scored,
                listOf(CompletedSession(79), CompletedSession(40)),
            ),
        )
        // Score condition off: completion alone qualifies.
        assertTrue(Carryover.conditionMet(config, listOf(CompletedSession(0))))
    }

    @Test
    fun disabledNeverCarries() {
        val off = CarryoverConfig(enabled = false)
        assertFalse(Carryover.conditionMet(off, listOf(CompletedSession(100))))
        assertEquals(
            0,
            Carryover.plannedCarryMinutes(
                off,
                CarryoverBuckets(carriedMinutes = 10, todayRemainingMinutes = 60),
            ),
        )
    }

    @Test
    fun plannedCarryLabelShowsTotalWithBreakdown() {
        // 2026-12-30 user report: existing 58 + added 24 at 80% must
        // read as a total of 82, not as "+24분" alone.
        assertEquals(
            "내일로 넘어가는 시간 총 82분 (기존 58 + 추가 24)",
            Carryover.plannedCarryLabel(58, 24),
        )
        assertEquals(
            "내일로 넘어가는 시간 총 24분",
            Carryover.plannedCarryLabel(0, 24),
        )
        // Child and parent preview share the 2027-01-02 wording.
        assertEquals(
            "내일로 넘어가는 시간 총 82분 (기존 58 + 추가 24)",
            Carryover.plannedCarryLabel(58, 24, forChild = true),
        )
    }

    @Test
    fun spendDrainsTodayBeforeCarried() {
        val buckets = CarryoverBuckets(carriedMinutes = 200, todayRemainingMinutes = 30)
        val small = Carryover.spend(buckets, 20)
        assertEquals(20, small.fromTodayMinutes)
        assertEquals(0, small.fromCarriedMinutes)
        assertEquals(200, small.buckets.carriedMinutes)

        val big = Carryover.spend(buckets, 50)
        assertEquals(30, big.fromTodayMinutes)
        assertEquals(20, big.fromCarriedMinutes)
        assertEquals(180, big.buckets.carriedMinutes)
        assertEquals(0, big.buckets.todayRemainingMinutes)

        val over = Carryover.spend(buckets, 999)
        assertEquals(769, over.shortfallMinutes)
        assertEquals(0, over.buckets.totalMinutes)
    }
}