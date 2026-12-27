package com.kimsh5725.studyreward.domain

/**
 * Which source the *remaining* reward-ledger balance came from
 * (#243, 2026-12-27 user report).
 *
 * The old home-card math assigned the all-time totals of past
 * `bonus-*` (parent) and `challenge-*` credits to the current
 * balance first, so after those minutes had long been spent a
 * fresh 60-minute quiz credit displayed as "문제 5분 + 부모 50분"
 * even though no parent bonus was left. The total was right; only
 * the source split was wrong.
 *
 * FIFO fixes the attribution: credits enqueue in time order and
 * every spend (SPEND, plus PENALTY entries that carry the #181
 * breakdown — the same entries [RewardLedger.balanceMinutes]
 * counts) dequeues the oldest minutes first. What is left in the
 * queue is exactly the current balance, split by source.
 */
object BonusSources {

    /** Remaining minutes by source: [공부·문제, 부모, 도전, 기타]. */
    fun remainingBySource(
        entries: List<RewardEntry>,
        childId: String,
    ): List<Int> {
        // (source index, minutes left) in credit order.
        val queue = ArrayDeque<Pair<Int, Int>>()
        val mine = entries
            .filter { it.childId == childId }
            .sortedWith(compareBy({ it.createdAtMs }, { it.sessionId }))
        for (entry in mine) {
            when {
                entry.kind == RewardEntryKind.CREDIT -> {
                    if (entry.creditedMinutes > 0) {
                        queue.addLast(
                            sourceIndex(entry.sessionId) to
                                entry.creditedMinutes,
                        )
                    }
                }
                // Legacy PENALTY entries (no breakdown) deducted base
                // time only and never touched this balance; counting
                // them here would eat sources twice (same rule as
                // RewardLedger.balanceMinutes).
                entry.kind == RewardEntryKind.SPEND ||
                    entry.hasPenaltyBreakdown -> {
                    var left = entry.creditedMinutes
                    while (left > 0 && queue.isNotEmpty()) {
                        val (source, minutes) = queue.removeFirst()
                        if (minutes > left) {
                            queue.addFirst(source to minutes - left)
                            left = 0
                        } else {
                            left -= minutes
                        }
                    }
                }
            }
        }
        val totals = IntArray(4)
        for ((source, minutes) in queue) totals[source] += minutes
        return totals.toList()
    }

    /**
     * Minutes credited on [dayKey] by source, cumulative — the
     * "오늘 받은 보너스" card (#244) shows what was received today,
     * not what is left after spending.
     */
    fun creditedOnBySource(
        entries: List<RewardEntry>,
        childId: String,
        dayKey: String,
    ): List<Int> {
        val totals = IntArray(4)
        for (entry in entries) {
            if (entry.childId != childId) continue
            if (entry.kind != RewardEntryKind.CREDIT) continue
            if (entry.dayKey != dayKey) continue
            totals[sourceIndex(entry.sessionId)] += entry.creditedMinutes
        }
        return totals.toList()
    }

    /** 0=공부·문제, 1=부모, 2=도전, 3=기타. */
    fun sourceIndex(sessionId: String): Int = when {
        sessionId.startsWith("bonus-") -> 1
        sessionId.startsWith("challenge-") -> 2
        sessionId.startsWith("quiz-") ||
            sessionId.startsWith("lesson-") ||
            sessionId.startsWith("question-") ||
            sessionId.startsWith("study-") -> 0
        // Legacy quiz sessions were recorded under bare ids; treat
        // anything unrecognised that is not a known non-quiz prefix
        // as 공부·문제 so old balances keep their old label, and
        // only settlement/report style entries land in 기타.
        sessionId.startsWith("settle-") ||
            sessionId.startsWith("parent-report-") -> 3
        else -> 0
    }
}
