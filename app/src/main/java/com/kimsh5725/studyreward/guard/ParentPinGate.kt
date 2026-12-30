package com.kimsh5725.studyreward.guard

import android.content.Context
import com.kimsh5725.studyreward.domain.ParentPin
import com.kimsh5725.studyreward.domain.ParentPinCrypto
import com.kimsh5725.studyreward.domain.ParentPinRecord
import com.kimsh5725.studyreward.domain.ParentPinSetupPolicy
import com.kimsh5725.studyreward.domain.ParentUnlockPolicy

/**
 * Shared parent-PIN verification and failure throttle (#10 P1-6,
 * per-parent records #198).
 *
 * Each parent has their own PIN record (PBKDF2, see
 * [ParentPinRecord]); a child device accepts any parent's PIN and
 * the outcome names which parent unlocked, so bonus/penalty history
 * can record the actor. Records sync through Firestore and are
 * cached here for offline unlock. The legacy single shared PIN
 * (fast hash, local only) is still honoured until the first synced
 * record arrives, then retired — otherwise the old shared PIN would
 * outlive PIN changes and family departures.
 *
 * Failure policy is shared across parents and screens:
 * [ParentUnlockPolicy.MAX_CONSECUTIVE_FAILURES] failures delay
 * further attempts for [ParentUnlockPolicy.FAILURE_DELAY_MILLIS].
 */
object ParentPinGate {
    private const val PREFS = "parent_settings"
    private const val KEY_HASH = "parent_pin_hash"
    private const val KEY_SALT = "parent_pin_salt"
    private const val KEY_RECORDS = "parent_pin_records_v2"
    private const val KEY_FAILS = "parent_pin_fails"
    private const val KEY_LAST_FAIL_MS = "parent_pin_last_fail_ms"
    private const val KEY_LAST_ACTOR_UID = "parent_pin_last_actor_uid"
    private const val KEY_LAST_ACTOR_NAME = "parent_pin_last_actor_name"
    private const val KEY_FETCH_FAILED = "parent_pin_fetch_failed"

