package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AllowanceLedgerTest {

    private val ledger = AllowanceLedger().accrue(500).accrue(300)

    @Test
    fun balanceAccumulatesAndZeroAccrualIsNotRecorded() {
        assertEquals(800, ledger.balanceWon)
        assertEquals(2, ledger.entries.size)
        assertEquals(ledger, ledger.accrue(0))
    }

    @Test
    fun settlementNeedsBothConfirmations() {
        assertNull(ledger.settle(parentConfirmed = true, childConfirmed = false))
        assertNull(ledger.settle(parentConfirmed = false, childConfirmed = true))
        assertNull(ledger.settle(parentConfirmed = false, childConfirmed = false))
        assertEquals(800, ledger.balanceWon)
    }

    @Test
    fun mutualSettlementResetsBalanceButKeepsHistory() {
        val settled = ledger.settle(parentConfirmed = true, childConfirmed = true)!!
        assertEquals(0, settled.balanceWon)
        // Accruals and the settlement all remain in the record.
        assertEquals(3, settled.entries.size)
        assertEquals(AllowanceLedger.Entry.Settlement(800), settled.entries.last())
        // New accruals after settlement start from zero.
        assertEquals(200, settled.accrue(200).balanceWon)
        // Nothing left to settle twice.
        assertNull(settled.settle(parentConfirmed = true, childConfirmed = true))
    }

    @Test
    fun payoutSnapshotDeductionKeepsLaterAccrual() {
        // 7,000원 요청 후 2,000원 추가 적립 -> 정산해도 2,000원 남음.
        assertEquals(2_000, AllowancePayout.balanceWon(9_000, 7_000))
        assertEquals(0, AllowancePayout.balanceWon(7_000, 7_000))
        assertEquals(0, AllowancePayout.balanceWon(5_000, 7_000))
        assertEquals(12_000, AllowancePayout.settledWon(listOf(7_000, 5_000, 0, -1)))
    }

    @Test
    fun payoutRequestNeeds5000AndNoPending() {
        assertFalse(AllowancePayout.canRequest(4_999, hasPending = false))
        assertTrue(AllowancePayout.canRequest(5_000, hasPending = false))
        assertFalse(AllowancePayout.canRequest(9_000, hasPending = true))
    }
}
