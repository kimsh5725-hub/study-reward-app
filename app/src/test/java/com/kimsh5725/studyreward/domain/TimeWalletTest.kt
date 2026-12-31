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
    fun drawSpendsDeviceOpenFirstThenBaseThenBonus() {
        val wallet = seeded(
            family(baseMin = 1, childWideSec = 60, childDeviceSec = 60, deviceBonusSec = 60),
        )
        val result = wallet.draw(
            childId = "child-1", deviceId = "device-1", deviceCommonUsable = true,
            seconds = 180, pkg = "com.example.game",
            windowStartMs = 0, windowEndMs = 180_000,
            dayKey = "2026-12-23", ledger = RewardLedger(),
        )
        assertEquals(60, result.delta.deviceCommonSec)
        assertEquals(60, result.delta.baseSec)
        assertEquals(60, result.delta.childDeviceSec)
        assertEquals(0, result.delta.childWideSec)
        assertEquals(60, result.remainingTotalSec)
        assertEquals(60, result.remainingPersonalSec)
        assertEquals(0, result.remainingDeviceOpenSec)
        // Device-open seconds are not the child's usage.
        assertEquals(120, result.wallet.child("child-1")!!.usedTodaySec)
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
    fun penaltyDeductsTotalTimeAndNeverCarriesOver() {
        // #181: base 20 + bonus 15 (device 5 + static 10) + ledger
        // 10 + carried 5 = 50분 total; a 30분 penalty walks the
        // waterfall and tomorrow's grant is untouched.
        val f = family(baseMin = 20, childWideSec = 600, childDeviceSec = 300)
        val wallet = seeded(f).let {
            it.copy(
                children = it.children.map { c ->
                    c.copy(carriedRemainingSec = 300)
                },
            )
        }
        val penalty = wallet.applyPenalty(
            "child-1", seconds = 30 * 60, ledgerBalanceMinutes = 10,
        )
        assertEquals(20 * 60, penalty.breakdown.baseSec)
        assertEquals(5 * 60, penalty.breakdown.deviceBonusSec)
        assertEquals(5 * 60, penalty.breakdown.staticBonusSec)
        assertEquals(0, penalty.breakdown.ledgerSec)
        assertEquals(0, penalty.breakdown.carriedSec)
        assertEquals(20 * 60, penalty.remainingTotalSec)
        val nextDay = penalty.wallet.ensureDay(f, "2026-12-24", weekdayIndex = 3)
        val child = nextDay.child("child-1")!!
        assertEquals(20 * 60, child.baseRemainingSec)
        assertEquals(0, child.carryoverPenaltySec)
        assertEquals(0, child.usedTodaySec)
    }

    @Test
    fun penaltyAllDeductReachesExactlyZeroIncludingLedger() {
        // 전부 차감: base 0, bonus is all ledger balance 15분 plus
        // 30초 carried — the total must land on exactly 0.
        val f = family(baseMin = 0)
        val wallet = seeded(f).let {
            it.copy(
                children = it.children.map { c ->
                    c.copy(carriedRemainingSec = 30)
                },
            )
        }
        val total = wallet.personalRemainingSec("child-1", 15)
        val penalty = wallet.applyPenalty(
            "child-1", seconds = total, ledgerBalanceMinutes = 15,
        )
        assertEquals(15 * 60, penalty.breakdown.ledgerSec)
        assertEquals(30, penalty.breakdown.carriedSec)
        assertEquals(0, penalty.remainingTotalSec)
        // Excess penalty clamps at zero; nothing carries over.
        val excess = wallet.applyPenalty(
            "child-1", seconds = 999 * 60, ledgerBalanceMinutes = 15,
        )
        assertEquals(total, excess.breakdown.totalSec)
        assertEquals(0, excess.remainingTotalSec)
        assertEquals(
            0, excess.wallet.child("child-1")!!.carryoverPenaltySec,
        )
    }

    @Test
    fun penaltyLedgerSubMinuteChangeReturnsToStaticPool() {
        // Ledger 10분, penalty eats 90초 of it: 2 whole minutes are
        // spent and 30초 change lands back in the static pool.
        val wallet = seeded(family(baseMin = 0))
        val penalty = wallet.applyPenalty(
            "child-1", seconds = 90, ledgerBalanceMinutes = 10,
        )
        assertEquals(90, penalty.breakdown.ledgerSec)
        assertEquals(2, penalty.breakdown.ledgerMinutes)
        assertEquals(30, penalty.breakdown.changeSec)
        assertEquals(
            30, penalty.wallet.child("child-1")!!.childWideBonusSec,
        )
        assertEquals(10 * 60 - 90, penalty.remainingTotalSec)
    }

    @Test
    fun penaltyPlansAgainstRemotePoolsWhenLocalWalletDrifted() {
        // 2026-12-31: parent home showed the child's 1시간 5분 but
        // the local parent wallet was empty, so the penalty dialog
        // refused. Planning against the published pools must work
        // even with no local child entry at all.
        val remote = TimeWalletState.PenaltyBreakdown(
            baseSec = 600, deviceBonusSec = 0, staticBonusSec = 600,
            ledgerSec = 1_800, carriedSec = 900,
        )
        val empty = TimeWalletState()
        val penalty = empty.applyPenalty(
            "child-1", seconds = 45 * 60, ledgerBalanceMinutes = 0,
            availableOverride = remote,
        )
        assertEquals(600, penalty.breakdown.baseSec)
        assertEquals(600, penalty.breakdown.staticBonusSec)
        assertEquals(1_500, penalty.breakdown.ledgerSec)
        assertEquals(0, penalty.breakdown.carriedSec)
        assertEquals(20 * 60, penalty.remainingTotalSec)
        // 전부 차감 against the remote pools reaches exactly zero.
        val all = empty.applyPenalty(
            "child-1", seconds = Int.MAX_VALUE, ledgerBalanceMinutes = 0,
            availableOverride = remote,
        )
        assertEquals(remote.totalSec, all.breakdown.totalSec)
        assertEquals(0, all.remainingTotalSec)
    }

    @Test
    fun remotePenaltyBreakdownAppliesExactPoolsOnce() {
        // Parent: base 10 + static 10 + ledger 10, penalty 25분
        // (base 10, static 10, ledger 5). Child wallet mirrors it;
        // the ledger part leaves via the entry itself, so the
        // wallet apply must not deduct it again.
        val ledger = RewardLedger()
            .credit(
                sessionId = "s1", childId = "child-1",
                computedMinutes = 10, score = 100, totalQuestions = 10,
                firstCorrect = 10, retryCorrect = 0, practice = false,
                createdAtMs = 500, dayKey = "2026-12-23",
            ).ledger
            .penaltyBreakdown(
                penaltyId = "penalty-child-1-1000", childId = "child-1",
                baseSec = 600, deviceBonusSec = 0, staticBonusSec = 600,
                ledgerSec = 300, carriedSec = 0,
                createdAtMs = 1000, dayKey = "2026-12-23",
            ).ledger
        assertEquals(5, ledger.balanceMinutes("child-1"))
        assertEquals(25 * 60, ledger.penaltySecOn("child-1", "2026-12-23"))
        val wallet = seeded(family(baseMin = 10, childWideSec = 600))
        val (applied, count) = wallet.withRemotePenalties(ledger.entries)
        assertEquals(1, count)
        val child = applied.child("child-1")!!
        assertEquals(0, child.baseRemainingSec)
        assertEquals(0, child.childWideBonusSec)
        assertEquals(
            5 * 60,
            applied.personalRemainingSec(
                "child-1", ledger.balanceMinutes("child-1"),
            ),
        )
        val (again, recount) = applied.withRemotePenalties(ledger.entries)
        assertEquals(0, recount)
        assertEquals(child, again.child("child-1"))
        // Breakdown survives persistence on both stores.
        val restoredLedger = RewardLedger.deserialize(ledger.serialize())
        assertEquals(5, restoredLedger.balanceMinutes("child-1"))
        assertEquals(
            25 * 60, restoredLedger.penaltySecOn("child-1", "2026-12-23"),
        )
    }

    @Test
    fun remotePenaltyShortfallCarriesToNextPool() {
        // v0.10.48: the child already spent the base pool the
        // penalty was recorded against; the shortfall must carry
        // into the static bonus pool instead of evaporating.
        val wallet = seeded(family(baseMin = 0, childWideSec = 600))
        val applied = wallet.withPenaltyBreakdown(
            "child-1",
            TimeWalletState.PenaltyBreakdown(baseSec = 600),
        )
        val child = applied.child("child-1")!!
        assertEquals(0, child.baseRemainingSec)
        assertEquals(0, child.childWideBonusSec)
    }

    @Test
    fun remotePenaltyAppliesOnceByEntryId() {
        // Parent phone deducted locally; child wallet receives the
        // PENALTY entry via ledger sync and must deduct exactly once.
        val ledger = RewardLedger().penalty(
            penaltyId = "penalty-child-1-1000", childId = "child-1",
            minutes = 20, createdAtMs = 1000, dayKey = "2026-12-23",
        ).ledger
        val wallet = seeded(family(baseMin = 60))
        val (applied, count) = wallet.withRemotePenalties(ledger.entries)
        assertEquals(1, count)
        assertEquals(40 * 60, applied.child("child-1")!!.baseRemainingSec)
        val (again, recount) = applied.withRemotePenalties(ledger.entries)
        assertEquals(0, recount)
        assertEquals(40 * 60, again.child("child-1")!!.baseRemainingSec)
        // Applied ids survive persistence.
        val restored = TimeWalletState.deserialize(applied.serialize())
        assertEquals(applied.appliedPenaltyIds, restored.appliedPenaltyIds)
        val (_, afterRestore) = restored.withRemotePenalties(ledger.entries)
        assertEquals(0, afterRestore)
    }

    @Test
    fun localPenaltyMarkPreventsSyncDoubleDeduct() {
        val ledger = RewardLedger().penalty(
            penaltyId = "penalty-child-1-2000", childId = "child-1",
            minutes = 20, createdAtMs = 2000, dayKey = "2026-12-23",
        ).ledger
        val wallet = seeded(family(baseMin = 60))
            .applyPenalty("child-1", seconds = 20 * 60, ledgerBalanceMinutes = 0)
            .wallet
            .markPenaltyApplied("penalty-child-1-2000")
        val (after, count) = wallet.withRemotePenalties(ledger.entries)
        assertEquals(0, count)
        assertEquals(40 * 60, after.child("child-1")!!.baseRemainingSec)
    }

    @Test
    fun staleRemotePenaltyDoesNotEatTodayBase() {
        val ledger = RewardLedger().penalty(
            penaltyId = "penalty-child-1-3000", childId = "child-1",
            minutes = 20, createdAtMs = 3000, dayKey = "2026-12-20",
        ).ledger
        val wallet = seeded(family(baseMin = 60))
        val (after, count) = wallet.withRemotePenalties(ledger.entries)
        assertEquals(1, count)
        assertEquals(60 * 60, after.child("child-1")!!.baseRemainingSec)
    }

    @Test
    fun yesterdayPenaltySyncedAfterRefillDoesNotEatToday() {
        // #181: issued on the previous reward day, delivered only
        // after today's 06:00 refill (child device was offline).
        // It is marked applied so it never replays, but today's
        // base is untouched — penalties do not carry over.
        val ledger = RewardLedger().penalty(
            penaltyId = "penalty-child-1-4000", childId = "child-1",
            minutes = 20, createdAtMs = 4000, dayKey = "2026-12-22",
        ).ledger
        val wallet = seeded(family(baseMin = 60))
        val (after, count) = wallet.withRemotePenalties(ledger.entries)
        assertEquals(1, count)
        assertEquals(60 * 60, after.child("child-1")!!.baseRemainingSec)
        val (_, recount) = after.withRemotePenalties(ledger.entries)
        assertEquals(0, recount)
    }

    @Test
    fun legacyCarryoverPenaltyIsExtinguished() {
        // #181 user decision: an already-stacked carry-over (30분 in
        // the report) is wiped, same-day and at the next refill;
        // the grant is never reduced by it.
        val f = family(baseMin = 10)
        val wallet = seeded(f).let {
            it.copy(
                children = it.children.map { c ->
                    c.copy(carryoverPenaltySec = 30 * 60)
                },
            )
        }
        val sameDay = wallet.ensureDay(f, "2026-12-23", weekdayIndex = 2)
        assertEquals(0, sameDay.child("child-1")!!.carryoverPenaltySec)
        assertEquals(10 * 60, sameDay.child("child-1")!!.baseRemainingSec)
        val nextDay = wallet.ensureDay(f, "2026-12-24", weekdayIndex = 3)
        val child = nextDay.child("child-1")!!
        assertEquals(10 * 60, child.baseRemainingSec)
        assertEquals(0, child.carryoverPenaltySec)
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

    @Test
    fun deviceOpenPreservesPersonalTimeAndIsNotChildBalance() {
        // Base 25min + bonus 10min, device temporary-open 30min.
        val wallet = seeded(
            family(baseMin = 25, childWideSec = 10 * 60, deviceBonusSec = 30 * 60),
        )
        // Child total excludes the device-open 30min.
        assertEquals(35 * 60, wallet.personalRemainingSec("child-1", 0))
        assertEquals(30 * 60, wallet.deviceOpenRemainingSec("device-1"))
        assertEquals(
            65 * 60,
            wallet.usableRemainingSec("child-1", "device-1", 0, deviceCommonUsable = true),
        )
        val result = wallet.draw(
            "child-1", "device-1", true, 60, "com.example.game",
            0, 60_000, "2026-12-23", RewardLedger(),
        )
        assertEquals(60, result.delta.deviceCommonSec)
        assertEquals(0, result.delta.baseSec)
        assertEquals(35 * 60, result.remainingPersonalSec)
        assertEquals(29 * 60, result.remainingDeviceOpenSec)
        assertEquals(0, result.wallet.child("child-1")!!.usedTodaySec)
    }

    @Test
    fun bonusBreakdownUnifiesGrantRewardAndRandomPools() {
        val wallet = seeded(
            family(baseMin = 25, childWideSec = 10 * 60, childDeviceSec = 5 * 60),
        )
        // Reward-ledger balance (problem/random/parent-request grants)
        // joins the same bonus row instead of a separate balance.
        val breakdown = wallet.childTimeBreakdown("child-1", rewardBalanceMinutes = 7)
        assertEquals(25 * 60, breakdown.baseSec)
        assertEquals(22 * 60, breakdown.bonusSec)
        assertEquals(0, breakdown.carriedSec)
        assertEquals(breakdown.totalSec, wallet.personalRemainingSec("child-1", 7))
    }

    @Test
    fun carriedLeftoverIsDrawnLast() {
        val wallet = seeded(family(baseMin = 1, childWideSec = 60)).let {
            it.copy(
                children = it.children.map { c ->
                    c.copy(carriedRemainingSec = 120)
                },
            )
        }
        val result = wallet.draw(
            "child-1", "device-1", true, 180, "com.example.game",
            0, 180_000, "2026-12-23", RewardLedger(),
        )
        assertEquals(60, result.delta.baseSec)
        assertEquals(60, result.delta.childWideSec)
        assertEquals(60, result.delta.carriedSec)
        assertEquals(60, result.wallet.child("child-1")!!.carriedRemainingSec)
        assertEquals(60, result.remainingPersonalSec)
    }

    @Test
    fun remoteCarriedAdoptionFixesParentSettlementDrift() {
        // #256: parent settled with an inflated carried pool
        // (64분) while the child device holds 32분; adopting the
        // child's published balance for the same day aligns them.
        val wallet = seeded(family(baseMin = 60)).let {
            it.copy(
                children = it.children.map { c ->
                    c.copy(carriedRemainingSec = 64 * 60)
                },
            )
        }
        val adopted = wallet.withRemoteCarried(
            "child-1", "2026-12-23", 32 * 60,
        )
        assertEquals(32 * 60, adopted.child("child-1")!!.carriedRemainingSec)
        // A stale publish for another day never resurrects it.
        val stale = adopted.withRemoteCarried(
            "child-1", "2026-12-22", 64 * 60,
        )
        assertEquals(32 * 60, stale.child("child-1")!!.carriedRemainingSec)
        // Unknown child and negative values are safe.
        assertEquals(
            adopted,
            adopted.withRemoteCarried("nobody", "2026-12-23", 10),
        )
        assertEquals(
            0,
            adopted.withRemoteCarried("child-1", "2026-12-23", -5)
                .child("child-1")!!.carriedRemainingSec,
        )
    }

    @Test
    fun oldSerializedWalletWithoutCarriedPoolStillLoads() {
        val old = "S|2\nC|child-1|2026-12-23|1500|1500|600|0|0|0\n" +
            "D|device-1|1800|1\n" +
            "U|usage-device-1-1|child-1|device-1|2026-12-23|1|com.example.game|0|60000|60|60|0|0|0"
        val restored = TimeWalletState.deserialize(old)
        assertEquals(0, restored.child("child-1")!!.carriedRemainingSec)
        assertEquals(1800, restored.deviceOpenRemainingSec("device-1"))
        assertEquals(60, restored.deltas.single().appliedSec)
    }

    @Test
    fun todayTilesShowGrossReceivedNotRemaining() {
        // 2026-12-29: 기본 60분 지급, 32분 사용, 이월 58분.
        // 타일은 오늘 받은 전체로 고정되고
        // 기본+보너스+이월-벌점 = 남은+사용 이 성립한다.
        val breakdown = TimeWalletState.ChildTimeBreakdown(
            baseSec = 28 * 60, bonusSec = 0, carriedSec = 58 * 60,
            baseGrantedSec = 60 * 60,
        )
        val tiles = breakdown.todayTiles(
            todayBonusMinutes = 0, usedTodaySec = 32 * 60, penaltySec = 0,
        )
        assertEquals(60 * 60, tiles.baseSec)
        assertEquals(0, tiles.bonusSec)
        assertEquals(58 * 60, tiles.carriedSec)
        assertEquals(
            breakdown.totalSec + 32 * 60,
            tiles.baseSec + tiles.bonusSec + tiles.carriedSec -
                tiles.penaltySec,
        )
        // Unknown grant (remote preview) falls back to remaining.
        val fallback = TimeWalletState.ChildTimeBreakdown(27 * 60, 5 * 60, 58 * 60)
            .todayTiles(todayBonusMinutes = 5, usedTodaySec = 32 * 60, penaltySec = 0)
        assertEquals(27 * 60, fallback.baseSec)
        assertEquals(58 * 60, fallback.carriedSec)
    }
    @Test
    fun todayDisplayMinutesUnifyRounding() {
        // 2026-12-29 실측: 기본 60분 지급, 남은 기본 27분 34초,
        // 이월 58분, 사용 32분 26초. 사용 floor 32분, 남은은
        // 전체 118분-32분=86분으로 역산돼 합이 맞는다.
        val display = TimeWalletState.ChildTimeBreakdown(
            baseSec = 27 * 60 + 34, bonusSec = 0, carriedSec = 58 * 60,
            baseGrantedSec = 60 * 60,
        ).todayDisplayMinutes(
            todayBonusMinutes = 0, usedTodaySec = 32 * 60 + 26,
            penaltySec = 0,
        )
        assertEquals(60, display.baseMin)
        assertEquals(0, display.bonusMin)
        assertEquals(58, display.carriedMin)
        assertEquals(0, display.penaltyMin)
        assertEquals(32, display.usedMin)
        assertEquals(86, display.remainingMin)
        assertEquals(
            display.totalMin,
            display.remainingMin + display.usedMin,
        )
        // 경계: 남은 120초·사용 1초여도 표시 합은 타일 합과 같다.
        val edge = TimeWalletState.ChildTimeBreakdown(
            baseSec = 60, bonusSec = 0, carriedSec = 60,
            baseGrantedSec = 60,
        ).todayDisplayMinutes(
            todayBonusMinutes = 0, usedTodaySec = 1, penaltySec = 0,
        )
        assertEquals(edge.totalMin, edge.remainingMin + edge.usedMin)
        // 벌점도 같은 식에 들어간다.
        val penalized = TimeWalletState.ChildTimeBreakdown(
            baseSec = 30 * 60, bonusSec = 0, carriedSec = 30 * 60,
            baseGrantedSec = 60 * 60,
        ).todayDisplayMinutes(
            todayBonusMinutes = 0, usedTodaySec = 25 * 60,
            penaltySec = 5 * 60,
        )
        assertEquals(85, penalized.totalMin)
        assertEquals(25, penalized.usedMin)
        assertEquals(60, penalized.remainingMin)
    }

    @Test
    fun todayDisplayMinutesFallbacksStayTruthful() {
        // 소진 상태는 역산값이 1분이어도 0분으로 보여준다.
        val exhausted = TimeWalletState.ChildTimeBreakdown(
            baseSec = 0, bonusSec = 0, carriedSec = 0,
            baseGrantedSec = 60 * 60,
        ).todayDisplayMinutes(
            todayBonusMinutes = 0, usedTodaySec = 61 * 60 + 1,
            penaltySec = 0,
        )
        assertEquals(0, exhausted.remainingMin)
        // 지급량을 모르는 미리보기는 실제 남은 시간 올림으로.
        val preview = TimeWalletState.ChildTimeBreakdown(
            baseSec = 27 * 60, bonusSec = 5 * 60, carriedSec = 58 * 60,
        ).todayDisplayMinutes(
            todayBonusMinutes = 5, usedTodaySec = 32 * 60,
            penaltySec = 0,
        )
        assertEquals(90, preview.remainingMin)
    }

    @Test
    fun remoteChildSnapshotReconstructsChildTiles() {
        // 2026-12-31 실측: 자녀 기기 남은 시간은 보너스 풀 73분,
        // 사용 197분, 기본 지급 50분, 오늘 보너스 100분이었다.
        // 부모가 자녀 확정 스냅샷으로 다시 계산하면 자녀 화면
        // 타일(기본 50·보너스 100·이월 120)과 남은 73분이 그대로
        // 나와야 한다. 부모 로컬 지갑으로 계산하면 0분으로 갈렸다.
        val display = TimeWalletState.ChildTimeBreakdown(
            baseSec = 0, bonusSec = 73 * 60, carriedSec = 0,
            baseGrantedSec = 50 * 60,
        ).todayDisplayMinutes(
            todayBonusMinutes = 100, usedTodaySec = 197 * 60,
            penaltySec = 0,
        )
        assertEquals(50, display.baseMin)
        assertEquals(100, display.bonusMin)
        assertEquals(120, display.carriedMin)
        assertEquals(197, display.usedMin)
        assertEquals(73, display.remainingMin)
    }
}