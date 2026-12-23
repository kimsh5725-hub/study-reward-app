package com.kimsh5725.studyreward.domain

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
) {
    init {
        require(dailyCapMinutes == null || dailyCapMinutes >= 0) { "dailyCapMinutes must be >= 0" }
        require(recentLimit > 0) { "recentLimit must be > 0" }
    }
}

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
) {
    init {
        require(sessionId.isNotBlank() && '|' !in sessionId && '\n' !in sessionId) { "bad sessionId" }
        require(childId.isNotBlank() && '|' !in childId && '\n' !in childId) { "bad childId" }
        require(creditedMinutes >= 0 && computedMinutes >= creditedMinutes) { "bad minutes" }
        require(score in 0..100) { "score out of range" }
        require(totalQuestions >= 0 && firstCorrect >= 0 && retryCorrect >= 0) { "bad counts" }
        require(!practice || creditedMinutes == 0) { "practice never credits" }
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

    fun balanceMinutes(childId: String): Int =
        entries.filter { it.childId == childId }.sumOf { it.creditedMinutes }

    fun creditedOn(childId: String, dayKey: String): Int =
        entries.filter { it.childId == childId && it.dayKey == dayKey }.sumOf { it.creditedMinutes }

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
        val credited = when {
            practice -> 0
            config.dailyCapMinutes == null -> computedMinutes
            else -> minOf(
                computedMinutes,
                (config.dailyCapMinutes - creditedOn(childId, dayKey)).coerceAtLeast(0),
            )
        }
        val entry = RewardEntry(
            sessionId = sessionId,
            childId = childId,
            creditedMinutes = credited,
            computedMinutes = computedMinutes,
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

    fun serialize(): String = entries.joinToString("\n") { e ->
        listOf(
            e.sessionId, e.childId, e.creditedMinutes, e.computedMinutes, e.score,
            e.totalQuestions, e.firstCorrect, e.retryCorrect,
            if (e.practice) 1 else 0, e.createdAtMs, e.dayKey,
        ).joinToString("|")
    }

    companion object {
        /** Malformed lines are skipped, never fatal: a corrupt line must not wipe the balance. */
        fun deserialize(raw: String?): RewardLedger {
            if (raw.isNullOrBlank()) return RewardLedger()
            val parsed = raw.lineSequence().mapNotNull { line ->
                val p = line.split("|")
                if (p.size != 11) return@mapNotNull null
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
