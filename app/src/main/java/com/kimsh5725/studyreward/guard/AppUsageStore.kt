package com.kimsh5725.studyreward.guard

import android.content.Context
import com.kimsh5725.studyreward.domain.AppUsage
import com.kimsh5725.studyreward.domain.RewardDayKey
import org.json.JSONObject

/**
 * On-device per-app foreground seconds for the current reward day
 * (06:00 rollover, same day key as metering). The guard service
 * records every metering interval here; [com.kimsh5725.studyreward
 * .sync.DeviceAppPolicySync] publishes the snapshot on the device
 * doc so the parent can see 앱별 사용시간. A day change resets the
 * map — only today is kept and published.
 */
object AppUsageStore {

    private const val PREFS = "app_usage"
    private const val KEY_DAY = "day_key"
    private const val KEY_USAGE = "usage_sec_json"
    private const val FLUSH_MS = 30_000L

    // The guard ticks every second; accumulate in memory and flush
    // to prefs at most every FLUSH_MS so metering never churns disk.
    // Losing the last partial interval on process death is fine.
    private var pendingDay: String? = null
    private var pending: Map<String, Long>? = null
    private var lastFlushMs = 0L

    @Synchronized
    fun record(context: Context, packageName: String, seconds: Long) {
        if (seconds <= 0L) return
        val today = RewardDayKey.of(System.currentTimeMillis())
        val current = if (pendingDay == today && pending != null) {
            pending!!
        } else {
            readPersisted(context, today)
        }
        pendingDay = today
        pending = AppUsage.record(
            current, packageName, seconds, context.packageName,
        )
        val now = System.currentTimeMillis()
        if (now - lastFlushMs >= FLUSH_MS) flushLocked(context, now)
    }

    /** (dayKey, package -> seconds) for today; empty on a new day. */
    @Synchronized
    fun snapshot(context: Context): Pair<String, Map<String, Long>> {
        val today = RewardDayKey.of(System.currentTimeMillis())
        if (pendingDay == today && pending != null) {
            flushLocked(context, System.currentTimeMillis())
            return today to pending!!
        }
        return today to readPersisted(context, today)
    }

    private fun readPersisted(
        context: Context,
        today: String,
    ): Map<String, Long> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_DAY, null) != today) return emptyMap()
        return decode(prefs.getString(KEY_USAGE, null))
    }

    private fun flushLocked(context: Context, nowMs: Long) {
        val day = pendingDay ?: return
        val usage = pending ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_DAY, day)
            .putString(KEY_USAGE, encode(usage))
            .apply()
        lastFlushMs = nowMs
    }

    private fun encode(usageSec: Map<String, Long>): String {
        val json = JSONObject()
        for ((pkg, sec) in usageSec) json.put(pkg, sec)
        return json.toString()
    }

    private fun decode(raw: String?): Map<String, Long> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val json = JSONObject(raw)
            buildMap {
                for (pkg in json.keys()) {
                    val sec = json.optLong(pkg, 0L)
                    if (sec > 0L) put(pkg, sec)
                }
            }
        } catch (e: Exception) {
            emptyMap()
        }
    }
}
