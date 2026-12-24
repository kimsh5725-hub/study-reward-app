package com.kimsh5725.studyreward.guard

import android.content.Context
import com.kimsh5725.studyreward.domain.DailySettlement
import com.kimsh5725.studyreward.domain.FamilyAdminState
import com.kimsh5725.studyreward.domain.RewardDayKey
import com.kimsh5725.studyreward.domain.RewardLedger
import com.kimsh5725.studyreward.domain.TimeWalletState
import com.kimsh5725.studyreward.domain.UsageConfig
import com.kimsh5725.studyreward.domain.UsageDelta

/**
 * Shared local store for the time wallet, used by both MainActivity
 * (display, penalty) and [LockGuardService] (1-minute metering).
 * Same SharedPreferences file/keys MainActivity already uses for the
 * family admin state and reward ledger, so there is one source.
 */
object UsageMeter {
    private const val PREFS = "parent_settings"
    private const val KEY_FAMILY_ADMIN = "family_admin_v1"
    private const val KEY_REWARD_LEDGER = "reward_ledger_v1"
    private const val KEY_TIME_WALLET = "time_wallet_v1"

    val config = UsageConfig()

    data class Snapshot(
        val family: FamilyAdminState,
        val wallet: TimeWalletState,
        val ledger: RewardLedger,
        val dayKey: String,
        /** 06:00 settlements that ran while loading this snapshot. */
        val settlements: List<DailySettlement.SettlementEvent> = emptyList(),
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Load + run the 06:00 settlement/refill if the reward day moved
     * on. Wallet and ledger are saved in one edit so a process death
     * mid-settlement cannot persist one side without the other; an
     * actual settlement commits synchronously.
     */
    @Synchronized
    fun snapshot(context: Context, nowMs: Long = System.currentTimeMillis()): Snapshot {
        val prefs = prefs(context)
        val family = FamilyAdminState.deserialize(prefs.getString(KEY_FAMILY_ADMIN, null))
        val ledger = RewardLedger.deserialize(prefs.getString(KEY_REWARD_LEDGER, null))
        val storedWallet = TimeWalletState.deserialize(
            prefs.getString(KEY_TIME_WALLET, null),
        )
        val requestedDayKey = RewardDayKey.of(nowMs)
        val settled = DailySettlement.settleDay(
            family = family,
            wallet = storedWallet,
            ledger = ledger,
            newDayKey = requestedDayKey,
            weekdayIndex = RewardDayKey.weekdayIndex(nowMs),
            nowMs = nowMs,
        )
        // #13 P1-9: if the clock was rolled back, keep the ACTIVE child's
        // wallet day as the effective day so draws/usage are not labelled
        // with a past day and no refill re-runs. (Only that child's day:
        // a sibling's future day must not pollute this snapshot — Gemini
        // review LOW.)
        val activeChildId = ActiveProfileResolver.resolve(context)?.childId
        val effectiveDayKey = activeChildId
            ?.let { settled.wallet.child(it)?.dayKey }
            ?.takeIf { it > requestedDayKey }
            ?: requestedDayKey
        // v0.10.39 P0: parent penalties sync in as PENALTY ledger
        // entries; deduct each once from this device's wallet too.
        // Running it here means every wallet reader (guard tick,
        // child home, sync merge) converges without a special path.
        val (wallet, penaltiesApplied) =
            settled.wallet.withRemotePenalties(settled.ledger.entries)
        // 1s guard poll (v0.10.39): do not rewrite prefs when
        // nothing changed.
        if (wallet != storedWallet || settled.ledger != ledger) {
            val editor = prefs.edit()
                .putString(KEY_TIME_WALLET, wallet.serialize())
                .putString(KEY_REWARD_LEDGER, settled.ledger.serialize())
            if (settled.events.isEmpty() && penaltiesApplied == 0) {
                editor.apply()
            } else {
                editor.commit()
            }
        }
        return Snapshot(family, wallet, settled.ledger, effectiveDayKey, settled.events)
    }

    /**
     * Parent bonus grant (P07): unified bonus pool + family history,
     * saved together. The 06:00 carryover rule applies to it like any
     * other bonus time (the grant dialog says so).
     */
    @Synchronized
    fun grantBonus(
        context: Context,
        childId: String,
        minutes: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val snap = snapshot(context, nowMs)
        // #18 P2-18: an old binding / another device's childId must not
        // crash the listener with TimeWallet's "unknown child".
        if (snap.family.child(childId) == null || snap.wallet.child(childId) == null) {
            com.kimsh5725.studyreward.diag.DiagLog.init(context)
            com.kimsh5725.studyreward.diag.DiagLog.log(
                "bonus_unknown_child", role = "child", code = "UNKNOWN_CHILD",
            )
            return false
        }
        val wallet = snap.wallet.grantBonus(childId, minutes)
        val family = snap.family.recordHistory(
            childId = childId,
            summary = "보너스 ${minutes}분 지급",
            updatedBy = snap.family.parentName,
            nowMs = nowMs,
        )
        prefs(context).edit()
            .putString(KEY_TIME_WALLET, wallet.serialize())
            .putString(KEY_FAMILY_ADMIN, family.serialize())
            .apply()
        // Bonus time can release a lock that was derived from 0 seconds (#1 P0-1).
        LockReconciler.reconcile(context, nowMs)
        return true
    }

    private fun save(context: Context, wallet: TimeWalletState, ledger: RewardLedger) {
        prefs(context).edit()
            .putString(KEY_TIME_WALLET, wallet.serialize())
            .putString(KEY_REWARD_LEDGER, ledger.serialize())
            .apply()
    }

    fun deviceCommonUsable(snapshot: Snapshot, childId: String, deviceId: String): Boolean {
        val managed = snapshot.family.devices.firstOrNull { it.id == deviceId }
        val walletDevice = snapshot.wallet.device(deviceId)
        val shared = (managed?.childIds?.size ?: 0) >= 2
        return shared || (walletDevice?.bonusAutoDrawForPersonal ?: true)
    }

    /**
     * Child/parent total: the child's own time only (base + unified
     * bonus + leftover). Device temporary-open time is separate and
     * never added in.
     */
    fun remainingTotalSec(
        snapshot: Snapshot,
        childId: String,
        deviceId: String,
    ): Int = snapshot.wallet.personalRemainingSec(
        childId = childId,
        rewardBalanceMinutes = snapshot.ledger.balanceMinutes(childId),
    )

    /**
     * Personal remaining as the child should see it right now:
     * wallet total minus the sub-minute metering remainder already
     * used but not yet charged as a 60s delta (device-open pool is
     * spent first, so it absorbs the remainder before personal
     * time does). This is what makes deduction visible per second
     * without creating a sync delta every second (v0.10.39).
     */
    fun displayRemainingSec(
        snapshot: Snapshot,
        childId: String,
        deviceId: String,
        meterRemainderSec: Int,
    ): Int {
        val personal = remainingTotalSec(snapshot, childId, deviceId)
        val deviceOpen = deviceOpenRemainingSec(snapshot, deviceId)
        val personalRemainder = (meterRemainderSec - deviceOpen).coerceAtLeast(0)
        return (personal - personalRemainder).coerceAtLeast(0)
    }

    /** Device temporary-open seconds left; 0 means "show nothing". */
    fun deviceOpenRemainingSec(snapshot: Snapshot, deviceId: String): Int =
        snapshot.wallet.deviceOpenRemainingSec(deviceId)

    /**
     * Charge one metering delta for restricted-app use.
     * Returns remaining total seconds, or null when there is no
     * active profile to charge.
     */
    @Synchronized
    fun drawDelta(
        context: Context,
        pkg: String,
        windowStartMs: Long,
        windowEndMs: Long,
        seconds: Int = config.deltaSec,
        chargeDayKey: String? = null,
    ): Int? {
        // #4 P0-4: resolve through the paired binding, never fail open
        // just because the active profile cache is missing.
        val profile = ActiveProfileResolver.resolve(context) ?: return null
        val childId = profile.childId
        val deviceId = profile.deviceId
        // Reset-boundary flush charges the previous reward day: load
        // the wallet as of that day so the 06:00 refill has not yet
        // replaced yesterday's base pool.
        val snap = if (chargeDayKey == null) {
            snapshot(context, windowEndMs)
        } else {
            val prefs = prefs(context)
            val family = FamilyAdminState.deserialize(prefs.getString(KEY_FAMILY_ADMIN, null))
            val wallet = TimeWalletState.deserialize(prefs.getString(KEY_TIME_WALLET, null))
            if (wallet.child(childId)?.dayKey == chargeDayKey) {
                Snapshot(
                    family = family,
                    wallet = wallet,
                    ledger = RewardLedger.deserialize(prefs.getString(KEY_REWARD_LEDGER, null)),
                    dayKey = chargeDayKey,
                )
            } else {
                // Refill already ran; charge today rather than
                // mislabeling a deduction from the new base pool.
                snapshot(context, windowEndMs)
            }
        }
        if (snap.wallet.child(childId) == null) return null
        val result = snap.wallet.draw(
            childId = childId,
            deviceId = deviceId,
            deviceCommonUsable = deviceCommonUsable(snap, childId, deviceId),
            seconds = seconds,
            pkg = pkg,
            windowStartMs = windowStartMs,
            windowEndMs = windowEndMs,
            dayKey = snap.dayKey,
            ledger = snap.ledger,
            config = config,
        )
        save(context, result.wallet, result.ledger)
        return result.remainingTotalSec
    }

    /**
     * Apply usage deltas downloaded from Firestore by delta id (#5 P1-1).
     * The child device owns the real draw; the parent copies the same
     * consumption so its remaining time / 오늘 사용 match. Ledger SPEND
     * entries already reduce the ledger balance via ledger merge, so
     * only the static-style pools (base / device / carried / static
     * child-wide bonus) are deducted here. Deltas from an older reward
     * day are recorded for idempotency without touching today's pools.
     */
    @Synchronized
    fun applyRemoteDeltas(context: Context, remote: List<UsageDelta>): Int {
        if (remote.isEmpty()) return 0
        val snap = snapshot(context)
        val (wallet, applied) = snap.wallet.withRemoteUsage(remote, snap.ledger)
        if (applied > 0) save(context, wallet, snap.ledger)
        return applied
    }

    data class PenaltyOutcome(val todayMinutes: Int, val carryoverMinutes: Int)

    /** D02: base-time penalty + PENALTY audit entry, applied once. */
    @Synchronized
    fun applyPenalty(
        context: Context,
        childId: String,
        minutes: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): PenaltyOutcome {
        val snap = snapshot(context, nowMs)
        val penaltyId = "penalty-$childId-$nowMs"
        val penalty = snap.wallet.applyPenalty(childId, minutes)
        val ledger = snap.ledger.penalty(
            penaltyId = penaltyId,
            childId = childId,
            minutes = minutes,
            createdAtMs = nowMs,
            dayKey = snap.dayKey,
        ).ledger
        // Mark locally so the synced-back entry never deducts twice
        // here; other devices apply it once via withRemotePenalties.
        save(context, penalty.wallet.markPenaltyApplied(penaltyId), ledger)
        return PenaltyOutcome(penalty.todaySec / 60, penalty.carryoverSec / 60)
    }
}
