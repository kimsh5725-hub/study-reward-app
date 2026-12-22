package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
