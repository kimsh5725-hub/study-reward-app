package com.kimsh5725.studyreward.domain

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParentHomeModelTest {

    @Test
    fun wrapIndexCirclesBothWays() {
        assertEquals(0, ParentHomeModel.wrapIndex(0, 1, 1))
        assertEquals(0, ParentHomeModel.wrapIndex(0, -1, 1))
        assertEquals(1, ParentHomeModel.wrapIndex(0, 1, 2))
        assertEquals(0, ParentHomeModel.wrapIndex(1, 1, 2))
        assertEquals(1, ParentHomeModel.wrapIndex(0, -1, 2))
        assertEquals(0, ParentHomeModel.wrapIndex(2, 1, 3))
        assertEquals(2, ParentHomeModel.wrapIndex(0, -1, 3))
        assertEquals(0, ParentHomeModel.wrapIndex(0, 1, 0))
    }

    @Test
    fun selectionRepairsDeletedChild() {
        assertEquals(
            "b",
            ParentHomeModel.correctedSelection(listOf("a", "b"), "b"),
        )
        assertEquals(
            "a",
            ParentHomeModel.correctedSelection(listOf("a", "b"), "deleted"),
        )
        assertEquals("a", ParentHomeModel.correctedSelection(listOf("a"), null))
        assertNull(ParentHomeModel.correctedSelection(emptyList(), "a"))
    }

    @Test
    fun todayStatsCountsOnlyThisChildsCompletedSessions() {
        var ledger = RewardLedger()
        ledger = ledger.credit(
            "s1", "child-1", 20, 90, 10, 8, 1, false, 1_000L, "2026-12-23",
        ).ledger
        ledger = ledger.credit(
            "s2", "child-1", 0, 50, 10, 4, 1, true, 2_000L, "2026-12-23",
        ).ledger
        ledger = ledger.credit(
            "s3", "child-2", 30, 100, 10, 10, 0, false, 3_000L, "2026-12-23",
        ).ledger
        ledger = ledger.penalty(
            "p1", "child-1", 10, 4_000L, "2026-12-23",
        ).ledger
        ledger = ledger.spend(
            "settle-child-1-2026-12-22", "child-1", 5, 5_000L, "2026-12-22",
        ).ledger
        val stats = ParentHomeModel.todayStats(ledger, "child-1", "2026-12-23")
        assertEquals(2, stats.sessions)
        assertEquals(20, stats.questions)
        assertEquals(14, stats.correct)
        assertEquals(20, stats.creditedMinutes)
        assertEquals("오늘 2회 · 20문제 · 정답 14 · +20분", stats.summary)
        assertEquals(
            "오늘 푼 문제가 아직 없어요",
            ParentHomeModel.todayStats(ledger, "child-1", "2026-12-24").summary,
        )
    }

    @Test
    fun summaries() {
        assertEquals("내일로 넘어가는 시간 꺼짐", ParentHomeModel.carryoverSummary(
            CarryoverConfig(enabled = false),
        ))
        assertEquals("내일로 넘어가는 시간 50%", ParentHomeModel.carryoverSummary(CarryoverConfig()))
        assertEquals(
            "내일로 넘어가는 시간 50% · 점수 80↑",
            ParentHomeModel.carryoverSummary(CarryoverConfig(minScorePercent = 80)),
        )
    }

    @Test
    fun lastHeartbeatLabelShowsDateWhenNotToday() {
        val zone = TimeZone.getTimeZone("Asia/Seoul")
        fun at(day: Int, hour: Int, minute: Int): Long =
            Calendar.getInstance(zone).apply {
                set(2026, Calendar.DECEMBER, day, hour, minute, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        val now = at(25, 18, 0)
        assertEquals("14:20", ParentHomeModel.lastHeartbeatLabel(
            at(25, 14, 20), now, zone))
        assertEquals("12/24 14:20", ParentHomeModel.lastHeartbeatLabel(
            at(24, 14, 20), now, zone))
        assertNull(ParentHomeModel.lastHeartbeatLabel(null, now, zone))
        assertNull(ParentHomeModel.lastHeartbeatLabel(0, now, zone))
    }

    @Test
    fun connectionBadgeStates() {
        assertEquals(
            ParentHomeModel.ConnectionBadge.UNLINKED,
            ParentHomeModel.connectionBadge(0, HeartbeatStatus.NORMAL),
        )
        assertEquals(
            ParentHomeModel.ConnectionBadge.CONNECTED,
            ParentHomeModel.connectionBadge(1, HeartbeatStatus.NORMAL),
        )
        assertEquals(
            ParentHomeModel.ConnectionBadge.CHECK_NEEDED,
            ParentHomeModel.connectionBadge(1, HeartbeatStatus.DELAYED),
        )
        assertEquals(
            ParentHomeModel.ConnectionBadge.CHECK_NEEDED,
            ParentHomeModel.connectionBadge(1, HeartbeatStatus.UNVERIFIABLE),
        )
        assertEquals(
            ParentHomeModel.ConnectionBadge.CHECK_NEEDED,
            ParentHomeModel.connectionBadge(1, null),
        )
    }

    @Test
    fun remoteTimeDisplayRequiresPublishedChildSnapshot() {
        // Old child build: wallet fields published, childHome* never
        // written (updatedAt 0). Must fall back, not render 0분/09:00.
        val legacy = DeviceAppPolicy(
            walletDayKey = "2026-12-31",
            walletCarriedSec = 600,
        )
        assertNull(
            ParentHomeModel.remoteTimeDisplay(legacy, "2026-12-31", 3_600),
        )
        val published = legacy.copy(
            childHomeBaseSec = 1_800,
            childHomeBonusSec = 600,
            childHomeUsedTodaySec = 1_200,
            childHomeUpdatedAtMs = 1_798_700_000_000L,
        )
        val display = ParentHomeModel.remoteTimeDisplay(
            published, "2026-12-31", 3_600,
        )!!
        assertEquals(1_800, display.breakdown.baseSec)
        assertEquals(600, display.breakdown.carriedSec)
        assertEquals(1_200, display.usedTodaySec)
        assertEquals(1_798_700_000_000L, display.updatedAtMs)
        assertNull(
            ParentHomeModel.remoteTimeDisplay(published, "2027-01-01", 3_600),
        )
        // Old child build published no bonus split: the lump bonus
        // is planned from the first waterfall pool (not invented
        // static seconds), and pools total what the home displays.
        assertEquals(0, display.penaltyPools.staticBonusSec)
        assertEquals(2_400, display.penaltyPools.baseSec)
        assertEquals(0, display.penaltyPools.ledgerSec)
        assertEquals(
            display.breakdown.totalSec, display.penaltyPools.totalSec,
        )
    }

    @Test
    fun remotePenaltyPoolsUsePublishedBonusSplit() {
        val published = DeviceAppPolicy(
            walletDayKey = "2026-12-31",
            walletCarriedSec = 7_200,
            childHomeBaseSec = 3_000,
            childHomeBonusSec = 9_300,
            childHomeDeviceBonusSec = 300,
            childHomeStaticBonusSec = 3_000,
            childHomeLedgerSec = 6_000,
            childHomeUpdatedAtMs = 1_798_700_000_000L,
        )
        val pools = ParentHomeModel.remoteTimeDisplay(
            published, "2026-12-31", 3_000,
        )!!.penaltyPools
        assertEquals(3_000, pools.baseSec)
        assertEquals(300, pools.deviceBonusSec)
        assertEquals(3_000, pools.staticBonusSec)
        assertEquals(6_000, pools.ledgerSec)
        assertEquals(7_200, pools.carriedSec)
        // A split drifting past the published bonus total is
        // trimmed ledger-first so pools match the displayed total.
        val drifted = ParentHomeModel.remoteTimeDisplay(
            published.copy(childHomeLedgerSec = 9_000),
            "2026-12-31", 3_000,
        )!!.penaltyPools
        assertEquals(9_300, drifted.deviceBonusSec +
            drifted.staticBonusSec + drifted.ledgerSec)
        assertEquals(6_000, drifted.ledgerSec)
    }

    @Test
    fun remoteTimeDisplayFoldsPendingBonusAndPenalty() {
        // Child snapshot: base 30m, bonus 10m (quiz), carried 10m.
        // Parent then grants +5m bonus and a 10m penalty (5m base +
        // 5m ledger); neither has reached the child snapshot yet,
        // so the parent home must move immediately (2027-01-01).
        val published = DeviceAppPolicy(
            walletDayKey = "2027-01-01",
            walletCarriedSec = 600,
            childHomeBaseSec = 1_800,
            childHomeBaseGrantedSec = 3_600,
            childHomeBonusSec = 600,
            childHomeLedgerSec = 600,
            childHomeSplitVersion = 1,
            childHomeTodayBonusMin = listOf(10, 0, 0, 0),
            childHomeUpdatedAtMs = 1_798_700_000_000L,
        )
        var ledger = RewardLedger()
        // Parent ledger is behind on quiz credits (5 of the 10):
        // per-source max must keep the remote 10, not re-add.
        ledger = ledger.credit(
            "quiz-1", "child-1", 5, 100, 10, 10, 0, false,
            1_000L, "2027-01-01",
        ).ledger
        ledger = ledger.credit(
            "bonus-1", "child-1", 5, 0, 0, 0, 0, false,
            2_000L, "2027-01-01",
        ).ledger
        val withBonus = ParentHomeModel.remoteTimeDisplay(
            published, "2027-01-01", 3_600, ledger, "child-1",
        )!!
        assertEquals(listOf(0, 5, 0, 0), withBonus.pendingBonusMin)
        assertEquals(listOf(10, 5, 0, 0), withBonus.todayBonusMin)
        assertEquals(900, withBonus.breakdown.bonusSec)
        assertEquals(900, withBonus.penaltyPools.ledgerSec)
        assertEquals(0, withBonus.pendingPenaltySec)

        ledger = ledger.penaltyBreakdown(
            penaltyId = "penalty-1", childId = "child-1",
            baseSec = 300, deviceBonusSec = 0, staticBonusSec = 0,
            ledgerSec = 300, carriedSec = 0,
            createdAtMs = 3_000L, dayKey = "2027-01-01",
        ).ledger
        val withBoth = ParentHomeModel.remoteTimeDisplay(
            published, "2027-01-01", 3_600, ledger, "child-1",
        )!!
        assertEquals(600, withBoth.pendingPenaltySec)
        assertEquals(600, withBoth.penaltySec)
        assertEquals(1_500, withBoth.breakdown.baseSec)
        assertEquals(600, withBoth.breakdown.bonusSec)
        assertEquals(600, withBoth.breakdown.carriedSec)
        assertEquals(
            withBoth.breakdown.totalSec, withBoth.penaltyPools.totalSec,
        )
        // Once the child snapshot catches up, nothing is pending
        // and the same figures come from the snapshot alone.
        val caughtUp = ParentHomeModel.remoteTimeDisplay(
            published.copy(
                childHomeBaseSec = 1_500,
                childHomeBonusSec = 600,
                childHomeLedgerSec = 600,
                childHomePenaltySec = 600,
                childHomeTodayBonusMin = listOf(10, 5, 0, 0),
            ),
            "2027-01-01", 3_600, ledger, "child-1",
        )!!
        assertEquals(listOf(0, 0, 0, 0), caughtUp.pendingBonusMin)
        assertEquals(0, caughtUp.pendingPenaltySec)
        assertEquals(withBoth.breakdown, caughtUp.breakdown)
        // Old child build (no split published): never guess a diff.
        val legacy = ParentHomeModel.remoteTimeDisplay(
            published.copy(
                childHomeSplitVersion = 0,
                childHomeTodayBonusMin = emptyList(),
            ),
            "2027-01-01", 3_600, ledger, "child-1",
        )!!
        assertEquals(listOf(0, 0, 0, 0), legacy.pendingBonusMin)
        assertEquals(0, legacy.pendingPenaltySec)
    }

    @Test
    fun anomalyCountOnlySuspiciousRecentEvents() {
        val now = 100_000_000L
        fun event(seq: Long, type: LockEventType, atMs: Long) =
            LockEvent(seq, atMs, type)
        val events = listOf(
            event(1, LockEventType.LOCK_ON, now),
            event(2, LockEventType.GUARD_ESCAPED, now),
            event(3, LockEventType.ADMIN_DISABLED, now - 1_000),
            event(4, LockEventType.CLOCK_JUMP, now - 48 * 60 * 60 * 1000L),
        )
        assertEquals(
            2,
            ParentHomeModel.anomalyCount(events, now - 24 * 60 * 60 * 1000L),
        )
    }
}
