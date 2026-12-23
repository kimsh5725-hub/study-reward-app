package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeWalletTest {

    private fun family(
        baseMin: Int = 2,
        childWideSec: Int = 0,
        childDeviceSec: Int = 0,
        deviceBonusSec: Int = 0,
    ) = FamilyAdminState(
        children = listOf(
            ManagedChild(
                "child-1", "민서", 2, 3, "coral",
                List(7) { baseMin },
                childWideBonusSec = childWideSec,
                childDeviceBonusSec = childDeviceSec,
            ),
        ),
        devices = listOf(
            ManagedDevice(
                "device-1", "태블릿", "tablet", listOf("child-1"),
                bonusRemainingSec = deviceBonusSec,
            ),
        ),
    )

    private fun seeded(f: FamilyAdminState) =
        TimeWalletState().ensureDay(f, "2026-12-23", weekdayIndex = 2)

    @Test
    fun drawFollowsWaterfallBaseThenNarrowThenCommonThenWide() {
        val wallet = seeded(
            family(baseMin = 1, childWideSec = 60, childDeviceSec = 60, deviceBonusSec = 60),
        )
        val result = wallet.draw(
            childId = "child-1", deviceId = "device-1", deviceCommonUsable = true,
            seconds = 180, pkg = "com.example.game",
            windowStartMs = 0, windowEndMs = 180_000,
            dayKey = "2026-12-23", ledger = RewardLedger(),
        )
        assertEquals(60, result.delta.baseSec)
        assertEquals(60, result.delta.childDeviceSec)
        assertEquals(60, result.delta.deviceCommonSec)
        assertEquals(0, result.delta.childWideSec)
        assertEquals(60, result.remainingTotalSec)
        assertEquals(180, result.wallet.child("child-1")!!.usedTodaySec)
    }

    @Test
    fun deviceCommonSkippedWhenAutoDrawOff() {
        val wallet = seeded(family(baseMin = 0, childWideSec = 120, deviceBonusSec = 600))
        val result = wallet.draw(
            "child-1", "device-1", deviceCommonUsable = false,
            seconds = 60, pkg = "com.example.game",
            windowStartMs = 0, windowEndMs = 60_000,
            dayKey = "2026-12-23", ledger = RewardLedger(),
        )
        assertEquals(0, result.delta.deviceCommonSec)
        assertEquals(60, result.delta.childWideSec)
        assertEquals(600, result.wallet.device("device-1")!!.bonusRemainingSec)
    }

    @Test
    fun rewardLedgerSpendIsAppendedOncePerDelta() {
        val ledger = RewardLedger().credit(
            sessionId = "s1", childId = "child-1", computedMinutes = 3,
            score = 90, totalQuestions = 10, firstCorrect = 9, retryCorrect = 0,
            practice = false, createdAtMs = 0, dayKey = "2026-12-23",
        ).ledger
        val wallet = seeded(family(baseMin = 0))
        val first = wallet.draw(
            "child-1", "device-1", true, 60, "com.example.game",
            0, 60_000, "2026-12-23", ledger,
        )
        assertEquals(60, first.delta.childWideSec)
        assertEquals(2, first.ledger.balanceMinutes("child-1"))
        assertEquals(1, first.ledger.spentOn("child-1", "2026-12-23"))
        // SPEND idempotency key carries dayKey + delta bucket id.
        assertTrue(
            first.ledger.entries.any {
                it.kind == RewardEntryKind.SPEND &&
                    it.sessionId == "spend-2026-12-23-" + first.delta.id
            },
        )
        val second = first.wallet.draw(
            "child-1", "device-1", true, 60, "com.example.game",
            60_000, 120_000, "2026-12-23", first.ledger,
        )
        assertEquals(1, second.ledger.balanceMinutes("child-1"))
        assertTrue(second.delta.seq > first.delta.seq)
    }

    @Test
    fun subMinuteLedgerDrawReturnsChangeToStaticPool() {
        val ledger = RewardLedger().credit(
            sessionId = "s1", childId = "child-1", computedMinutes = 2,
            score = 90, totalQuestions = 10, firstCorrect = 9, retryCorrect = 0,
            practice = false, createdAtMs = 0, dayKey = "2026-12-23",
        ).ledger
        // 30s of base left, then 30s must come from the ledger pool.
        val wallet = seeded(family(baseMin = 1)).let {
            it.copy(children = it.children.map { c -> c.copy(baseRemainingSec = 30) })
        }
        val result = wallet.draw(
            "child-1", "device-1", true, 60, "com.example.game",
            0, 60_000, "2026-12-23", ledger,
        )
        assertEquals(30, result.delta.baseSec)
        assertEquals(30, result.delta.childWideSec)
        assertEquals(1, result.ledger.balanceMinutes("child-1"))
        // 30s change from the spent minute stays usable.
        assertEquals(30, result.wallet.child("child-1")!!.childWideBonusSec)
        assertEquals(90, result.remainingTotalSec)
    }

    @Test
    fun drawClampsAtZeroAndReportsInsufficient() {
        val wallet = seeded(family(baseMin = 1))
        val result = wallet.draw(
            "child-1", "device-1", true, 180, "com.example.game",
            0, 180_000, "2026-12-23", RewardLedger(),
        )
        assertEquals(60, result.delta.appliedSec)
        assertEquals(120, result.delta.insufficientSec)
        assertEquals(0, result.remainingTotalSec)
    }

    @Test
    fun penaltyHitsBaseFirstThenCarriesOverToNextReset() {
        val f = family(baseMin = 20)
        val wallet = seeded(f)
        val penalty = wallet.applyPenalty("child-1", minutes = 30)
        assertEquals(20 * 60, penalty.todaySec)
        assertEquals(10 * 60, penalty.carryoverSec)
        assertEquals(0, penalty.wallet.child("child-1")!!.baseRemainingSec)
        // Next 06:00: 20min policy - 10min carry-over = 10min granted.
        val nextDay = penalty.wallet.ensureDay(f, "2026-12-24", weekdayIndex = 3)
        val child = nextDay.child("child-1")!!
        assertEquals(10 * 60, child.baseRemainingSec)
        assertEquals(0, child.carryoverPenaltySec)
        assertEquals(0, child.usedTodaySec)
    }

    @Test
    fun carryoverLargerThanGrantKeepsRemainder() {
        val f = family(baseMin = 10)
        val wallet = seeded(f).applyPenalty("child-1", minutes = 25).wallet
        val nextDay = wallet.ensureDay(f, "2026-12-24", weekdayIndex = 3)
        val child = nextDay.child("child-1")!!
        assertEquals(0, child.baseRemainingSec)
        assertEquals(5 * 60, child.carryoverPenaltySec)
    }

    @Test
    fun serializeRoundTrip() {
        val wallet = seeded(family(baseMin = 5, deviceBonusSec = 60)).draw(
            "child-1", "device-1", true, 60, "com.example.game",
            0, 60_000, "2026-12-23", RewardLedger(),
        ).wallet
        val restored = TimeWalletState.deserialize(wallet.serialize() + "\nbroken|line")
        assertEquals(wallet.children, restored.children)
        assertEquals(wallet.devices, restored.devices)
        assertEquals(wallet.deltas, restored.deltas)
        assertEquals(wallet.nextSeq, restored.nextSeq)
    }
}
