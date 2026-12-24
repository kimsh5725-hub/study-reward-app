package com.kimsh5725.studyreward.domain

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Append-only reward-time ledger (2026-12-23).
 *
 * A scored quiz session credits reward minutes exactly once: the
 * session id is the idempotency key, so re-entering the result screen
 * (or restarting the app and replaying) can never double-credit.
 * Practice sessions (unreviewed questions) are recorded with 0 minutes
 * so parents can audit them, but they never change the balance.
 * Parent preview sessions are not recorded at all (caller decides).
 *
 * Policy values live in [RewardLedgerConfig] so caps can change
 * without touching the ledger structure (user instruction 2026-12-23).
 * Persistence (SharedPreferences now, Firebase later) stays outside:
 * [serialize]/[deserialize] is the stable line format both can share.
 */
data class RewardLedgerConfig(
    /** Null = no daily cap (current default; structure ready for later). */
    val dailyCapMinutes: Int? = null,
    /** How many recent entries parent/audit views show by default. */
    val recentLimit: Int = 20,
    /**
     * Local hour the reward day rolls over (SCREEN_PLAN: base time
     * refills at 06:00). Separated from the ledger structure so the
     * reset time can change without a migration (pickle review memo).
     */
    val resetHour: Int = 6,
) {
    init {
        require(dailyCapMinutes == null || dailyCapMinutes >= 0) { "dailyCapMinutes must be >= 0" }
        require(recentLimit > 0) { "recentLimit must be > 0" }
        require(resetHour in 0..23) { "resetHour must be 0..23" }
    }
}

/** Day key honouring [RewardLedgerConfig.resetHour] instead of midnight. */
object RewardDayKey {
    fun of(nowMs: Long, config: RewardLedgerConfig = RewardLedgerConfig(), timeZone: TimeZone = TimeZone.getDefault()): String {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMs }
        if (cal.get(Calendar.HOUR_OF_DAY) < config.resetHour) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return SimpleDateFormat("yyyy-MM-dd", Locale.KOREAN).apply { this.timeZone = timeZone }
            .format(cal.time)
    }

    /** 0=Monday .. 6=Sunday for the reset-adjusted day (P04 weekday policy). */
    fun weekdayIndex(nowMs: Long, config: RewardLedgerConfig = RewardLedgerConfig(), timeZone: TimeZone = TimeZone.getDefault()): Int {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMs }
        if (cal.get(Calendar.HOUR_OF_DAY) < config.resetHour) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        // Calendar: Sunday=1 .. Saturday=7 -> Monday=0 .. Sunday=6
        return (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7
    }
}

enum class RewardEntryKind { CREDIT, SPEND, PENALTY }


data class RewardEntry(
    val sessionId: String,
    val childId: String,
    /** Minutes actually credited (after any cap); 0 for practice. */
    val creditedMinutes: Int,
    /** Minutes the reward rules computed before any cap. */
    val computedMinutes: Int,
    val score: Int,
    val totalQuestions: Int,
    val firstCorrect: Int,
    val retryCorrect: Int,
    val practice: Boolean,
    val createdAtMs: Long,
    /** Local day key (yyyy-MM-dd) supplied by the caller for caps/audit. */
    val dayKey: String,
    /** CREDIT adds, SPEND/PENALTY subtract (append-only, signed delta). */
    val kind: RewardEntryKind = RewardEntryKind.CREDIT,
) {
    /** Signed effect on the balance; [creditedMinutes] stays a magnitude. */
    val deltaMinutes: Int
        get() = if (kind == RewardEntryKind.CREDIT) creditedMinutes else -creditedMinutes

    init {
        require(sessionId.isNotBlank() && '|' !in sessionId && '\n' !in sessionId) { "bad sessionId" }
        require(childId.isNotBlank() && '|' !in childId && '\n' !in childId) { "bad childId" }
        require(creditedMinutes >= 0 && computedMinutes >= creditedMinutes) { "bad minutes" }
        require(score in 0..100) { "score out of range" }
        require(totalQuestions >= 0 && firstCorrect >= 0 && retryCorrect >= 0) { "bad counts" }
        require(!practice || creditedMinutes == 0) { "practice never credits" }
        require(kind == RewardEntryKind.CREDIT || !practice) { "practice is credit-shaped only" }
    }
}

