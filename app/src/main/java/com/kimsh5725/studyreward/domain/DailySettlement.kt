package com.kimsh5725.studyreward.domain

/**
 * 06:00 settlement wiring (SCREEN_PLAN §6.1, 2026-12-23): connects
 * [Carryover.settle] to the real wallet + reward ledger, which until
 * now never ran — carried time could only ever be spent, never earned.
 *
 * Rules (plan D1, option A):
 *  - Today's pool = base remaining + child-device bonus + unified
 *    bonus (static pool + reward-ledger balance). Device
 *    temporary-open time is not the child's, so it is excluded and
 *    left untouched; the existing carried balance is never re-halved.
 *  - Condition met (a session submitted to the end yesterday, plus the
 *    optional score threshold): carried += floor(todayMinutes * ratio).
 *  - Condition missed or carryover off: today's pool expires, carried
 *    is unchanged.
 *  - Either way today's pool is emptied: static bonus pools go to 0
 *    and the ledger balance is offset with an idempotent SPEND entry
 *    (`settle-{childId}-{fromDayKey}`), so the same minutes cannot be
 *    carried again tomorrow.
 *  - One-time migration: the first settlement for a pre-feature wallet
 *    moves the existing bonus + ledger balance 100% into carried time
 *    (no sudden loss); base time still expires. From the next day the
 *    ratio rule applies.
 *  - Then [TimeWalletState.ensureDay] grants today's full base
 *    time; penalties never carry over (#181).
 *
 * Idempotent: a child already on [newDayKey] is untouched, and days
 * skipped while the app was closed settle once, against the last
 * active day, never repeatedly.
 */
object DailySettlement {

    data class SettlementEvent(
        val childId: String,
        val fromDayKey: String,
        val toDayKey: String,
        /** Today's pool before it expired (seconds). */
        val todayRemainingSec: Int,
        /** Seconds added to carried time by this settlement. */
        val carriedAddedSec: Int,
        val conditionMet: Boolean,
        /** True for the one-time 100% legacy-balance migration. */
        val migrated: Boolean,
    )

    data class Result(
        val wallet: TimeWalletState,
        val ledger: RewardLedger,
        val events: List<SettlementEvent>,
    )

    /** Sessions submitted to the end on [dayKey] (practice included). */
    fun completedSessions(
        ledger: RewardLedger,
        childId: String,
        dayKey: String,
    ): List<CompletedSession> = ledger.entries
        .filter {
            it.childId == childId && it.dayKey == dayKey &&
                it.kind == RewardEntryKind.CREDIT && it.totalQuestions > 0
        }
        .map { CompletedSession(it.score.coerceIn(0, 100)) }

    /** Today's pool that the 06:00 rule applies to (seconds). */
    fun todayPoolSec(child: ChildWallet, ledgerBalanceMinutes: Int): Int =
        child.baseRemainingSec.coerceAtLeast(0) +
            child.childDeviceBonusSec.coerceAtLeast(0) +
            child.childWideBonusSec.coerceAtLeast(0) +
            ledgerBalanceMinutes.coerceAtLeast(0) * 60

    fun settleDay(
        family: FamilyAdminState,
        wallet: TimeWalletState,
        ledger: RewardLedger,
        newDayKey: String,
        weekdayIndex: Int,
        nowMs: Long,
    ): Result {
        // SSOT (#15): yesterday's excess derived usage comes off
        // the pools before the carryover pool is measured, so
        // phantom seconds are never carried into today.
        var currentWallet = SsotShadow.reconcile(wallet)
        var currentLedger = ledger
        val events = mutableListOf<SettlementEvent>()
        for (managed in family.children) {
            val child = currentWallet.child(managed.id) ?: continue
            // #13 P1-9: settlement only moves FORWARD. A device clock
            // set back (newDayKey < child.dayKey) must not re-settle or
            // re-grant base time; moving forward again later sees the
            // same dayKey and is a no-op too.
            if (newDayKey <= child.dayKey) continue
            val fromDayKey = child.dayKey
            val ledgerBalanceMin = currentLedger.balanceMinutes(managed.id)
                .coerceAtLeast(0)
            val todaySec = todayPoolSec(child, ledgerBalanceMin)
            val bonusSec = child.childDeviceBonusSec.coerceAtLeast(0) +
                child.childWideBonusSec.coerceAtLeast(0) +
                ledgerBalanceMin * 60
            val config = managed.carryoverConfig
            val sessions = completedSessions(currentLedger, managed.id, fromDayKey)
            val conditionMet = Carryover.conditionMet(config, sessions)
            val migrated = !child.settlementMigrated
            val addedSec = when {
                migrated -> bonusSec
                conditionMet -> {
                    val buckets = CarryoverBuckets(
                        carriedMinutes = child.carriedRemainingSec
                            .coerceAtLeast(0) / 60,
                        todayRemainingMinutes = todaySec / 60,
                    )
                    Carryover.plannedCarryMinutes(config, buckets) * 60
                }
                else -> 0
            }
            if (ledgerBalanceMin > 0) {
                currentLedger = currentLedger.spend(
                    spendId = "settle-${managed.id}-$fromDayKey",
                    childId = managed.id,
                    minutes = ledgerBalanceMin,
                    createdAtMs = nowMs,
                    dayKey = fromDayKey,
                ).ledger
            }
            currentWallet = currentWallet.copy(
                children = currentWallet.children.map {
                    if (it.childId == managed.id) {
                        it.copy(
                            childWideBonusSec = 0,
                            childDeviceBonusSec = 0,
                            carriedRemainingSec = it.carriedRemainingSec
                                .coerceAtLeast(0) + addedSec,
                            settlementMigrated = true,
                        )
                    } else {
                        it
                    }
                },
            )
            events += SettlementEvent(
                childId = managed.id,
                fromDayKey = fromDayKey,
                toDayKey = newDayKey,
                todayRemainingSec = todaySec,
                carriedAddedSec = addedSec,
                conditionMet = conditionMet,
                migrated = migrated,
            )
        }
        val settled = currentWallet.ensureDay(family, newDayKey, weekdayIndex)
        return Result(settled, currentLedger, events)
    }
}