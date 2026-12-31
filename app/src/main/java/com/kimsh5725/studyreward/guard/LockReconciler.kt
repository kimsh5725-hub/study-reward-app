package com.kimsh5725.studyreward.guard

import android.content.Context
import android.content.Intent
import com.kimsh5725.studyreward.diag.DiagLog
import com.kimsh5725.studyreward.domain.LockRule
import com.kimsh5725.studyreward.sync.FamilyAuth

/**
 * Single source of truth for the soft-lock state (#1 P0-1, #4 P0-4).
 *
 * The stored boolean in [GuardState] is only a derived cache. Every
 * path that can add or remove time calls [reconcile]: usage draw,
 * bonus grant (parent request / direct ledger merge), quiz and
 * challenge rewards, the 06:00 boundary, service start/resume and each
 * guard tick. [LockActivity] only displays the lock; it never engages
 * it on entry.
 *
 * Not a paired child device (parent phone, pre-pairing): the guard is
 * not engaged here; any stale lock flag is cleared instead.
 *
 * Paired child device without a resolvable child profile: fail-closed
 * lock (REASON_NO_PROFILE), never silently off (#4 P0-4).
 */
object LockReconciler {

    const val ACTION_LOCK_STATE_CHANGED =
        "com.kimsh5725.studyreward.action.LOCK_STATE_CHANGED"
    const val EXTRA_LOCKED = "locked"

    @Synchronized
    fun reconcile(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (GuardState.lockDisabled(context)) {
            // Lock switched off (offline parent-PIN emergency
            // release, or the parent's per-device toggle in
            // 기기관리): lock stays off, even on fail-closed paths,
            // until a parent turns it back on.
            applyDecision(
                context,
                LockRule.Decision(
                    locked = false, usableRemainingSec = 0,
                    hasProfile = true, reason = LockRule.REASON_TIME,
                ),
                nowMs,
            )
            return false
        }
        if (FamilyAuth.pairedDeviceId(context) == null) {
            // Not a paired child device: never engage the guard here.
            val stale = GuardState.isLocked(context)
            if (stale) {
                applyDecision(
                    context,
                    LockRule.Decision(
                        locked = false, usableRemainingSec = 0, hasProfile = false,
                        reason = LockRule.REASON_TIME,
                    ),
                    nowMs,
                )
            }
            return false
        }
        val profile = ActiveProfileResolver.resolve(context)
        if (profile == null) {
            val decision = LockRule.decide(
                usableRemainingSec = 0,
                hasProfile = false,
                parentUnlockActive = false,
            )
            applyDecision(context, decision, nowMs)
            return true
        }
        val childId = profile.childId
        val deviceId = profile.deviceId
        val snap = UsageMeter.snapshot(context, nowMs)
        val walletChild = snap.wallet.child(childId)
        if (walletChild == null) {
            val decision = LockRule.decide(0, hasProfile = false)
            applyDecision(context, decision, nowMs)
            return true
        }
        val usable = snap.wallet.usableRemainingSec(
            childId = childId,
            deviceId = deviceId,
            rewardBalanceMinutes = snap.ledger.balanceMinutes(childId),
            deviceCommonUsable = UsageMeter.deviceCommonUsable(
                snap, childId, deviceId,
            ),
        )
        val graceUntil = GuardState.parentUnlockUntil(context)
        val parentUnlock = graceUntil > nowMs
        if (graceUntil > 0L && !parentUnlock) GuardState.clearParentUnlockUntil(context)
        val decision = LockRule.decide(
            usableRemainingSec = usable,
            hasProfile = true,
            parentUnlockActive = parentUnlock,
        )
        applyDecision(context, decision, nowMs)
        return decision.locked
    }

    private fun applyDecision(
        context: Context,
        decision: LockRule.Decision,
        nowMs: Long,
    ) {
        val previouslyLocked = GuardState.isLocked(context)
        if (previouslyLocked == decision.locked) {
            // Keep the reason fresh even when the flag did not flip.
            if (decision.locked) {
                val current = GuardState.lockReason(context)
                if (current != decision.reason) GuardState.setLockReason(context, decision.reason)
            }
            return
        }
        GuardState.setLocked(context, decision.locked)
        if (decision.locked) {
            GuardState.setLockReason(context, decision.reason)
        } else {
            GuardState.clearLockReason(context)
        }
        DiagLog.init(context)
        DiagLog.log(
            if (decision.locked) "lock_on" else "lock_off",
            role = "child",
        )
        context.sendBroadcast(
            Intent(ACTION_LOCK_STATE_CHANGED)
                .setPackage(context.packageName)
                .putExtra(EXTRA_LOCKED, decision.locked),
        )
        // Keep the ongoing notification's number / 잠금 중 wording in step.
        runCatching { RemainingTimeNotification.refresh(context) }
    }
}
