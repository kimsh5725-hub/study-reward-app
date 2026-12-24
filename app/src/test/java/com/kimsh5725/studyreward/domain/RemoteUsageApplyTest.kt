package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteUsageApplyTest {

    private fun family() = FamilyAdminState(
        children = listOf(
            ManagedChild("c1", "아이", 2, 3, "coral", listOf(60, 60, 60, 60, 90, 120, 120)),
        ),
    )

    private fun wallet(): TimeWalletState =
        TimeWalletState().ensureDay(family(), "2026-12-24", weekdayIndex = 3)

    private fun delta(
        id: String = "usage-dev-1",
        day: String = "2026-12-24",
        baseSec: Int = 60,
        childWideSec: Int = 0,
    ) = UsageDelta(
        id = id, childId = "c1", deviceId = "dev", dayKey = day, seq = 1,
        pkg = "com.example", windowStartMs = 0, windowEndMs = 60_000,
        requestedSec = 60, baseSec = baseSec, childDeviceSec = 0,
        deviceCommonSec = 0, childWideSec = childWideSec,
    )

    @Test
    fun remoteDeltaDeductsParentPoolsOnce() {
        val before = wallet().child("c1")!!
        val (after, applied) = wallet().withRemoteUsage(listOf(delta()), RewardLedger())
        assertEquals(1, applied)
        val child = after.child("c1")!!
        assertEquals(before.baseRemainingSec - 60, child.baseRemainingSec)
        assertEquals(before.usedTodaySec + 60, child.usedTodaySec)
        // Same delta again is a no-op (idempotent by id).
        val (again, appliedAgain) = after.withRemoteUsage(listOf(delta()), RewardLedger())
        assertEquals(0, appliedAgain)
        assertEquals(after, again)
    }

    @Test
    fun ledgerPartIsNotDeductedFromStaticBonusTwice() {
        val before = wallet().child("c1")!!.copy(childWideBonusSec = 600)
        val state = wallet().copy(
            children = listOf(before),
        )
        // 60s draw from the ledger only (SPEND 1분 = 60s).
        val ledger = RewardLedger().credit(
            "s1", "c1", 10, 100, 10, 10, 0, false, 1L, "2026-12-24",
        ).ledger.spend(
            "spend-2026-12-24-usage-dev-1", "c1", 1, 2L, "2026-12-24",
        ).ledger
        val (after, applied) = state.withRemoteUsage(
            listOf(delta(baseSec = 0, childWideSec = 60)), ledger,
        )
        assertEquals(1, applied)
        val child = after.child("c1")!!
        // The ledger part left the static bonus untouched.
        assertEquals(600, child.childWideBonusSec)
        assertEquals(before.usedTodaySec + 60, child.usedTodaySec)
    }

    @Test
    fun implausibleDeltaIsRejectedAndNotConsumed() {
        // baseSec > requestedSec, and parts summing over requestedSec.
        val tooBig = delta(id = "bad1").copy(baseSec = 61)
        val overSum = delta(id = "bad2", baseSec = 40, childWideSec = 40)
        val badSeq = delta(id = "bad3").copy(seq = 0)
        val (after, applied) = wallet().withRemoteUsage(
            listOf(tooBig, overSum, badSeq), RewardLedger(),
        )
        assertEquals(0, applied)
        assertEquals(wallet().deltas.size, after.deltas.size)
        assertEquals(wallet().child("c1")!!.baseRemainingSec, after.child("c1")!!.baseRemainingSec)
    }

    @Test
    fun futureDayDeltaIsHeldWithoutConsumingId() {
        val future = delta(id = "future", day = "2026-12-25")
        val (after, applied) = wallet().withRemoteUsage(listOf(future), RewardLedger())
        assertEquals(0, applied)
        assertTrue(after.deltas.none { it.id == "future" })
        assertEquals(wallet().child("c1")!!.baseRemainingSec, after.child("c1")!!.baseRemainingSec)
    }

    @Test
    fun deviceCommonTimeNeverReducesUsedTodayBelowZero() {
        val before = wallet().child("c1")!!
        val devOpen = delta(id = "dev", baseSec = 0).copy(deviceCommonSec = 60)
        val state = wallet().copy(devices = listOf(DeviceWallet("dev", bonusRemainingSec = 600)))
        val (after, applied) = state.withRemoteUsage(listOf(devOpen), RewardLedger())
        assertEquals(1, applied)
        assertEquals(before.usedTodaySec, after.child("c1")!!.usedTodaySec)
        assertEquals(540, after.device("dev")!!.bonusRemainingSec)
    }

    @Test
    fun oldDayDeltaIsRecordedWithoutTouchingTodaysPools() {
        val before = wallet().child("c1")!!
        val (after, applied) = wallet().withRemoteUsage(
            listOf(delta(id = "old", day = "2026-12-23")), RewardLedger(),
        )
        assertEquals(1, applied)
        val child = after.child("c1")!!
        assertEquals(before.baseRemainingSec, child.baseRemainingSec)
        assertEquals(before.usedTodaySec, child.usedTodaySec)
        assertEquals(1, after.deltas.count { it.id == "old" })
    }
}
