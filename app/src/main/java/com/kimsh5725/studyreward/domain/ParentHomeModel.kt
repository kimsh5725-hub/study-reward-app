package com.kimsh5725.studyreward.domain

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure model behind the P02 parent home (SCREEN_PLAN §5 P02, 2026-12-23):
 * circular child-card pager math, selection repair, today's quiz
 * summary, setting summaries and the "확인할 일" anomaly count. Kept
 * free of Android views so the rules are unit-testable; MainActivity
 * only renders what this returns.
 */
object ParentHomeModel {

    /**
     * Circular pager index: last -> first and first -> last wrap, two
     * children alternate in either direction, one child stays put.
     */
    fun wrapIndex(current: Int, delta: Int, size: Int): Int {
        if (size <= 0) return 0
        val start = ((current % size) + size) % size
        return ((start + delta) % size + size) % size
    }

    /**
     * Selection to show: the remembered child when it still exists,
     * otherwise the first child (deleted-child repair). Null only when
     * there are no children at all (EMPTY state).
     */
    fun correctedSelection(childIds: List<String>, selectedId: String?): String? =
        when {
            childIds.isEmpty() -> null
            selectedId != null && selectedId in childIds -> selectedId
            else -> childIds.first()
        }

    data class TodayStats(
        val sessions: Int,
        val questions: Int,
        val correct: Int,
        val creditedMinutes: Int,
    ) {
        val summary: String
            get() = if (sessions == 0) {
                "오늘 푼 문제가 아직 없어요"
            } else {
                "오늘 ${sessions}회 · ${questions}문제 · 정답 ${correct} · " +
                    "+${creditedMinutes}분"
            }
    }

    /**
     * Today's completed sessions for one child: CREDIT entries with
     * questions (practice included). Penalty/settlement SPEND entries
     * never count; other children never leak in (childId scope).
     */
    fun todayStats(ledger: RewardLedger, childId: String, dayKey: String): TodayStats {
        val entries = ledger.entries.filter {
            it.childId == childId && it.dayKey == dayKey &&
                it.kind == RewardEntryKind.CREDIT && it.totalQuestions > 0
        }
        return TodayStats(
            sessions = entries.size,
            questions = entries.sumOf { it.totalQuestions },
            correct = entries.sumOf { it.firstCorrect + it.retryCorrect },
            creditedMinutes = entries.sumOf { it.creditedMinutes },
        )
    }

    fun carryoverSummary(config: CarryoverConfig): String = when {
        !config.enabled -> "내일로 넘어가는 시간 꺼짐"
        config.minScorePercent != null ->
            "내일로 넘어가는 시간 ${config.ratioPercent}% · 점수 ${config.minScorePercent}↑"
        else -> "내일로 넘어가는 시간 ${config.ratioPercent}%"
    }

    /** One-line reward-mode summary; the mode itself is family-common. */
    fun rewardSummary(settings: ParentRewardSettings): String {
        val mode = when (settings.mode) {
            RewardCalculator.RewardMode.PER_POINT -> "점수 비례"
            RewardCalculator.RewardMode.THRESHOLD -> "최소 점수"
            RewardCalculator.RewardMode.SCORE_BANDS -> "점수 구간"
        }
        val cap = settings.capMinutesPerAttempt?.let { " · 1회 최대 ${it}분" } ?: ""
        return "보상 방식 $mode$cap"
    }

    /** Lock-log types that belong in the parent's "확인할 일" queue. */
    private val ANOMALY_TYPES = setOf(
        LockEventType.GUARD_ESCAPED,
        LockEventType.ADMIN_DISABLED,
        LockEventType.PERM_REVOKED,
        LockEventType.CLOCK_JUMP,
        LockEventType.UNVERIFIABLE_GAP,
    )

    /** Child-card top-right connection badge (2026-12-24 user). */
    enum class ConnectionBadge { UNLINKED, CONNECTED, CHECK_NEEDED }

