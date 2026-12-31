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
        !config.enabled -> "이월 꺼짐"
        config.minScorePercent != null ->
            "이월 ${config.ratioPercent}% · 점수 ${config.minScorePercent}↑"
        else -> "이월 ${config.ratioPercent}%"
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
    ): RemoteTimeDisplay? =
        remote?.takeIf {
            it.walletDayKey == dayKey && it.childHomeUpdatedAtMs > 0L
        }?.let {
            RemoteTimeDisplay(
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