    data class Outcome(
        val result: ParentUnlockPolicy.Result,
        val failures: Int,
        val delayRemainingMs: Long,
        /** Which parent unlocked; blank uid = legacy/local PIN. */
        val actorUid: String = "",
        val actorName: String = "",
        /** No PIN record on this device yet (new paired device
         *  before its first sync) — not a wrong PIN. */
        val noRecords: Boolean = false,
        val fetchFailed: Boolean = false,
    ) {
        val message: String
            get() = when {
                noRecords ->
                    ParentPinSetupPolicy.missingRecordsMessage(fetchFailed)
                else -> when (result) {
                ParentUnlockPolicy.Result.UNLOCKED -> ""
                ParentUnlockPolicy.Result.DELAYED -> {
                    val sec = ((delayRemainingMs + 999) / 1000).coerceAtLeast(1)
                    "시도가 많아 잠시 잠겼어요. ${sec}초 뒤 다시 시도해 주세요."
                }
                ParentUnlockPolicy.Result.REJECTED ->
                    "PIN이 맞지 않아요 ($failures/${ParentUnlockPolicy.MAX_CONSECUTIVE_FAILURES})"
                }
            }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun records(context: Context): List<ParentPinRecord> =
        ParentPinCrypto.decode(prefs(context).getString(KEY_RECORDS, null))

    fun hasLegacyPin(context: Context): Boolean =
        prefs(context).getString(KEY_HASH, null) != null

    fun isPinSet(context: Context): Boolean =
        records(context).isNotEmpty() || hasLegacyPin(context)

    /** True once a parent's synced record (not a local-only one)
     *  has landed on this device. */
    fun hasSyncedRecords(context: Context): Boolean =
        records(context).any { !it.isLocalOnly }

    /** Remember the last parentPins fetch outcome so a missing
     *  record can be explained as a sync failure, not a bad PIN. */
    fun noteFetchResult(context: Context, ok: Boolean) {
        prefs(context).edit().putBoolean(KEY_FETCH_FAILED, !ok).apply()
    }

    fun lastFetchFailed(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FETCH_FAILED, false)

    /** This parent's own record, when [actorUid] has set one here. */
    fun ownRecord(context: Context, actorUid: String): ParentPinRecord? =
        records(context).firstOrNull { it.actorUid == actorUid }

    /**
     * Store a freshly set PIN record for one parent. Setting a PIN
     * replaces that parent's previous record, so the old PIN stops
     * working on this device immediately; publishing the record
     * (FamilyAuth.publishParentPin) does the same on every device
     * that syncs it.
     */
    fun saveRecord(context: Context, record: ParentPinRecord) {
        val next = ParentPinCrypto.upsert(records(context), record)
        prefs(context).edit()
            .putString(KEY_RECORDS, ParentPinCrypto.encode(next))
            .apply()
        resetFailures(context)
    }

    /**
     * Replace the synced cache with the server list. A non-empty
     * server list retires the legacy shared PIN and any local-only
     * record: parents now manage their own PINs, and a changed or
     * departed parent's old PIN must not keep working here.
     * Returns true when the cache changed.
     */
    fun applyServerRecords(
        context: Context,
        server: List<ParentPinRecord>,
        ownUid: String = "",
    ): Boolean {
        val local = records(context)
        var merged = ParentPinCrypto.mergeServerRecords(local, server)
        // A parent's own record that has not published yet (offline
        // PIN change) must survive a spouse-only server list; the
        // next publish makes the server copy authoritative again.
        if (ownUid.isNotBlank()) {
            val ownLocal = local.firstOrNull { it.actorUid == ownUid }
            val ownServer = server.firstOrNull { it.actorUid == ownUid }
            if (ownLocal != null &&
                (ownServer == null || ownLocal.updatedAtMs > ownServer.updatedAtMs)
            ) {
                merged = ParentPinCrypto.upsert(merged, ownLocal)
            }
        }
        val retireLegacy = server.isNotEmpty() && hasLegacyPin(context)
        if (merged == local && !retireLegacy) return false
        val editor = prefs(context).edit()
            .putString(KEY_RECORDS, ParentPinCrypto.encode(merged))
        if (retireLegacy) {
            editor.remove(KEY_HASH).remove(KEY_SALT)
        }
        editor.apply()
        return true
    }

    /** Drop one parent's record locally (family departure). */
    fun removeRecord(context: Context, actorUid: String) {
        val next = records(context).filterNot { it.actorUid == actorUid }
        prefs(context).edit()
            .putString(KEY_RECORDS, ParentPinCrypto.encode(next))
            .apply()
    }

    /** Last parent who unlocked on this device (actor for history). */
    fun lastActor(context: Context): Pair<String, String> {
        val p = prefs(context)
        return (p.getString(KEY_LAST_ACTOR_UID, "") ?: "") to
            (p.getString(KEY_LAST_ACTOR_NAME, "") ?: "")
    }

    /** Milliseconds left in the failure delay, 0 when attempts are allowed. */
    fun delayRemainingMs(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        val prefs = prefs(context)
        val fails = prefs.getInt(KEY_FAILS, 0)
        if (fails < ParentUnlockPolicy.MAX_CONSECUTIVE_FAILURES) return 0L
        val lastFail = prefs.getLong(KEY_LAST_FAIL_MS, 0L)
        if (lastFail <= 0L) return 0L
        // Clock rolled back only EXTENDS the delay, never skips it.
        val elapsed = (nowMs - lastFail).coerceAtLeast(0L)
        return (ParentUnlockPolicy.FAILURE_DELAY_MILLIS - elapsed).coerceAtLeast(0L)
    }

    /** Clear failure state after a successful unlock or PIN change. */
    fun resetFailures(context: Context) {
        prefs(context).edit()
            .putInt(KEY_FAILS, 0)
            .remove(KEY_LAST_FAIL_MS)
            .apply()
    }

    fun verify(
        context: Context,
        pin: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Outcome {
        val prefs = prefs(context)
        val records = records(context)
        val legacyHash = prefs.getString(KEY_HASH, null)
        if (records.isEmpty() && legacyHash == null) {
            // Not a failed attempt: no record to check against yet.
            return Outcome(
                ParentUnlockPolicy.Result.REJECTED, 0, 0L,
                noRecords = true,
                fetchFailed = lastFetchFailed(context),
            )
        }
        // Failure delay first: hashing (PBKDF2) before this check
        // let repeated taps burn CPU while already throttled.
        val delayLeft = delayRemainingMs(context, nowMs)
        if (delayLeft > 0L) {
            return Outcome(
                ParentUnlockPolicy.Result.DELAYED,
                prefs.getInt(KEY_FAILS, 0),
                delayLeft,
            )
        }
        // Any parent's PIN unlocks; the match names the actor.
        val matched = ParentPinCrypto.matchAny(pin, records)
        val legacyMatches = matched == null && legacyHash != null &&
            ParentPin.isValidFormat(pin) &&
            ParentPin.hash(pin, prefs.getString(KEY_SALT, "") ?: "") == legacyHash
        val matches = matched != null || legacyMatches
        val fails = prefs.getInt(KEY_FAILS, 0)
        val lastFail = prefs.getLong(KEY_LAST_FAIL_MS, 0L)
        val sinceLast = if (lastFail <= 0L) Long.MAX_VALUE
        else (nowMs - lastFail).coerceAtLeast(0L)
        return when (val result = ParentUnlockPolicy.decide(matches, fails, sinceLast)) {
            ParentUnlockPolicy.Result.UNLOCKED -> {
                resetFailures(context)
                val actorUid = matched?.actorUid
                    ?.takeUnless { it == ParentPinRecord.LOCAL_ACTOR_UID } ?: ""
                val actorName = matched?.actorName ?: "부모님"
                prefs.edit()
                    .putString(KEY_LAST_ACTOR_UID, actorUid)
                    .putString(KEY_LAST_ACTOR_NAME, actorName)
                    .apply()
                Outcome(result, 0, 0L, actorUid, actorName)
            }
            ParentUnlockPolicy.Result.DELAYED -> Outcome(
                result,
                fails,
                (ParentUnlockPolicy.FAILURE_DELAY_MILLIS - sinceLast).coerceAtLeast(0L),
            )
            ParentUnlockPolicy.Result.REJECTED -> {
                val next = fails + 1
                prefs.edit()
                    .putInt(KEY_FAILS, next)
                    .putLong(KEY_LAST_FAIL_MS, nowMs)
                    .apply()
                Outcome(result, next, 0L)
            }
        }
    }
}