data class RewardLedger(val entries: List<RewardEntry> = emptyList()) {

    sealed interface CreditResult {
        val ledger: RewardLedger
        val entry: RewardEntry

        /** New entry appended (creditedMinutes may be capped below computed). */
        data class Credited(override val ledger: RewardLedger, override val entry: RewardEntry) : CreditResult

        /** Same sessionId already recorded; ledger unchanged. */
        data class Duplicate(override val ledger: RewardLedger, override val entry: RewardEntry) : CreditResult
    }

    /**
     * Reward-pool balance (CREDIT - SPEND). PENALTY entries are the
     * append-only audit record for a base-time penalty (SCREEN_PLAN
     * D02): the minutes come off today's base pool / carry-over in
     * [TimeWallet], so counting them here too would deduct twice.
     */
    fun balanceMinutes(childId: String): Int =
        entries.filter { it.childId == childId && it.kind != RewardEntryKind.PENALTY }
            .sumOf { it.deltaMinutes }

    fun penaltyMinutes(childId: String): Int =
        entries.filter { it.childId == childId && it.kind == RewardEntryKind.PENALTY }
            .sumOf { it.creditedMinutes }

    fun creditedOn(childId: String, dayKey: String): Int =
        entries.filter {
            it.childId == childId && it.dayKey == dayKey && it.kind == RewardEntryKind.CREDIT
        }.sumOf { it.creditedMinutes }

    fun spentOn(childId: String, dayKey: String): Int =
        entries.filter {
            it.childId == childId && it.dayKey == dayKey && it.kind == RewardEntryKind.SPEND
        }.sumOf { it.creditedMinutes }

    /**
     * Merge entries downloaded from Firestore (v0.10.31 sync P0):
     * append-only union by sessionId, existing local record wins.
     * Returns the merged ledger and how many entries were new, so
     * the caller can refresh the screen only when something landed.
     */
    fun mergedWith(remote: List<RewardEntry>): Pair<RewardLedger, Int> {
        val known = entries.map { it.sessionId }.toSet()
        val fresh = remote.filter { it.sessionId !in known }
            .distinctBy { it.sessionId }
        if (fresh.isEmpty()) return this to 0
        return copy(entries = (entries + fresh)
            .sortedBy { it.createdAtMs }) to fresh.size
    }

    fun recent(limit: Int = RewardLedgerConfig().recentLimit): List<RewardEntry> =
        entries.sortedByDescending { it.createdAtMs }.take(limit.coerceAtLeast(0))

    /**
     * Record one finished session. [computedMinutes] is what the reward
     * rules produced; the daily cap (if configured) may credit less.
     * Practice sessions always credit 0.
     */
    fun credit(
        sessionId: String,
        childId: String,
        computedMinutes: Int,
        score: Int,
        totalQuestions: Int,
        firstCorrect: Int,
        retryCorrect: Int,
        practice: Boolean,
        createdAtMs: Long,
        dayKey: String,
        config: RewardLedgerConfig = RewardLedgerConfig(),
    ): CreditResult {
        entries.firstOrNull { it.sessionId == sessionId }?.let {
            return CreditResult.Duplicate(this, it)
        }
        require(computedMinutes >= 0) { "computedMinutes must be >= 0" }
        // #12 P1-8: a single CREDIT document is capped at a full day in
        // firestore.rules; clamp here too so an over-large setting can
        // never produce an entry the rules reject forever.
        val safeComputed = computedMinutes.coerceAtMost(
            RewardLimits.MAX_CREDIT_MINUTES_PER_ENTRY,
        )
        val credited = when {
            practice -> 0
            config.dailyCapMinutes == null -> safeComputed
            else -> minOf(
                safeComputed,
                (config.dailyCapMinutes - creditedOn(childId, dayKey)).coerceAtLeast(0),
            )
        }
        val entry = RewardEntry(
            sessionId = sessionId,
            childId = childId,
            creditedMinutes = credited,
            computedMinutes = safeComputed,
            score = score,
            totalQuestions = totalQuestions,
            firstCorrect = firstCorrect,
            retryCorrect = retryCorrect,
            practice = practice,
            createdAtMs = createdAtMs,
            dayKey = dayKey,
        )
        return CreditResult.Credited(copy(entries = entries + entry), entry)
    }

