package com.kimsh5725.studyreward.guard

import android.content.Context
import com.kimsh5725.studyreward.domain.DailySettlement
import com.kimsh5725.studyreward.domain.FamilyAdminState
import com.kimsh5725.studyreward.domain.RewardDayKey
import com.kimsh5725.studyreward.domain.RewardEntry
import com.kimsh5725.studyreward.domain.RewardLedger
import com.kimsh5725.studyreward.domain.SsotShadow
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

    // Snapshot cache (2026-12-30 safety patch): the 1s guard tick,
    // home tick, reconcile and notification refresh each called
    // snapshot(), re-parsing family+ledger+wallet JSON every time
    // on the main thread. Raw prefs strings are the cache key:
    // unchanged strings + same reward day = same snapshot, since
    // settlement/penalty side effects only run on change.
    private var cachedRaw: Triple<String?, String?, String?>? = null
    private var cachedDayKey: String? = null
    private var cachedSnapshot: Snapshot? = null

    // SSOT derivation (#15): last logged signature + time, so
    // the diagnostic line is written on change (or every 5 minutes
    // as a heartbeat), never on every snapshot tick. In-memory
    // only; a process restart logs once more, which is harmless.
    private var lastShadowSignature: String? = null
    private var lastShadowLogMs: Long = 0L

    /**
     * Load + run the 06:00 settlement/refill if the reward day moved
     * on. Wallet and ledger are saved in one edit so a process death
     * mid-settlement cannot persist one side without the other; an
     * actual settlement commits synchronously.
     */
    @Synchronized
    fun snapshot(context: Context, nowMs: Long = System.currentTimeMillis()): Snapshot {
        val prefs = prefs(context)
        val rawFamily = prefs.getString(KEY_FAMILY_ADMIN, null)
        val rawLedger = prefs.getString(KEY_REWARD_LEDGER, null)
        val rawWallet = prefs.getString(KEY_TIME_WALLET, null)
        val raw = Triple(rawFamily, rawLedger, rawWallet)
        val requestedDay = RewardDayKey.of(nowMs)
        cachedSnapshot?.let { cached ->
            if (cachedRaw == raw && cachedDayKey == requestedDay) {
                return cached.copy(settlements = emptyList())
            }
        }
        val family = FamilyAdminState.deserialize(rawFamily)
        val ledger = RewardLedger.deserialize(rawLedger)
        val storedWallet = TimeWalletState.deserialize(rawWallet)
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
        val (penalizedWallet, penaltiesApplied) =
            settled.wallet.withRemotePenalties(settled.ledger.entries)
        // SSOT stages 2-3 (#15): fold excess delta-derived usage
        // into the pools in this single load path, so every reader
        // (child home display, parent fallback, lock guard) uses
        // the derived value. Missing deltas keep the legacy value
        // (see SsotShadow); remaining time never grows here.
        val wallet = SsotShadow.reconcile(penalizedWallet)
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
        val result = Snapshot(
            family, wallet, settled.ledger, effectiveDayKey, settled.events,
        )
        // Cache against the post-write raw values so the next 1s
        // tick hits instead of re-parsing what we just wrote.
        cachedRaw = Triple(
            prefs.getString(KEY_FAMILY_ADMIN, null),
            prefs.getString(KEY_REWARD_LEDGER, null),
            prefs.getString(KEY_TIME_WALLET, null),
        )
        cachedDayKey = requestedDay
        cachedSnapshot = result
        logSsotDerived(context, penalizedWallet, settled.ledger, nowMs)
        return result
    }

    /**
     * SSOT stages 2-3 (#15): log how the delta-derived used time
     * compared with the legacy counter before reconcile folded
     * any excess into the pools. MATCH = derived authoritative,
     * EXCESS_APPLIED = derived was ahead and remaining shrank,
     * MISSING_FALLBACK = deltas behind, legacy kept. This must
     * never throw into a snapshot caller.
     */
    private fun logSsotDerived(
        context: Context,
        wallet: TimeWalletState,
        ledger: RewardLedger,
        nowMs: Long,
    ) {
        try {
            val checks = SsotShadow.check(wallet, ledger)
            if (checks.isEmpty()) return
            val signature = SsotShadow.signature(checks)
            if (signature == lastShadowSignature &&
                nowMs - lastShadowLogMs < 5 * 60_000L
            ) {
                return
            }
            lastShadowSignature = signature
            lastShadowLogMs = nowMs
            com.kimsh5725.studyreward.diag.DiagLog.init(context)
            for (check in checks) {
                com.kimsh5725.studyreward.diag.DiagLog.log(
                    "ssot_derived",
                    code = when {
                        check.matches -> "MATCH"
                        check.excessUsedSec > 0 -> "EXCESS_APPLIED"
                        else -> "MISSING_FALLBACK"
                    },
                    count = check.deltaCount,
                    minutes = check.ledgerBalanceMin,
                    derivedSec = check.derivedUsedSec,
                    legacySec = check.legacyUsedSec,
                    diffSec = check.usedDiffSec,
                )
            }
        } catch (ignored: Exception) {
            // Diagnostics only: a log failure changes nothing.
        }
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
        actorName: String = "",
        ledgerEntryId: String? = null,
        actorUid: String = "",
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
        // v0.10.48: a request bonus is a ledger CREDIT with a
        // deterministic id (bonus-request-<requestId>), not a
        // wallet-only grant. Parent and child both record the same
        // entry; merge/upload dedupe by sessionId, so it pays once
        // and syncs like a penalty does. Without an id (legacy
        // callers) the old wallet grant stays.
        if (ledgerEntryId != null) {
            val outcome = snap.ledger.credit(
                sessionId = ledgerEntryId,
                childId = childId,
                computedMinutes = minutes,
                score = 0, totalQuestions = 0,
                firstCorrect = 0, retryCorrect = 0,
                practice = false,
                createdAtMs = nowMs,
                dayKey = snap.dayKey,
                actorUid = actorUid,
                actorName = actorName,
            )
            val ledger = outcome.ledger
            val family = snap.family.recordHistory(
                childId = childId,
                summary = "보너스 ${minutes}분 지급",
                updatedBy = actorName.ifBlank { snap.family.parentName },
                nowMs = nowMs,
            )
            prefs(context).edit()
                .putString(KEY_REWARD_LEDGER, ledger.serialize())
                .putString(KEY_FAMILY_ADMIN, family.serialize())
                .apply()
            LockReconciler.reconcile(context, nowMs)
            return true
        }
        val wallet = snap.wallet.grantBonus(childId, minutes)
        val family = snap.family.recordHistory(
            childId = childId,
            summary = "보너스 ${minutes}분 지급",
            // #198: name the granting parent when known.
            updatedBy = actorName.ifBlank { snap.family.parentName },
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

    /**
     * v0.10.48: merge ledger entries pushed by the realtime listener
     * (parent bonus/penalty) outside MainActivity. Returns the
     * entries that were not in the local ledger yet, so the caller
     * can notify exactly once per new entry; re-delivery of a known
     * sessionId is a no-op. The snapshot load applies fresh
     * penalties to the wallet pools (withRemotePenalties), so the
     * remaining time converges to the parent's numbers here.
     */
    @Synchronized
    fun mergeRemoteLedger(
        context: Context,
        remote: List<RewardEntry>,
    ): List<RewardEntry> {
        if (remote.isEmpty()) return emptyList()
        val snap = snapshot(context)
        val known = snap.ledger.entries.map { it.sessionId }.toSet()
        val fresh = remote.filter { it.sessionId !in known }
            .distinctBy { it.sessionId }
        val (merged, changed) = snap.ledger.mergedWith(remote)
        if (changed > 0) {
            prefs(context).edit()
                .putString(KEY_REWARD_LEDGER, merged.serialize())
                .apply()
            // Re-load so fresh penalties deduct from the pools now,
            // not on some later reader.
            snapshot(context)
        }
        return fresh
    }

    /**
     * Parent: adopt the child device's published carried balance
     * (#256). Monotonic per child: an older publish arriving late
     * (listener replay, offline cache) must not roll the balance
     * back over a newer one. Returns true when the wallet changed
     * so the caller can redraw.
     */
    @Synchronized
    fun applyRemoteCarried(
        context: Context,
        childId: String,
        dayKey: String,
        carriedSec: Int,
        updatedAtMs: Long,
    ): Boolean {
        if (childId.isBlank() || dayKey.isBlank() || updatedAtMs <= 0L) {
            return false
        }
        val prefs = prefs(context)
        val adoptedKey = "carried_adopted_ms_$childId"
        if (updatedAtMs <= prefs.getLong(adoptedKey, 0L)) return false
        val snap = snapshot(context)
        if (snap.dayKey != dayKey) return false
        val wallet = snap.wallet.withRemoteCarried(childId, dayKey, carriedSec)
        prefs.edit().putLong(adoptedKey, updatedAtMs).apply()
        if (wallet == snap.wallet) return false
        save(context, wallet, snap.ledger)
        return true
    }

    data class PenaltyOutcome(
        /** Seconds actually deducted (clamped to the total left). */
        val appliedSec: Int,
        /** Child's own total left after the penalty (seconds). */
        val remainingSec: Int,
    )

    /**
     * #181: deduct [requestedSec] from the child's TOTAL time
     * (base + bonus + leftover), clamped at zero with no carry-over
     * to tomorrow. Pass [Int.MAX_VALUE] for "전부 차감해 0분으로".
     * The PENALTY entry records the per-pool breakdown; other
     * devices deduct the same pools once via withRemotePenalties,
     * and the ledger part leaves the balance through the merge.
     */
    @Synchronized
    fun applyPenalty(
        context: Context,
        childId: String,
        requestedSec: Int,
        nowMs: Long = System.currentTimeMillis(),
        actorUid: String = "",
        actorName: String = "",
        remotePools: TimeWalletState.PenaltyBreakdown? = null,
        remoteSnapshotUpdatedAtMs: Long = 0L,
        remotePenaltySec: Int = 0,
    ): PenaltyOutcome {
        val snap = snapshot(context, nowMs)
        if (snap.family.child(childId) == null ||
            (snap.wallet.child(childId) == null && remotePools == null)
        ) {
            return PenaltyOutcome(0, 0)
        }
        val balanceMin = snap.ledger.balanceMinutes(childId)
        val localTotalSec =
            snap.wallet.personalRemainingSec(childId, balanceMin)
        // 2026-12-31: the parent home renders the child device's
        // published pools; when they hold more than this device's
        // drifted local wallet, plan the penalty against them so
        // "시간이 있는데 벌점이 안 돼" cannot recur. A just-granted
        // bonus the snapshot has not caught up with keeps the
        // larger local total authoritative instead.
        // 9: consecutive penalties planned against the same child
        // snapshot must not re-spend pools the previous penalty
        // already took before the child re-published.
        val pendingKey = "pending_penalty_$childId"
        val pendingSnapKey = "pending_penalty_snap_$childId"
        val pendingBaseKey = "pending_penalty_base_$childId"
        val pendingDayKey = "pending_penalty_day_$childId"
        val storedPending = prefs(context).getInt(pendingKey, 0)
        val pendingBase = prefs(context).getInt(pendingBaseKey, 0)
        // A newer snapshot alone does not prove the child applied
        // the penalty (it may be a 60s usage publish); only the
        // snapshot penalty total reaching base+pending does.
        val pendingSec = if (storedPending > 0 &&
            prefs(context).getString(pendingDayKey, null) == snap.dayKey &&
            remotePenaltySec < pendingBase + storedPending
        ) {
            storedPending
        } else {
            0
        }
        val effectiveRemote = remotePools?.minusWaterfall(pendingSec)
        val useRemote = effectiveRemote != null &&
            effectiveRemote.totalSec > localTotalSec
        val totalSec = if (useRemote) {
            effectiveRemote!!.totalSec
        } else {
            localTotalSec
        }
        val appliedSec = minOf(requestedSec.coerceAtLeast(0), totalSec)
        if (appliedSec <= 0) return PenaltyOutcome(0, totalSec)
        val penaltyId = "penalty-$childId-$nowMs"
        val penalty = snap.wallet.applyPenalty(
            childId, appliedSec, balanceMin,
            availableOverride = if (useRemote) effectiveRemote else null,
        )
        val b = penalty.breakdown
        val ledger = snap.ledger.penaltyBreakdown(
            penaltyId = penaltyId,
            childId = childId,
            baseSec = b.baseSec,
            deviceBonusSec = b.deviceBonusSec,
            staticBonusSec = b.staticBonusSec,
            ledgerSec = b.ledgerSec,
            carriedSec = b.carriedSec,
            createdAtMs = nowMs,
            dayKey = snap.dayKey,
            actorUid = actorUid,
            actorName = actorName,
        ).ledger
        // Mark locally so the synced-back entry never deducts twice
        // here; other devices apply it once via withRemotePenalties.
        save(context, penalty.wallet.markPenaltyApplied(penaltyId), ledger)
        if (remoteSnapshotUpdatedAtMs > 0L) {
            prefs(context).edit()
                .putInt(pendingKey, pendingSec + b.totalSec)
                .putInt(
                    pendingBaseKey,
                    if (pendingSec > 0) pendingBase else remotePenaltySec,
                )
                .putString(pendingDayKey, snap.dayKey)
                .putLong(pendingSnapKey, remoteSnapshotUpdatedAtMs)
                .apply()
        }
        // A penalty can take the child to 0: re-derive the lock now.
        LockReconciler.reconcile(context, nowMs)
        return PenaltyOutcome(b.totalSec, penalty.remainingTotalSec)
    }

    /**
     * #197 real delete, local side: drop the child's wallet, usage
     * deltas, ledger entries and family profile/history in one
     * edit, after the server records are gone. Study history lives
     * under its own key and is purged by the caller.
     */
    @Synchronized
    fun purgeChild(context: Context, childId: String) {
        val snap = snapshot(context)
        prefs(context).edit()
            .putString(KEY_TIME_WALLET, snap.wallet.withoutChild(childId).serialize())
            .putString(KEY_REWARD_LEDGER, snap.ledger.withoutChild(childId).serialize())
            .putString(
                KEY_FAMILY_ADMIN,
                snap.family.removeChild(childId).copy(
                    history = snap.family.history.filterNot { it.childId == childId },
                ).serialize(),
            )
            .apply()
    }
}