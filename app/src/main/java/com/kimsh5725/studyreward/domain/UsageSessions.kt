package com.kimsh5725.studyreward.domain

/**
 * 앱·사용 기록 세션 묶음 (2026-12-27 사용자 요청).
 *
 * The parent 기록 tab used to list every 1-minute SPEND ledger row,
 * which is unreadable and only covers reward-ledger minutes. The
 * usage deltas already synced to the parent carry the foreground
 * package and the charged window for every pool (base / bonus /
 * carried / ledger), so sessions are grouped from deltas instead:
 * consecutive deltas on one device whose windows are at most
 * [GAP_MS] apart form one session, and tapping a session shows the
 * per-app split inside it. The 오늘 총 사용 기록 total is the sum of
 * the same deltas, so total, sessions and per-app rows always add
 * up (unlike the device-doc appUsageSec, which also counts
 * lock-allowed apps used free while locked).
 *
 * Device-open (deviceCommonSec) seconds are not the child's usage
 * and never count here. A delta's package is the foreground app at
 * flush time, so an app switch mid-minute can shift under a minute
 * between apps; session boundaries and totals stay exact.
 */
object UsageSessions {

    /** Idle gap that ends a session: over two uncharged minutes. */
    const val GAP_MS = 120_000L

    data class AppUse(val packageName: String, val seconds: Long)

    data class Session(
        val deviceId: String,
        val dayKey: String,
        val startMs: Long,
        val endMs: Long,
        val totalSec: Long,
        /** Heaviest app first. */
        val apps: List<AppUse>,
    )

    /** Child-charged seconds of one delta (device-open excluded). */
    fun chargedSec(delta: UsageDelta): Long =
        (delta.appliedSec - delta.deviceCommonSec).coerceAtLeast(0).toLong()

    /**
     * Group [deltas] (already filtered to one child and day range)
     * into sessions, newest first. Grouping is per device so two
     * devices used at once never merge into one session.
     */
    fun sessions(deltas: List<UsageDelta>): List<Session> {
        val usable = deltas.filter { chargedSec(it) > 0L }
        val out = mutableListOf<Session>()
        for ((_, deviceDeltas) in usable.groupBy { it.deviceId }) {
            val sorted = deviceDeltas.sortedBy { it.windowStartMs }
            var current = mutableListOf<UsageDelta>()
            fun flush() {
                if (current.isEmpty()) return
                out += Session(
                    deviceId = current.first().deviceId,
                    dayKey = current.first().dayKey,
                    startMs = current.minOf { it.windowStartMs },
                    endMs = current.maxOf { it.windowEndMs },
                    totalSec = current.sumOf { chargedSec(it) },
                    apps = appTotals(current),
                )
                current = mutableListOf()
            }
            for (delta in sorted) {
                val prev = current.lastOrNull()
                if (prev != null &&
                    (delta.dayKey != prev.dayKey ||
                        delta.windowStartMs - prev.windowEndMs > GAP_MS)
                ) {
                    flush()
                }
                current += delta
            }
            flush()
        }
        return out.sortedByDescending { it.endMs }
    }

    /** Per-app seconds over [deltas], heaviest first. */
    fun appTotals(deltas: List<UsageDelta>): List<AppUse> =
        deltas.filter { chargedSec(it) > 0L }
            .groupBy { it.pkg.ifBlank { "" } }
            .map { (pkg, list) ->
                AppUse(pkg, list.sumOf { chargedSec(it) })
            }
            .filter { it.seconds > 0L }
            .sortedByDescending { it.seconds }

    fun totalSec(deltas: List<UsageDelta>): Long =
        deltas.sumOf { chargedSec(it) }
}