    /**
     * Badge rule: no paired device is UNLINKED (red 미연결); paired
     * with a normal heartbeat is CONNECTED (green 연결됨); paired
     * but heartbeat delayed/missing/unknown is CHECK_NEEDED (orange
     * 확인필요). A null [heartbeat] means this parent device has no
     * heartbeat reading for that child device yet, which must not
     * be dressed up as connected.
     */
    fun connectionBadge(
        linkedDeviceCount: Int,
        heartbeat: HeartbeatStatus?,
    ): ConnectionBadge = when {
        linkedDeviceCount <= 0 -> ConnectionBadge.UNLINKED
        heartbeat == HeartbeatStatus.NORMAL -> ConnectionBadge.CONNECTED
        else -> ConnectionBadge.CHECK_NEEDED
    }

    /**
     * "마지막 확인" clock label for the 확인필요 badge (#207 follow-up,
     * Gemini review 2026-12-25): today shows HH:mm only, any other
     * day shows MM/dd HH:mm so yesterday's ping cannot read as
     * today's. Null when there is no heartbeat to show.
     */
    fun lastHeartbeatLabel(
        lastHeartbeatAtMs: Long?,
        nowMs: Long,
        zone: TimeZone = TimeZone.getDefault(),
    ): String? {
        if (lastHeartbeatAtMs == null || lastHeartbeatAtMs <= 0) return null
        val last = Calendar.getInstance(zone).apply {
            timeInMillis = lastHeartbeatAtMs
        }
        val now = Calendar.getInstance(zone).apply { timeInMillis = nowMs }
        val sameDay = last.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
            last.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
        val pattern = if (sameDay) "HH:mm" else "MM/dd HH:mm"
        return SimpleDateFormat(pattern, Locale.KOREAN).apply {
            timeZone = zone
        }.format(Date(lastHeartbeatAtMs))
    }

    /** 이상 의심 count since [sinceMs]; ordinary lock on/off excluded. */
    fun anomalyCount(events: List<LockEvent>, sinceMs: Long): Int =
        events.count { it.type in ANOMALY_TYPES && it.atMs >= sinceMs }

    /** Parent-home time figures taken from the child snapshot. */
    data class RemoteTimeDisplay(
        val breakdown: TimeWalletState.ChildTimeBreakdown,
        val usedTodaySec: Int,
        val penaltySec: Int,
        val todayBonusMin: List<Int>,
        val updatedAtMs: Long,
        /**
         * Per-pool seconds a parent penalty may deduct, from the
         * same snapshot the home renders (2026-12-31: the home
         * showed the child's 1시간 5분 while the penalty dialog
         * still read the drifted parent wallet and said nothing
         * was left to deduct).
         */
        val penaltyPools: TimeWalletState.PenaltyBreakdown,
        /** Credits in the parent ledger the child snapshot has not
         * caught up with yet, by source (2027-01-01 user report:
         * a just-granted 5-minute bonus did not show on the parent
         * home until the child re-published). Already folded into
         * [breakdown]/[todayBonusMin]; kept for the 반영 대기 label. */
        val pendingBonusMin: List<Int> = listOf(0, 0, 0, 0),
        /** Same for a just-applied penalty, seconds actually taken
         * off the snapshot pools. Folded into [penaltySec]. */
        val pendingPenaltySec: Int = 0,
    )

