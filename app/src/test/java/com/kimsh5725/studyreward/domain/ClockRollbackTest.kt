package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockRollbackTest {

    private fun family() = FamilyAdminState(
        children = listOf(
            ManagedChild("c1", "아이", 2, 3, "coral", listOf(60, 60, 60, 60, 90, 120, 120)),
        ),
    )

    private fun wallet(day: String = "2026-12-24") = TimeWalletState(
        children = listOf(
            ChildWallet(
                childId = "c1", dayKey = day, baseRemainingSec = 20 * 60,
                baseGrantedSec = 60 * 60, usedTodaySec = 40 * 60,
                settlementMigrated = true,
            ),
        ),
    )

    @Test
    fun rollbackDoesNotSettleOrGrantBaseAgain() {
        val result = DailySettlement.settleDay(
            family = family(),
            wallet = wallet("2026-12-24"),
            ledger = RewardLedger(),
            newDayKey = "2026-12-23",
            weekdayIndex = 2,
            nowMs = 1L,
        )
        assertTrue(result.events.isEmpty())
        val child = result.wallet.child("c1")!!
        assertEquals("2026-12-24", child.dayKey)
        assertEquals(20 * 60, child.baseRemainingSec)
        // Returning to the same day is also a no-op.
        val again = DailySettlement.settleDay(
            family = family(), wallet = result.wallet, ledger = RewardLedger(),
            newDayKey = "2026-12-24", weekdayIndex = 3, nowMs = 2L,
        )
        assertTrue(again.events.isEmpty())
        assertEquals(20 * 60, again.wallet.child("c1")!!.baseRemainingSec)
    }

    @Test
    fun ensureDayIgnoresPastDay() {
        val after = wallet("2026-12-24").ensureDay(family(), "2026-12-23", weekdayIndex = 2)
        val child = after.child("c1")!!
        assertEquals("2026-12-24", child.dayKey)
        assertEquals(20 * 60, child.baseRemainingSec)
    }
}
