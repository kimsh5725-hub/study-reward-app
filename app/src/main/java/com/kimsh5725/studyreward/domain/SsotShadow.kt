package com.kimsh5725.studyreward.domain

/**
 * SSOT stage 1 (shadow, #15): derive today's used seconds from the
 * append-only usage deltas alone and compare with the wallet's
 * locally maintained [ChildWallet.usedTodaySec]. Nothing here feeds
 * display, lock or settlement decisions — the result only goes to
 * the diagnostic log (DiagLog "ssot_shadow"), so a diff can be
 * observed on real devices before stage 2 switches any read path
 * to derived values.
 *
 * What a diff means:
 *  - derived < legacy: deltas are missing locally (trimmed past
 *    [UsageConfig.maxDeltasKept], not yet synced in, or the wallet
 *    value was adopted from a published snapshot).
 *  - derived > legacy: deltas arrived that the wallet counter
 *    never counted (clamp / reset / double-apply guard).
 * Either way the legacy value stays authoritative in stage 1.
 * Pre-cutover families may show a standing diff from legacy drift;
 * the opening baseline entry (docs/ssot-design.md) is what turns
 * "diff != 0" into a regression signal, so stage 1 logs the raw
 * numbers instead of judging them.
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
