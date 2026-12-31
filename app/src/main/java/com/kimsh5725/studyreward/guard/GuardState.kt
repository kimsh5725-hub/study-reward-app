package com.kimsh5725.studyreward.guard

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import com.kimsh5725.studyreward.domain.GuardTrigger
import com.kimsh5725.studyreward.domain.LockEvent
import com.kimsh5725.studyreward.domain.LockEventType
import com.kimsh5725.studyreward.domain.LockLogChain

/**
 * Local guard state + lock-event queue (SharedPreferences).
 *
 * This is the on-device half of DESIGN.md §9.10: events are hash-chained
 * and queued here until the Firebase step uploads them to
 * families/{familyId}/lockLogs. Allowed/expired package sets are written
 * by the parent policy screens (P01/P03, next steps); until then they stay
 * empty, so the watchdog only enforces the lock itself.
 */
object GuardState {
    private const val PREFS = "study_reward_guard"
    private const val KEY_LOCKED = "locked"
    private const val KEY_LOCK_REASON = "lock_reason"
    private const val KEY_PARENT_UNLOCK_UNTIL = "parent_unlock_until_ms"
    private const val KEY_ALLOWED = "allowed_packages"
    private const val KEY_EXPIRED = "expired_packages"
    private const val KEY_LAST_CLICK_PKG = "last_click_pkg"
    private const val KEY_LAST_CLICK_AT = "last_click_at"
    private const val KEY_ESCAPES = "recent_escapes"
    private const val KEY_LOG = "lock_log"
    private const val KEY_LOG_PRUNED_SEQ = "lock_log_pruned_seq"
    private const val KEY_LOG_PRUNED_HASH = "lock_log_pruned_hash"
    private const val KEY_HEARTBEAT_AT = "heartbeat_at"
    private const val KEY_ACTIVE_CHILD = "active_child_id"
    private const val KEY_ACTIVE_DEVICE = "active_device_id"
    private const val KEY_METER_REMAINDER_SEC = "meter_remainder_sec"
    private const val KEY_METER_DAY_KEY = "meter_day_key"
    private const val KEY_HEARTBEAT_INTERVAL_MIN = "heartbeat_interval_min"
    private const val KEY_HEARTBEAT_APPLIED_MIN = "heartbeat_applied_min"
    private const val KEY_HEARTBEAT_APPLIED_AT = "heartbeat_applied_at"
    private const val KEY_APP_POLICY_APPLIED_AT = "app_policy_applied_at_ms"
    private const val KEY_EMERGENCY_DISABLED = "emergency_lock_disabled"
    private const val KEY_REMOTE_LOCK_DISABLED = "remote_lock_disabled"
    private const val KEY_LOCK_ENABLED_APPLIED_AT = "lock_enabled_applied_at_ms"
    private const val MAX_QUEUED_EVENTS = 500

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isLocked(context: Context): Boolean = prefs(context).getBoolean(KEY_LOCKED, false)

    /**
     * Derived cache of [LockReconciler] (#1 P0-1): idempotent so a
     * repeated reconcile never duplicates LOCK_ON/LOCK_OFF events.
     */
    fun setLocked(context: Context, locked: Boolean) {
        if (isLocked(context) == locked) return
        prefs(context).edit().putBoolean(KEY_LOCKED, locked).apply()
        appendEvent(
            context,
            if (locked) LockEventType.LOCK_ON else LockEventType.LOCK_OFF,
        )
    }

    /** Why the lock is up: [com.kimsh5725.studyreward.domain.LockRule.REASON_TIME]
     *  or REASON_NO_PROFILE (fail-closed, #4 P0-4). */
    fun lockReason(context: Context): String? =
        prefs(context).getString(KEY_LOCK_REASON, null)

    fun setLockReason(context: Context, reason: String) {
        prefs(context).edit().putString(KEY_LOCK_REASON, reason).apply()
    }