    /**
     * Spend reward minutes (time actually used). Idempotent by
     * [spendId]; clamped to the current balance so a spend can never
     * drive it negative (penalties are the only negative path).
     */
    fun spend(
        spendId: String,
        childId: String,
        minutes: Int,
        createdAtMs: Long,
        dayKey: String,
    ): CreditResult = debit(spendId, childId, minutes, createdAtMs, dayKey, RewardEntryKind.SPEND)

    /**
     * Penalty audit record (P06/D02). The actual deduction is applied
     * to the base-time pool by [TimeWallet.applyPenalty]; this entry
     * keeps the append-only trail without double-deducting the
     * reward balance (see [balanceMinutes]).
     */
    fun penalty(
        penaltyId: String,
        childId: String,
        minutes: Int,
        createdAtMs: Long,
        dayKey: String,
    ): CreditResult = debit(penaltyId, childId, minutes, createdAtMs, dayKey, RewardEntryKind.PENALTY)

    private fun debit(
        id: String,
        childId: String,
        minutes: Int,
        createdAtMs: Long,
        dayKey: String,
        kind: RewardEntryKind,
    ): CreditResult {
        entries.firstOrNull { it.sessionId == id }?.let {
            return CreditResult.Duplicate(this, it)
        }
        require(minutes >= 0) { "minutes must be >= 0" }
        val applied = if (kind == RewardEntryKind.SPEND) {
            minOf(minutes, balanceMinutes(childId).coerceAtLeast(0))
        } else {
            minutes
        }
        val entry = RewardEntry(
            sessionId = id,
            childId = childId,
            creditedMinutes = applied,
            computedMinutes = minutes,
            score = 0,
            totalQuestions = 0,
            firstCorrect = 0,
            retryCorrect = 0,
            practice = false,
            createdAtMs = createdAtMs,
            dayKey = dayKey,
            kind = kind,
        )
        return CreditResult.Credited(copy(entries = entries + entry), entry)
    }

    fun serialize(): String = entries.joinToString("\n") { e ->
        listOf(
            e.sessionId, e.childId, e.creditedMinutes, e.computedMinutes, e.score,
            e.totalQuestions, e.firstCorrect, e.retryCorrect,
            if (e.practice) 1 else 0, e.createdAtMs, e.dayKey, e.kind.name,
        ).joinToString("|")
    }

    companion object {
        /** Malformed lines are skipped, never fatal: a corrupt line must not wipe the balance. */
        fun deserialize(raw: String?): RewardLedger {
            if (raw.isNullOrBlank()) return RewardLedger()
            val parsed = raw.lineSequence().mapNotNull { line ->
                val p = line.split("|")
                // v1 lines have 11 fields (implicit CREDIT); v2 adds kind.
                if (p.size != 11 && p.size != 12) return@mapNotNull null
                try {
                    RewardEntry(
                        sessionId = p[0],
                        childId = p[1],
                        creditedMinutes = p[2].toInt(),
                        computedMinutes = p[3].toInt(),
                        score = p[4].toInt(),
                        totalQuestions = p[5].toInt(),
                        firstCorrect = p[6].toInt(),
                        retryCorrect = p[7].toInt(),
                        practice = p[8] == "1",
                        createdAtMs = p[9].toLong(),
                        dayKey = p[10],
                        kind = if (p.size == 12) {
                            try {
                                RewardEntryKind.valueOf(p[11])
                            } catch (e: IllegalArgumentException) {
                                return@mapNotNull null
                            }
                        } else {
                            RewardEntryKind.CREDIT
                        },
                    )
                } catch (e: Exception) {
                    null
                }
            }.toList()
            // Keep the first record per session if storage was ever duplicated.
            return RewardLedger(parsed.distinctBy { it.sessionId })
        }
    }
}
