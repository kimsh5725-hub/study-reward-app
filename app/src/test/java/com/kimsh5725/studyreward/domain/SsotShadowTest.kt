package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SsotShadowTest {

    private fun delta(
        id: String,
        childId: String = "child-1",
        dayKey: String = "2027-01-01",
        baseSec: Int = 60,
        deviceCommonSec: Int = 0,
    ) = UsageDelta(
        id = id,
        childId = childId,
        deviceId = "tablet",
        dayKey = dayKey,
        seq = id.hashCode().toLong().coerceIn(1L, 1_000_000L),
        pkg = "com.example.app",
        windowStartMs = 0L,
        windowEndMs = 60_000L,
        requestedSec = baseSec + deviceCommonSec,
        baseSec = baseSec,
        childDeviceSec = 0,
        deviceCommonSec = deviceCommonSec,
        childWideSec = 0,
    )

    private fun wallet(
        usedTodaySec: Int,
        deltas: List<UsageDelta>,
    ) = TimeWalletState(
        children = listOf(
            ChildWallet(
                childId = "child-1",
                dayKey = "2027-01-01",
                baseRemainingSec = 3_600,
                baseGrantedSec = 3_600,
                usedTodaySec = usedTodaySec,
            ),
        ),
        deltas = deltas,
    )

    @Test
    fun derivedUsedSumsTodayDeltasExcludingDeviceOpen() {
        val checks = SsotShadow.check(
            wallet(
                usedTodaySec = 120,
                deltas = listOf(
                    delta("usage-tablet-1", baseSec = 60),
                    // Device-open seconds are not the child's usage.
                    delta(
                        "usage-tablet-2",
                        baseSec = 30,
                        deviceCommonSec = 30,
                    ),
                    delta("usage-tablet-3", baseSec = 30),
                    // Other day / other child never count.
                    delta(
                        "usage-tablet-4",
                        dayKey = "2026-12-31",
                        baseSec = 60,
                    ),
                    delta(
                        "usage-phone-1",
                        childId = "child-2",
                        baseSec = 60,
                    ),
                ),
            ),
            RewardLedger(),
        )
        assertEquals(1, checks.size)
        assertEquals(120, checks[0].derivedUsedSec)
        assertEquals(3, checks[0].deltaCount)
        assertTrue(checks[0].matches)
    }

    @Test
    fun diffIsDerivedMinusLegacy() {
        val checks = SsotShadow.check(
            wallet(
                usedTodaySec = 300,
                deltas = listOf(delta("usage-tablet-1", baseSec = 60)),
            ),
            RewardLedger(),
        )
        assertEquals(-240, checks[0].usedDiffSec)
        assertFalse(checks[0].matches)
    }

    @Test
    fun implausibleDeltasAreExcluded() {
        val bad = delta("usage-tablet-9", baseSec = 60)
            .copy(requestedSec = 10)
        val checks = SsotShadow.check(
            wallet(usedTodaySec = 0, deltas = listOf(bad)),
            RewardLedger(),
        )
        assertEquals(0, checks[0].derivedUsedSec)
        assertEquals(0, checks[0].deltaCount)
    }

    @Test
    fun signatureChangesWithValues() {
        val a = SsotShadow.check(
            wallet(60, listOf(delta("usage-tablet-1"))),
            RewardLedger(),
        )
        val b = SsotShadow.check(
            wallet(120, listOf(delta("usage-tablet-1"))),
            RewardLedger(),
        )
        assertTrue(SsotShadow.signature(a) != SsotShadow.signature(b))
        assertEquals(
            SsotShadow.signature(a),
            SsotShadow.signature(
                SsotShadow.check(
                    wallet(60, listOf(delta("usage-tablet-1"))),
                    RewardLedger(),
                ),
            ),
        )
    }

    @Test
    fun reconcileDeductsExcessDerivedUsageFromPools() {
        // Deltas say 180s used, counter/pools only counted 60s:
        // the extra 120s comes off base first (waterfall).
        val start = wallet(
            usedTodaySec = 60,
            deltas = listOf(
                delta("usage-tablet-1"),
                delta("usage-tablet-2"),
                delta("usage-tablet-3"),
            ),
        )
        val reconciled = SsotShadow.reconcile(start)
        val child = reconciled.child("child-1")!!
        assertEquals(180, child.usedTodaySec)
        assertEquals(3_600 - 120, child.baseRemainingSec)
        // Idempotent: second reconcile changes nothing.
        assertEquals(reconciled, SsotShadow.reconcile(reconciled))
        // Display/lock remaining reflects the derived value.
        assertEquals(
            3_600 - 120,
            reconciled.personalRemainingSec("child-1", 0),
        )
    }

    @Test
    fun missingDeltasKeepLegacyValueAndPools() {
        // Counter ahead of deltas (trimmed/not downloaded): never
        // invent remaining time by switching to the smaller value.
        val start = wallet(
            usedTodaySec = 300,
            deltas = listOf(delta("usage-tablet-1")),
        )
        val reconciled = SsotShadow.reconcile(start)
        assertEquals(start, reconciled)
        val check = SsotShadow.check(start, RewardLedger())[0]
        assertEquals(300, check.effectiveUsedSec)
        assertEquals(0, check.excessUsedSec)
        assertEquals(240, check.missingUsedSec)
    }

    @Test
    fun breakdownSubtractsExcessBeforeReconcile() {
        // Even an unreconciled wallet must not display/unlock the
        // phantom 120s (stage 2 display + stage 3 lock read here).
        val start = wallet(
            usedTodaySec = 60,
            deltas = listOf(
                delta("usage-tablet-1"),
                delta("usage-tablet-2"),
                delta("usage-tablet-3"),
            ),
        )
        assertEquals(
            3_600 - 120,
            start.childTimeBreakdown("child-1", 0).totalSec,
        )
        assertEquals(
            3_600 - 120,
            start.usableRemainingSec(
                "child-1", "tablet", 0, deviceCommonUsable = true,
            ),
        )
    }

    @Test
    fun excessSpillsPastBaseIntoBonusAndCarried() {
        val start = TimeWalletState(
            children = listOf(
                ChildWallet(
                    childId = "child-1",
                    dayKey = "2027-01-01",
                    baseRemainingSec = 60,
                    baseGrantedSec = 3_600,
                    childWideBonusSec = 60,
                    carriedRemainingSec = 60,
                    usedTodaySec = 0,
                ),
            ),
            deltas = listOf(
                delta("usage-tablet-1"),
                delta("usage-tablet-2"),
                delta("usage-tablet-3"),
            ),
        )
        val child = SsotShadow.reconcile(start).child("child-1")!!
        assertEquals(0, child.baseRemainingSec)
        assertEquals(0, child.childWideBonusSec)
        assertEquals(0, child.carriedRemainingSec)
        assertEquals(180, child.usedTodaySec)
    }
}