    fun clearLockReason(context: Context) {
        prefs(context).edit().remove(KEY_LOCK_REASON).apply()
    }

    /** Parent PIN unlock on the lock screen (C05) runs for a short grace window. */
    fun parentUnlockUntil(context: Context): Long =
        prefs(context).getLong(KEY_PARENT_UNLOCK_UNTIL, 0L)

    fun setParentUnlockUntil(context: Context, untilMs: Long) {
        prefs(context).edit().putLong(KEY_PARENT_UNLOCK_UNTIL, untilMs).apply()
    }

    fun clearParentUnlockUntil(context: Context) {
        prefs(context).edit().remove(KEY_PARENT_UNLOCK_UNTIL).apply()
    }

    /**
     * Offline emergency release (2026-12-30 safety patch): a parent
     * PIN on the lock screen turns the lock feature itself off on
     * this device, with no server involved, until a parent turns
     * it back on in 잠금·권한 설정. Metering stops too, so time
     * does not drain while the lock is emergency-disabled.
     */
    fun emergencyDisabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_EMERGENCY_DISABLED, false)

    fun setEmergencyDisabled(context: Context, disabled: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_EMERGENCY_DISABLED, disabled)
            .apply()
    }

    /**
     * Remote per-device lock switch (2026-12-31): the parent flips
     * it in 공통옵션 > 기기관리 and the child applies it here.
     * Separate from [emergencyDisabled] so the two off-switches
     * never clear each other; either one off stops lock + metering
     * while usage records keep accumulating.
     */
    fun remoteLockDisabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_REMOTE_LOCK_DISABLED, false)

    fun setRemoteLockDisabled(context: Context, disabled: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_REMOTE_LOCK_DISABLED, disabled)
            .apply()
    }

    /** Lock is off by either switch (emergency PIN or parent toggle). */
    fun lockDisabled(context: Context): Boolean =
        emergencyDisabled(context) || remoteLockDisabled(context)

    /** Parent lock-switch timestamp last applied on this device. */
    fun lockEnabledAppliedAtMs(context: Context): Long =
        prefs(context).getLong(KEY_LOCK_ENABLED_APPLIED_AT, 0L)

    fun setLockEnabledAppliedAtMs(context: Context, atMs: Long) {
        prefs(context).edit()
            .putLong(KEY_LOCK_ENABLED_APPLIED_AT, atMs)
            .apply()
    }

    fun allowedPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_ALLOWED, emptySet()) ?: emptySet()

    /**
     * Always-allowed system basics, independent of the parent list:
     * default dialer, default SMS app, current input method, and the
     * emergency app. Without these, C05's own phone/message shortcuts
     * would bounce straight back into a re-lock (pickle review HIGH).
     */
    @Volatile
    private var systemAllowedCache: Pair<Long, Set<String>>? = null

    fun systemAllowedPackages(context: Context): Set<String> {
        // Called several times per 1s guard tick; resolving the
        // dialer/SMS/IME/installer each time is main-thread waste.
        val now = System.currentTimeMillis()
        systemAllowedCache?.let { (at, cached) ->
            if (now - at < 60_000L) return cached
        }
        val packages = com.kimsh5725.studyreward.domain.GuardPolicy
            .SAFETY_PACKAGES.toMutableSet()
        try {
            val telecom = context.getSystemService(TelecomManager::class.java)
            telecom?.defaultDialerPackage?.let { packages.add(it) }
        } catch (e: Exception) { /* best effort */ }
        try {
            Telephony.Sms.getDefaultSmsPackage(context)?.let { packages.add(it) }
        } catch (e: Exception) { /* best effort */ }
        try {
            val ime = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD,
            )
            ime?.let { ComponentName.unflattenFromString(it)?.packageName }
                ?.let { packages.add(it) }
        } catch (e: Exception) { /* best effort */ }
        // The actual installer/updater on this device, whatever
        // OEM package it is, so the update window is never covered.
        try {
            val install = Intent(Intent.ACTION_INSTALL_PACKAGE)
                .setDataAndType(
                    Uri.parse("content://com.kimsh5725.studyreward/update.apk"),
                    "application/vnd.android.package-archive",
                )
            context.packageManager.resolveActivity(install, 0)
                ?.activityInfo?.packageName?.let { packages.add(it) }
        } catch (e: Exception) { /* best effort */ }
        val result = packages.toSet()
        systemAllowedCache = now to result
        return result
    }

    /** Parent-chosen allowed apps plus the system basics. */
    fun effectiveAllowedPackages(context: Context): Set<String> =
        allowedPackages(context) + systemAllowedPackages(context)

    fun expiredPackages(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_EXPIRED, emptySet()) ?: emptySet()

    fun setAllowedPackages(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(KEY_ALLOWED, packages).apply()
    }

    fun setExpiredPackages(context: Context, packages: Set<String>) {
        prefs(context).edit().putStringSet(KEY_EXPIRED, packages).apply()
    }

    /** Parent app-policy version last applied on this device. */
    fun appPolicyAppliedAtMs(context: Context): Long =
        prefs(context).getLong(KEY_APP_POLICY_APPLIED_AT, 0L)

    fun setAppPolicyAppliedAtMs(context: Context, atMs: Long) {
        prefs(context).edit().putLong(KEY_APP_POLICY_APPLIED_AT, atMs).apply()
    }

    /** Recorded by the notification listener on REASON_CLICK removals. */
    fun recordNotificationClick(context: Context, pkg: String, atMs: Long) {
        prefs(context).edit()
            .putString(KEY_LAST_CLICK_PKG, pkg)
            .putLong(KEY_LAST_CLICK_AT, atMs)
            .apply()
    }

    fun lastNotificationClick(context: Context): Pair<String?, Long> {
        val p = prefs(context)
        return p.getString(KEY_LAST_CLICK_PKG, null) to p.getLong(KEY_LAST_CLICK_AT, 0)
    }

    fun recentEscapes(context: Context): List<Long> =
        (prefs(context).getString(KEY_ESCAPES, "") ?: "")
            .split(",").mapNotNull { it.toLongOrNull() }

    fun recordEscape(context: Context, atMs: Long) {
        val kept = (recentEscapes(context) + atMs).takeLast(20)
        prefs(context).edit().putString(KEY_ESCAPES, kept.joinToString(",")).apply()
    }

    /** Profile the usage meter charges (set on child home, not preview). */
    fun setActiveProfile(context: Context, childId: String, deviceId: String) {
        prefs(context).edit()
            .putString(KEY_ACTIVE_CHILD, childId)
            .putString(KEY_ACTIVE_DEVICE, deviceId)
            .apply()
    }

    fun clearActiveProfile(context: Context) {
        prefs(context).edit()
            .remove(KEY_ACTIVE_CHILD)
            .remove(KEY_ACTIVE_DEVICE)
            .apply()
    }

    fun activeChildId(context: Context): String? =
        prefs(context).getString(KEY_ACTIVE_CHILD, null)

    fun activeDeviceId(context: Context): String? =
        prefs(context).getString(KEY_ACTIVE_DEVICE, null)

    /** Sub-minute metering remainder, kept across service restarts. */
    fun meterRemainderSec(context: Context): Int =
        prefs(context).getInt(KEY_METER_REMAINDER_SEC, 0)

    fun setMeterRemainderSec(context: Context, seconds: Int, dayKey: String? = null) {
        val editor = prefs(context).edit()
            .putInt(KEY_METER_REMAINDER_SEC, seconds.coerceAtLeast(0))
        if (dayKey != null) editor.putString(KEY_METER_DAY_KEY, dayKey)
        editor.apply()
    }

    fun meterDayKey(context: Context): String? =
        prefs(context).getString(KEY_METER_DAY_KEY, null)

    fun heartbeat(context: Context, atMs: Long) {
        prefs(context).edit().putLong(KEY_HEARTBEAT_AT, atMs).apply()
    }

    fun lastHeartbeatAt(context: Context): Long =
        prefs(context).getLong(KEY_HEARTBEAT_AT, 0)

    /**
     * Parent-set heartbeat interval (P08), stored on this device and
     * applied by the guard service. Until server sync lands this is
     * honestly "this device" state, never shown as a remote child's.
     */
    fun heartbeatIntervalMinutes(context: Context): Int =
        prefs(context).getInt(
            KEY_HEARTBEAT_INTERVAL_MIN,
            com.kimsh5725.studyreward.domain.HeartbeatConfig.DEFAULT_INTERVAL_MINUTES,
        ).coerceIn(
            com.kimsh5725.studyreward.domain.HeartbeatConfig.MIN_INTERVAL_MINUTES,
            com.kimsh5725.studyreward.domain.HeartbeatConfig.MAX_INTERVAL_MINUTES,
        )

    fun setHeartbeatIntervalMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(
            KEY_HEARTBEAT_INTERVAL_MIN,
            minutes.coerceIn(
                com.kimsh5725.studyreward.domain.HeartbeatConfig.MIN_INTERVAL_MINUTES,
                com.kimsh5725.studyreward.domain.HeartbeatConfig.MAX_INTERVAL_MINUTES,
            ),
        ).apply()
    }

    /** Interval the guard service actually applied, and when. */
    fun heartbeatApplied(context: Context): Pair<Int, Long> =
        prefs(context).getInt(KEY_HEARTBEAT_APPLIED_MIN, 0) to
            prefs(context).getLong(KEY_HEARTBEAT_APPLIED_AT, 0)

    fun recordHeartbeatApplied(context: Context, minutes: Int, atMs: Long) {
        if (heartbeatApplied(context).first == minutes) return
        prefs(context).edit()
            .putInt(KEY_HEARTBEAT_APPLIED_MIN, minutes)
            .putLong(KEY_HEARTBEAT_APPLIED_AT, atMs)
            .apply()
    }

    fun events(context: Context): List<LockEvent> =
        (prefs(context).getString(KEY_LOG, "") ?: "")
            .lines().filter { it.isNotBlank() }.mapNotNull { LockEvent.parse(it) }

    /**
     * Last hash-chain event dropped by the 500-event queue trim (#17
     * P2-17): (0, "") until the first trim. Keeping it lets callers
     * verify the kept chain still continues from the pruned head.
     */
    fun logPrunedUpTo(context: Context): Pair<Long, String> {
        val p = prefs(context)
        return p.getLong(KEY_LOG_PRUNED_SEQ, 0L) to
            (p.getString(KEY_LOG_PRUNED_HASH, "") ?: "")
    }

    fun appendEvent(
        context: Context,
        type: LockEventType,
        pkg: String = "",
        trigger: GuardTrigger = GuardTrigger.OTHER,
        recoverMs: Long = -1,
        atMs: Long = System.currentTimeMillis(),
    ): LockEvent {
        val current = events(context)
        val event = LockLogChain.next(current.lastOrNull(), atMs, type, pkg, trigger, recoverMs)
        val all = current + event
        val kept = if (all.size > MAX_QUEUED_EVENTS) {
            all.takeLast(MAX_QUEUED_EVENTS)
        } else {
            all
        }
        val editor = prefs(context).edit()
            .putString(KEY_LOG, kept.joinToString("\n") { it.serialize() })
        if (kept.size < all.size) {
            // The last pruned event is the one just before the kept head.
            val lastPruned = all[all.size - kept.size - 1]
            editor.putLong(KEY_LOG_PRUNED_SEQ, lastPruned.seq)
            editor.putString(KEY_LOG_PRUNED_HASH, lastPruned.hash)
        }
        editor.apply()
        return event
    }
}
