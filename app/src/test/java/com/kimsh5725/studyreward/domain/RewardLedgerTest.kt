package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RewardLedgerTest {

    private fun credit(
        ledger: RewardLedger,
        sessionId: String = "s1",
        childId: String = "child-1",
        minutes: Int = 15,
        practice: Boolean = false,
        dayKey: String = "2026-12-23",
        config: RewardLedgerConfig = RewardLedgerConfig(),
    ) = ledger.credit(
        sessionId = sessionId, childId = childId, computedMinutes = minutes,
        score = 80, totalQuestions = 10, firstCorrect = 7, retryCorrect = 1,
        practice = practice, createdAtMs = 1_000L, dayKey = dayKey, config = config,
    )

    @Test
    fun creditAddsToChildBalanceOnly() {
        val result = credit(RewardLedger())
        assertTrue(result is RewardLedger.CreditResult.Credited)
        assertEquals(15, result.ledger.balanceMinutes("child-1"))
        assertEquals(0, result.ledger.balanceMinutes("child-2"))
    }

    @Test
    fun sameSessionNeverCreditsTwice() {
        val first = credit(RewardLedger())
        val second = credit(first.ledger)
        assertTrue(second is RewardLedger.CreditResult.Duplicate)
        assertEquals(15, second.ledger.balanceMinutes("child-1"))
        assertEquals(1, second.ledger.entries.size)
    }

    @Test
    fun practiceIsRecordedButCreditsNothing() {
        val result = credit(RewardLedger(), minutes = 0, practice = true)
        assertEquals(0, result.ledger.balanceMinutes("child-1"))
        assertEquals(1, result.ledger.entries.size)
        assertTrue(result.entry.practice)
    }

    @Test
    fun dailyCapLimitsCreditWithoutChangingStructure() {
        val config = RewardLedgerConfig(dailyCapMinutes = 20)
        val first = credit(RewardLedger(), sessionId = "s1", minutes = 15, config = config)
        val second = credit(first.ledger, sessionId = "s2", minutes = 15, config = config)
        assertEquals(5, second.entry.creditedMinutes)
        assertEquals(15, second.entry.computedMinutes)
        assertEquals(20, second.ledger.balanceMinutes("child-1"))
        val nextDay = credit(second.ledger, sessionId = "s3", minutes = 15, dayKey = "2026-12-24", config = config)
        assertEquals(15, nextDay.entry.creditedMinutes)
    }

    @Test
    fun serializeRoundTripAndCorruptLinesSkipped() {
        val ledger = credit(RewardLedger()).ledger
        val restored = RewardLedger.deserialize(ledger.serialize() + "\nbroken|line\n" + ledger.serialize())
        assertEquals(1, restored.entries.size)
        assertEquals(15, restored.balanceMinutes("child-1"))
        assertEquals(0, RewardLedger.deserialize(null).entries.size)
        assertEquals(0, RewardLedger.deserialize("").entries.size)
    }
}
