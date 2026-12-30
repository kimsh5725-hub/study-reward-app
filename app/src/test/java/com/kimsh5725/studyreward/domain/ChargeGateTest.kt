package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChargeGateTest {
    @Before
    fun setUp() = ChargeGate.resetForTest()

    @Test
    fun duplicateTicksCannotChargeSameSecondTwice() {
        assertEquals(1, ChargeGate.chargeableSeconds(10_000L, 1))
        // 30 duplicate ticks inside the same real second.
        repeat(30) {
            assertEquals(0, ChargeGate.chargeableSeconds(10_100L, 1))
        }
        assertEquals(1, ChargeGate.chargeableSeconds(11_000L, 1))
    }

    @Test
    fun backlogCannotFlushInOneBurst() {
        assertEquals(5, ChargeGate.chargeableSeconds(10_000L, 1_500))
        assertEquals(0, ChargeGate.chargeableSeconds(10_500L, 1_495))
        assertEquals(2, ChargeGate.chargeableSeconds(12_000L, 1_495))
    }

    @Test
    fun catchUpAfterGapChargesRealElapsedOnly() {
        assertEquals(1, ChargeGate.chargeableSeconds(10_000L, 1))
        assertEquals(60, ChargeGate.chargeableSeconds(70_000L, 120))
        assertEquals(0, ChargeGate.chargeableSeconds(70_100L, 60))
    }

    @Test
    fun onlyNewestTickGenerationIsCurrent() {
        val first = ChargeGate.claimTick()
        val second = ChargeGate.claimTick()
        assertFalse(ChargeGate.isCurrentTick(first))
        assertTrue(ChargeGate.isCurrentTick(second))
    }
}