    /**
     * 2026-12-31: the parent local wallet drifted from the child
     * device (parent home 0분 남음 vs child screen 1시간 12분 남음,
     * same 사용 3시간 17분). The child device owns the real draw,
     * so when today's published snapshot exists the parent home
     * renders it verbatim, like the 아이 화면 preview; the caller
     * falls back to its local wallet only without a snapshot.
     * [baseGrantedSec] is config-driven and identical on the
     * parent, and todayTiles needs it to reconstruct the child's
     * gross tiles (기본/보너스/이월) from the remaining pools.
     * childHomeUpdatedAtMs == 0 means an old child build published
     * only walletDayKey/walletCarriedSec and never a child-home
     * snapshot; treating that as a snapshot would render 0분 남음
     * with an epoch "09:00 기준" label, so fall back instead
     * (2026-12-31 Gemini review).
     */
    fun remoteTimeDisplay(
        remote: DeviceAppPolicy?,
        dayKey: String,
        baseGrantedSec: Int,
        ledger: RewardLedger? = null,
        childId: String? = null,
    ): RemoteTimeDisplay? =
        remote?.takeIf {
            it.walletDayKey == dayKey && it.childHomeUpdatedAtMs > 0L
        }?.let {
            val base = RemoteTimeDisplay(
                breakdown = TimeWalletState.ChildTimeBreakdown(
                    baseSec = it.childHomeBaseSec,
                    bonusSec = it.childHomeBonusSec,
                    carriedSec = it.walletCarriedSec,
                    baseGrantedSec = it.childHomeBaseGrantedSec
                        .takeIf { granted -> granted > 0 }
                        ?: baseGrantedSec,
                ),
                usedTodaySec = it.childHomeUsedTodaySec,
                penaltySec = it.childHomePenaltySec,
                todayBonusMin = it.childHomeTodayBonusMin,
                updatedAtMs = it.childHomeUpdatedAtMs,
                penaltyPools = penaltyPools(it),
            )
            withPendingLedger(base, it, dayKey, ledger, childId)
        }

    /**
     * Fold parent-ledger credits/penalties the child snapshot has
     * not caught up with into the display, so granting a bonus (or
     * a penalty) moves the parent home immediately instead of
     * waiting for the child device to merge and re-publish
     * (2027-01-01). Per-source max, not timestamps: the snapshot
     * todayBonus/penalty totals and the parent ledger use the same
     * sums (BonusSources.creditedOnBySource / penaltySecOn), so
     * local-minus-remote per source is exactly the not-yet-synced
     * part, and a source the parent ledger is behind on (child
     * quiz credits not downloaded yet) keeps the remote figure.
     * Only on split-version snapshots: an old child build never
     * published todayBonus/penalty, so a diff there would count
     * already-applied minutes twice.
     */
    private fun withPendingLedger(
        base: RemoteTimeDisplay,
        remote: DeviceAppPolicy,
        dayKey: String,
        ledger: RewardLedger?,
        childId: String?,
    ): RemoteTimeDisplay {
        if (ledger == null || childId == null ||
            remote.childHomeSplitVersion <= 0
        ) {
            return base
        }
        val remoteBonus = List(4) { base.todayBonusMin.getOrElse(it) { 0 } }
        val pendingBonus = if (base.todayBonusMin.size >= 4) {
            val localBonus = BonusSources.creditedOnBySource(
                ledger.entries, childId, dayKey,
            )
            List(4) { (localBonus[it] - remoteBonus[it]).coerceAtLeast(0) }
        } else {
            listOf(0, 0, 0, 0)
        }
        val pendingBonusSec = pendingBonus.sum() * 60
        var pools = base.penaltyPools.copy(
            ledgerSec = base.penaltyPools.ledgerSec + pendingBonusSec,
        )
        val poolsBeforePenalty = pools.totalSec
        var toDeduct = (ledger.penaltySecOn(childId, dayKey) -
            remote.childHomePenaltySec).coerceAtLeast(0)
        if (toDeduct > 0) {
            // Newest penalties first: the excess over the snapshot
            // total is the tail the child has not applied yet.
            val penalties = ledger.entries.filter {
                it.childId == childId && it.dayKey == dayKey &&
                    it.kind == RewardEntryKind.PENALTY
            }.sortedByDescending { it.createdAtMs }
            for (entry in penalties) {
                if (toDeduct <= 0) break
                val entrySec = if (entry.hasPenaltyBreakdown) {
                    entry.penaltyTotalSec
                } else {
                    entry.creditedMinutes * 60
                }
                var take = minOf(toDeduct, entrySec)
                toDeduct -= take
                // Deduct this entry's recorded pools in waterfall
                // order; a partial tail entry trims from the front.
                // Legacy entries recorded no split: base only.
                val cuts = intArrayOf(
                    entry.penaltyBaseSec, entry.penaltyDeviceBonusSec,
                    entry.penaltyStaticBonusSec, entry.penaltyLedgerSec,
                    entry.penaltyCarriedSec,
                )
                if (!entry.hasPenaltyBreakdown) cuts[0] = entrySec
                for (i in cuts.indices) {
                    val cut = minOf(cuts[i], take)
                    cuts[i] = cut
                    take -= cut
                }
                pools = pools.copy(
                    baseSec = (pools.baseSec - cuts[0]).coerceAtLeast(0),
                    deviceBonusSec = (pools.deviceBonusSec - cuts[1])
                        .coerceAtLeast(0),
                    staticBonusSec = (pools.staticBonusSec - cuts[2])
                        .coerceAtLeast(0),
                    ledgerSec = (pools.ledgerSec - cuts[3])
                        .coerceAtLeast(0),
                    carriedSec = (pools.carriedSec - cuts[4])
                        .coerceAtLeast(0),
                )
            }
        }
        val pendingPenaltySec = poolsBeforePenalty - pools.totalSec
        if (pendingBonusSec == 0 && pendingPenaltySec == 0) return base
        return base.copy(
            breakdown = base.breakdown.copy(
                baseSec = pools.baseSec,
                bonusSec = pools.deviceBonusSec + pools.staticBonusSec +
                    pools.ledgerSec,
                carriedSec = pools.carriedSec,
            ),
            penaltySec = base.penaltySec + pendingPenaltySec,
            todayBonusMin = List(4) { remoteBonus[it] + pendingBonus[it] },
            penaltyPools = pools,
            pendingBonusMin = pendingBonus,
            pendingPenaltySec = pendingPenaltySec,
        )
    }

