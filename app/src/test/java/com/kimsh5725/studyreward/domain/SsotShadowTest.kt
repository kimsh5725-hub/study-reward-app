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
}
