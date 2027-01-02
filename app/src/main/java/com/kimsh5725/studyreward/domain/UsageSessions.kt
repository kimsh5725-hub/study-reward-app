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

    /**
     * One continuous run of 1-minute SPEND ledger rows (#204): the
     * parent 이력 used to show every row as its own -1분 card. The
     * ledger itself stays untouched; only the display groups rows
     * whose timestamps are at most [SPEND_GAP_MS] apart (rows land
     * once a minute, so this tolerates one missed minute) into one
     * 시간 범위·합계 card. Grouping never crosses child or day.
     */
    data class SpendRange(
        val childId: String,
        val dayKey: String,
        val startMs: Long,
        val endMs: Long,
        val totalMinutes: Int,
        val rowCount: Int,
    )

    const val SPEND_GAP_MS = 180_000L

    /** Group SPEND [entries] into ranges, newest first. */
    fun spendRanges(entries: List<RewardEntry>): List<SpendRange> {
        val spends = entries.filter {
            it.kind == RewardEntryKind.SPEND && it.creditedMinutes > 0
        }
        val out = mutableListOf<SpendRange>()
        for ((_, group) in spends.groupBy { it.childId to it.dayKey }) {
            val sorted = group.sortedBy { it.createdAtMs }
            var current = mutableListOf<RewardEntry>()
            fun flush() {
                if (current.isEmpty()) return
                val first = current.first()
                out += SpendRange(
                    childId = first.childId,
                    dayKey = first.dayKey,
                    // A row stamped at the end of its charged
                    // minute(s); the range starts that far back.
                    startMs = first.createdAtMs -
                        first.creditedMinutes * 60_000L,
                    endMs = current.last().createdAtMs,
                    totalMinutes = current.sumOf { it.creditedMinutes },
                    rowCount = current.size,
                )
                current = mutableListOf()
            }
            for (entry in sorted) {
                val prev = current.lastOrNull()
                if (prev != null &&
                    entry.createdAtMs - prev.createdAtMs > SPEND_GAP_MS
                ) {
                    flush()
                }
                current += entry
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

    /**
     * 기록 탭 오늘 보기 폴백 (2027-01-02): 홈 카드는 기기 문서의
     * appUsageSec 요약을 바로 읽는데 기록 탭은 동기화된 델타만
     * 읽어, 델타가 늦으면 홈엔 떠도 기록 탭은 비어 보였다.
     * 델타가 비어 있을 때만 같은 날짜 요약으로 앱별·총합을
     * 보여준다. 요약은 잠금 중 무료 허용 앱도 포함하므로
     * 델타 기준 총합과 다를 수 있어 화면에 그 사실을 밝힌다.
     * 다른 날짜 요약은 섞지 않는다.
     */
    fun summaryFallback(
        policies: List<DeviceAppPolicy>,
        dayKey: String,
    ): List<AppUse> {
        val merged = mutableMapOf<String, Long>()
        for (policy in policies) {
            if (policy.appUsageDayKey != dayKey) continue
            for ((pkg, sec) in policy.appUsageSec) {
                if (pkg.isBlank() || sec <= 0L) continue
                merged[pkg] = (merged[pkg] ?: 0L) + sec
            }
        }
        return merged.entries
            .map { (pkg, sec) -> AppUse(pkg, sec) }
            .sortedByDescending { it.seconds }
    }
}