    /**
     * Penalty pools from a child snapshot. The bonus split sums to
     * [DeviceAppPolicy.childHomeBonusSec] on current child builds;
     * an older build never published the split, so its lump bonus
     * is recorded as static seconds (the child clamps pools when
     * applying, so the penalty still lands). A split that drifts
     * from the published bonus total is trimmed in reverse
     * waterfall order / padded into static so the pools always
     * total exactly what the parent home displays.
     */
    private fun penaltyPools(
        remote: DeviceAppPolicy,
    ): TimeWalletState.PenaltyBreakdown {
        val bonusSec = remote.childHomeBonusSec.coerceAtLeast(0)
        var deviceSec = remote.childHomeDeviceBonusSec.coerceAtLeast(0)
        var staticSec = remote.childHomeStaticBonusSec.coerceAtLeast(0)
        var ledgerSec = remote.childHomeLedgerSec.coerceAtLeast(0)
        if (deviceSec + staticSec + ledgerSec == 0) {
            // Pre-split build (splitVersion 0): do not invent a
            // static pool; plan the lump from the first waterfall
            // pool so the recorded breakdown stays honest.
            if (remote.childHomeSplitVersion > 0) {
                staticSec = bonusSec
            }
        }
        val lumpInBase = remote.childHomeSplitVersion == 0 &&
            deviceSec + staticSec + ledgerSec == 0
        var excess = if (lumpInBase) {
            0
        } else {
            deviceSec + staticSec + ledgerSec - bonusSec
        }
        if (excess > 0) {
            val ledgerCut = minOf(excess, ledgerSec)
            ledgerSec -= ledgerCut; excess -= ledgerCut
            val staticCut = minOf(excess, staticSec)
            staticSec -= staticCut; excess -= staticCut
            deviceSec -= minOf(excess, deviceSec)
        } else if (excess < 0) {
            staticSec += -excess
        }
        return TimeWalletState.PenaltyBreakdown(
            baseSec = remote.childHomeBaseSec.coerceAtLeast(0) +
                if (lumpInBase) {
                    bonusSec
                } else {
                    0
                },
            deviceBonusSec = deviceSec,
            staticBonusSec = staticSec,
            ledgerSec = ledgerSec,
            carriedSec = remote.walletCarriedSec.coerceAtLeast(0),
        )
    }
}
