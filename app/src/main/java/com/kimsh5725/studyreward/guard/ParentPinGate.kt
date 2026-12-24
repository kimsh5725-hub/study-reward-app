package com.kimsh5725.studyreward.guard

import android.content.Context
import com.kimsh5725.studyreward.domain.ParentPin
import com.kimsh5725.studyreward.domain.ParentUnlockPolicy

/**
 * Shared parent-PIN verification and failure throttle (#10 P1-6, full
 * review 2026-12-24).
 *
 * Before v0.10.35 MainActivity.parentGate had its own 5-failure counter
 * while LockActivity verified the PIN with no limit at all, so the lock
 * screen allowed unlimited 6-digit attempts even though
 * [ParentUnlockPolicy] existed (and was never called). Both screens now
 * go through [verify] on the same prefs keys and policy:
 * [ParentUnlockPolicy.MAX_CONSECUTIVE_FAILURES] failures delay further
 * attempts for [ParentUnlockPolicy.FAILURE_DELAY_MILLIS].
 */
object ParentPinGate {
    private const val PREFS = "parent_settings"
    private const val KEY_HASH = "parent_pin_hash"
    private const val KEY_SALT = "parent_pin_salt"
    private const val KEY_FAILS = "parent_pin_fails"
    private const val KEY_LAST_FAIL_MS = "parent_pin_last_fail_ms"

    data class Outcome(
        val result: ParentUnlockPolicy.Result,
        val failures: Int,
        val delayRemainingMs: Long,
    ) {
        val message: String
            get() = when (result) {
                ParentUnlockPolicy.Result.UNLOCKED -> ""
                ParentUnlockPolicy.Result.DELAYED -> {
                    val sec = ((delayRemainingMs + 999) / 1000).coerceAtLeast(1)
                    "시도가 많아 잠시 잠겼어요. ${sec}초 뒤 다시 시도해 주세요."
                }
                ParentUnlockPolicy.Result.REJECTED ->
                    "PIN이 맞지 않아요 ($failures/${ParentUnlockPolicy.MAX_CONSECUTIVE_FAILURES})"
            }
    }

    fun isPinSet(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_HASH, null) != null

    /** Milliseconds left in the failure delay, 0 when attempts are allowed. */
    fun delayRemainingMs(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fails = prefs.getInt(KEY_FAILS, 0)
        if (fails < ParentUnlockPolicy.MAX_CONSECUTIVE_FAILURES) return 0L
        val lastFail = prefs.getLong(KEY_LAST_FAIL_MS, 0L)
        if (lastFail <= 0L) return 0L
        // #10 review LOW: coerceAtLeast(0) means setting the device clock
        // backwards only EXTENDS the delay (elapsed becomes 0), it can
        // never shorten or skip it.
        val elapsed = (nowMs - lastFail).coerceAtLeast(0L)
        return (ParentUnlockPolicy.FAILURE_DELAY_MILLIS - elapsed).coerceAtLeast(0L)
    }

    /** Clear failure state after a successful unlock or PIN change. */
    fun resetFailures(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_FAILS, 0)
            .remove(KEY_LAST_FAIL_MS)
            .apply()
    }

    fun verify(
        context: Context,
        pin: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Outcome {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_HASH, null)
            ?: return Outcome(ParentUnlockPolicy.Result.REJECTED, 0, 0L)
        val salt = prefs.getString(KEY_SALT, "") ?: ""
        val matches = ParentPin.isValidFormat(pin) && ParentPin.hash(pin, salt) == saved
        val fails = prefs.getInt(KEY_FAILS, 0)
        val lastFail = prefs.getLong(KEY_LAST_FAIL_MS, 0L)
        val sinceLast = if (lastFail <= 0L) Long.MAX_VALUE
        else (nowMs - lastFail).coerceAtLeast(0L)
        return when (val result = ParentUnlockPolicy.decide(matches, fails, sinceLast)) {
            ParentUnlockPolicy.Result.UNLOCKED -> {
                resetFailures(context)
                Outcome(result, 0, 0L)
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
