package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailySettlementTest {

    private fun family(config: CarryoverConfig = CarryoverConfig()): FamilyAdminState =
        FamilyAdminState(
            children = listOf(
                ManagedChild(
                    "child-1", "민서", 2, 3, "coral",
                    listOf(25, 25, 25, 25, 40, 60, 60),
                    carryoverConfig = config,
                ),
            ),
            devices = listOf(
                ManagedDevice(
                    "device-tablet", "거실 태블릿", "tablet",
                    listOf("child-1"), bonusRemainingSec = 30 * 60,
                ),
            ),
        )

    private fun wallet(
        baseMin: Int = 10,
        wideMin: Int = 0,
        deviceBonusMin: Int = 0,
        carriedMin: Int = 200,
        migrated: Boolean = true,
        penaltyMin: Int = 0,
    ): TimeWalletState = TimeWalletState(
        children = listOf(
            ChildWallet(
                childId = "child-1",
                dayKey = "2026-12-22",
                baseRemainingSec = baseMin * 60,
                baseGrantedSec = 25 * 60,
                childWideBonusSec = wideMin * 60,
                childDeviceBonusSec = deviceBonusMin * 60,
                carriedRemainingSec = carriedMin * 60,
                carryoverPenaltySec = penaltyMin * 60,
                usedTodaySec = 15 * 60,
                settlementMigrated = migrated,
            ),
        ),
        devices = listOf(DeviceWallet("device-tablet", bonusRemainingSec = 30 * 60)),
    )

    private fun ledgerWithSession(score: Int, creditedMin: Int = 20): RewardLedger =
        RewardLedger().credit(
            sessionId = "s1", childId = "child-1", computedMinutes = creditedMin,
            score = score, totalQuestions = 10, firstCorrect = 8, retryCorrect = 1,
            practice = false, createdAtMs = 1_000L, dayKey = "2026-12-22",
        ).ledger

    private fun settle(
        family: FamilyAdminState = family(),
        wallet: TimeWalletState = wallet(),
        ledger: RewardLedger = ledgerWithSession(90),
        newDay: String = "2026-12-23",
    ) = DailySettlement.settleDay(
        family, wallet, ledger, newDay, weekdayIndex = 2, nowMs = 2_000L,
    )

    @Test
    fun conditionMetAddsRatioOfTodayPoolToCarried() {
        // Today pool: base 10 + ledger 20 = 30분, 50% -> +15분.
        // Carried 200 -> 215 (never re-halved).
        val result = settle()
        val child = result.wallet.child("child-1")!!
        assertEquals(215 * 60, child.carriedRemainingSec)
        assertEquals(25 * 60, child.baseRemainingSec) // today's grant
        assertEquals(0, child.childWideBonusSec)
        assertEquals(0, result.ledger.balanceMinutes("child-1"))
        assertEquals(1, result.events.size)
        assertTrue(result.events[0].conditionMet)
        assertEquals(15 * 60, result.events[0].carriedAddedSec)
    }

    @Test
    fun conditionMissedKeepsCarriedAndExpiresTodayPool() {
        val result = settle(ledger = RewardLedger())
        val child = result.wallet.child("child-1")!!
        assertEquals(200 * 60, child.carriedRemainingSec)
        assertEquals(25 * 60, child.baseRemainingSec)
        assertEquals(0, result.events[0].carriedAddedSec)
    }

    @Test
    fun scoreConditionUsesBestSessionOfTheDay() {
        val low = ledgerWithSession(50)
        val withHigh = low.credit(
            sessionId = "s2", childId = "child-1", computedMinutes = 0,
            score = 85, totalQuestions = 10, firstCorrect = 8, retryCorrect = 0,
            practice = true, createdAtMs = 1_500L, dayKey = "2026-12-22",
        ).ledger
        val result = settle(
            family = family(CarryoverConfig(minScorePercent = 80)),
            ledger = withHigh,
        )
        assertTrue(result.events[0].conditionMet)
        val missed = settle(
            family = family(CarryoverConfig(minScorePercent = 80)),
            ledger = low,
        )
        assertEquals(200 * 60, missed.wallet.child("child-1")!!.carriedRemainingSec)
    }

    @Test
    fun carryoverOffExpiresPoolWithoutAdding() {
        val result = settle(family = family(CarryoverConfig(enabled = false)))
        val child = result.wallet.child("child-1")!!
        assertEquals(200 * 60, child.carriedRemainingSec)
        assertEquals(0, result.ledger.balanceMinutes("child-1"))
    }

    @Test
    fun sameDayRecallIsIdempotent() {
        val first = settle()
        val second = DailySettlement.settleDay(
            family(), first.wallet, first.ledger,
            "2026-12-23", weekdayIndex = 2, nowMs = 3_000L,
        )
        assertTrue(second.events.isEmpty())
        assertEquals(
            first.wallet.child("child-1")!!.carriedRemainingSec,
            second.wallet.child("child-1")!!.carriedRemainingSec,
        )
        assertEquals(first.ledger.entries.size, second.ledger.entries.size)
    }

    @Test
    fun skippedDaysSettleOnceAgainstLastActiveDay() {
        val result = settle(newDay = "2026-12-26")
        assertEquals(1, result.events.size)
        assertEquals("2026-12-22", result.events[0].fromDayKey)
        assertEquals(215 * 60, result.wallet.child("child-1")!!.carriedRemainingSec)
    }

    @Test
    fun legacyCarryoverPenaltyDoesNotComeOffNewGrant() {
        // #181: penalties never carry over; a legacy stacked
        // balance is extinguished and the full grant lands.
        val result = settle(wallet = wallet(penaltyMin = 10))
        val child = result.wallet.child("child-1")!!
        assertEquals(25 * 60, child.baseRemainingSec)
        assertEquals(0, child.carryoverPenaltySec)
    }

    @Test
    fun firstSettlementMigratesLegacyBonusAt100Percent() {
        // Legacy bonus: static 10 + child-device 5 + ledger 20 = 35분
        // moves whole; base 10 expires; carried 200 -> 235.
        val result = settle(
            wallet = wallet(wideMin = 10, deviceBonusMin = 5, migrated = false),
            ledger = ledgerWithSession(10),
        )
        val child = result.wallet.child("child-1")!!
        assertEquals(235 * 60, child.carriedRemainingSec)
        assertTrue(child.settlementMigrated)
        assertTrue(result.events[0].migrated)
        assertEquals(0, result.ledger.balanceMinutes("child-1"))
    }

    @Test
    fun deviceTemporaryOpenTimeIsUntouched() {
        val result = settle()
        assertEquals(
            30 * 60,
            result.wallet.device("device-tablet")!!.bonusRemainingSec,
        )
    }

    @Test
    fun settlementSpendIsIdempotentByDay() {
        val first = settle()
        val spends = first.ledger.entries.filter {
            it.sessionId == "settle-child-1-2026-12-22"
        }
        assertEquals(1, spends.size)
        assertEquals(20, spends[0].creditedMinutes)
    }
}
