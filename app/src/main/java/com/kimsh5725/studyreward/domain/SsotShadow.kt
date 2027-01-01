package com.kimsh5725.studyreward.domain

/**
 * SSOT derivation for today's used time (#15, stages 2-3).
 *
 * Stage 1 (v0.10.199) only logged the difference between the
 * delta-derived used seconds and the wallet's legacy counter.
 * From v0.10.209 the derived value is authoritative for both the
 * home display (stage 2) and the lock decision (stage 3), through
 * [reconcile] in the single wallet load path
 * (UsageMeter.snapshot) plus the excess adjustment in
 * [TimeWalletState.childTimeBreakdown], so even a wallet that has
 * not been reconciled yet never shows or unlocks phantom time.
 *
 * Safety rule (monotonic, never grants time):
 *  - derived >= legacy: deltas exist that the legacy counter (and
 *    therefore the pools) never counted. The excess is deducted
 *    from the pools in waterfall order and the counter is raised
 *    to the derived value. Remaining time can only shrink.
 *  - derived < legacy: deltas are missing locally (trimmed past
 *    [UsageConfig.maxDeltasKept], not yet downloaded under quota,
 *    or the counter was adopted from a child snapshot). The
 *    legacy value stays authoritative for that child until the
 *    deltas catch up; switching to the smaller derived value
 *    would invent remaining time and could unlock the device.
 *    The next 06:00 refill is the opening baseline that resets
 *    both sides to zero for the new reward day, so a standing
 *    missing-delta diff cannot leak into tomorrow.
 *
 * Device temporary-open seconds are not the child's usage and are
 * excluded from the derivation, matching the draw path.
 */
object SsotShadow {

    data class ChildCheck(
        val childId: String,
        val dayKey: String,
        /** Sum of today's deltas, device-open seconds excluded. */
        val derivedUsedSec: Int,
        /** Wallet-maintained counter (legacy path). */
        val legacyUsedSec: Int,
        val ledgerBalanceMin: Int,
        val ledgerCount: Int,
        val deltaCount: Int,
    ) {
        val usedDiffSec: Int get() = derivedUsedSec - legacyUsedSec
        val matches: Boolean get() = usedDiffSec == 0

        /** Used seconds display/lock must use (stage 2-3). */
        val effectiveUsedSec: Int
            get() = maxOf(derivedUsedSec, legacyUsedSec)

        /** Derived usage the pools have not deducted yet. */
        val excessUsedSec: Int
            get() = (derivedUsedSec - legacyUsedSec).coerceAtLeast(0)

        /** Legacy usage with no local delta behind it (fallback). */
        val missingUsedSec: Int
            get() = (legacyUsedSec - derivedUsedSec).coerceAtLeast(0)
    }

    /** Delta-derived used seconds for one child today. */
    fun derivedUsedSec(wallet: TimeWalletState, child: ChildWallet): Int =
        wallet.deltas
            .filter { delta ->
                delta.childId == child.childId &&
                    delta.dayKey == child.dayKey &&
                    delta.isPlausible()
            }
            .sumOf { delta ->
                (delta.appliedSec - delta.deviceCommonSec)
                    .coerceAtLeast(0)
            }

    /**
     * Excess derived usage for [childId] that the pools have not
     * deducted yet; 0 when the deltas are behind the counter.
     */
    fun excessUsedSec(wallet: TimeWalletState, childId: String): Int {
        val child = wallet.child(childId) ?: return 0
        return (derivedUsedSec(wallet, child) -
            child.usedTodaySec.coerceAtLeast(0)).coerceAtLeast(0)
    }

    fun check(
        wallet: TimeWalletState,
        ledger: RewardLedger,
    ): List<ChildCheck> = wallet.children.map { child ->
        val todayDeltas = wallet.deltas.filter { delta ->
            delta.childId == child.childId &&
                delta.dayKey == child.dayKey &&
                delta.isPlausible()
        }
        ChildCheck(
            childId = child.childId,
            dayKey = child.dayKey,
            derivedUsedSec = todayDeltas.sumOf { delta ->
                (delta.appliedSec - delta.deviceCommonSec)
                    .coerceAtLeast(0)
            },
            legacyUsedSec = child.usedTodaySec.coerceAtLeast(0),
            ledgerBalanceMin = ledger.balanceMinutes(child.childId),
            ledgerCount = ledger.entries.count {
                it.childId == child.childId
            },
            deltaCount = todayDeltas.size,
        )
    }

    /**
     * Fold excess derived usage into the pools (waterfall order:
     * base -> child-device bonus -> static child-wide bonus ->
     * carried) and raise the counter to the derived value.
     * Idempotent: after reconciling, derived == legacy, so a
     * second call returns the same state. Children whose deltas
     * are behind the counter are left untouched (fallback above).
     * The reward-ledger pool is not deducted here: a delta that
     * drew from it already reduced the balance through its SPEND
     * entry, so deducting it again would double-count.
     */
    fun reconcile(wallet: TimeWalletState): TimeWalletState {
        var changed = false
        val children = wallet.children.map { child ->
            val excess = excessUsedSec(wallet, child.childId)
            if (excess <= 0) {
                child
            } else {
                changed = true
                var owed = excess
                fun take(poolSec: Int): Int {
                    val used = minOf(poolSec.coerceAtLeast(0), owed)
                    owed -= used
                    return poolSec.coerceAtLeast(0) - used
                }
                val base = take(child.baseRemainingSec)
                val device = take(child.childDeviceBonusSec)
                val static = take(child.childWideBonusSec)
                val carried = take(child.carriedRemainingSec)
                child.copy(
                    baseRemainingSec = base,
                    childDeviceBonusSec = device,
                    childWideBonusSec = static,
                    carriedRemainingSec = carried,
                    usedTodaySec = child.usedTodaySec
                        .coerceAtLeast(0) + excess,
                )
            }
        }
        return if (changed) wallet.copy(children = children) else wallet
    }

    /** Stable signature so callers log on change, not every tick. */
    fun signature(checks: List<ChildCheck>): String =
        checks.joinToString(";") { check ->
            listOf(
                check.childId,
                check.dayKey,
                check.derivedUsedSec,
                check.legacyUsedSec,
                check.ledgerBalanceMin,
                check.ledgerCount,
                check.deltaCount,
            ).joinToString(":")
        }
}
