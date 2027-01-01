package com.kimsh5725.studyreward.domain

import java.net.URLDecoder
import java.net.URLEncoder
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
    fun of(nowMs: Long, config: RewardLedgerConfig = RewardLedgerConfig(), timeZone: TimeZone = TimeZone.getTimeZone("Asia/Seoul")): String {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMs }
        if (cal.get(Calendar.HOUR_OF_DAY) < config.resetHour) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return SimpleDateFormat("yyyy-MM-dd", Locale.KOREAN).apply { this.timeZone = timeZone }
            .format(cal.time)
    }

    /** 0=Monday .. 6=Sunday for the reset-adjusted day (P04 weekday policy). */
    fun weekdayIndex(nowMs: Long, config: RewardLedgerConfig = RewardLedgerConfig(), timeZone: TimeZone = TimeZone.getTimeZone("Asia/Seoul")): Int {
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
    /**
     * PENALTY pool breakdown in seconds (#181, v0.10.42): how much of
     * the penalty came off each pool, so every device deducts the
     * exact same pools once (idempotent by sessionId) instead of
     * re-deriving a waterfall from a possibly stale wallet.
     * [creditedMinutes] of such an entry is only the reward-ledger
     * minutes spent (ceil of [penaltyLedgerSec]); the sub-minute
     * change goes back to the static bonus pool on apply. Legacy
     * PENALTY entries (base-time only, carry-over) have all zeros.
     */
    val penaltyBaseSec: Int = 0,
    val penaltyDeviceBonusSec: Int = 0,
    val penaltyStaticBonusSec: Int = 0,
    val penaltyLedgerSec: Int = 0,
    val penaltyCarriedSec: Int = 0,
    /**
     * Who granted/deducted this (#198): the parent's uid + display
     * name (아빠/엄마) for bonus CREDIT and PENALTY entries. On a
     * parent device the uid is the signed-in account; on a child
     * device it is the parent whose PIN unlocked the session.
     * firestore.rules verify it (auth uid, or a family parent whose
     * parentPins name matches), so it is not a free-form string.
     * Blank for study/spend entries and pre-#198 records.
     */
    val actorUid: String = "",
    val actorName: String = "",
) {
    /** Signed effect on the balance; [creditedMinutes] stays a magnitude. */
    val deltaMinutes: Int
        get() = if (kind == RewardEntryKind.CREDIT) creditedMinutes else -creditedMinutes

    /**
     * Minutes shown to people for this entry (v0.10.210).
     *
     * A #181 PENALTY entry stores only the reward-ledger share in
     * [creditedMinutes]; a penalty that came entirely off the base /
     * bonus pools therefore has creditedMinutes == 0 and used to be
     * listed as "-0분". Display uses the whole breakdown rounded up
     * to a minute (the same rounding as the lock guard):
     * ceil([penaltyTotalSec] / 60). Legacy base-only penalties keep
     * [creditedMinutes]. Balance math must keep using [creditedMinutes]
     * / [deltaMinutes] — never this property.
     */
    val displayMinutes: Int
        get() = if (kind == RewardEntryKind.PENALTY && hasPenaltyBreakdown) {
            (penaltyTotalSec + 59) / 60
        } else {
            creditedMinutes
        }

    /** Total seconds a #181 penalty deducted across every pool. */
    val penaltyTotalSec: Int
        get() = penaltyBaseSec + penaltyDeviceBonusSec +
            penaltyStaticBonusSec + penaltyLedgerSec + penaltyCarriedSec

    /** True for #181 penalties; legacy base-only ones stay audit-only. */
    val hasPenaltyBreakdown: Boolean get() = penaltyTotalSec > 0

    /** Sub-minute change returned to the static pool (ledger ceil). */
    val penaltyChangeSec: Int
        get() = if (penaltyLedgerSec > 0) {
            ((penaltyLedgerSec + 59) / 60) * 60 - penaltyLedgerSec
        } else {
            0
        }

    init {
        require(sessionId.isNotBlank() && '|' !in sessionId && '\n' !in sessionId) { "bad sessionId" }
        require(childId.isNotBlank() && '|' !in childId && '\n' !in childId) { "bad childId" }
        require(creditedMinutes >= 0 && computedMinutes >= creditedMinutes) { "bad minutes" }
        require(score in 0..100) { "score out of range" }
        require(totalQuestions >= 0 && firstCorrect >= 0 && retryCorrect >= 0) { "bad counts" }
        require(!practice || creditedMinutes == 0) { "practice never credits" }
        require(kind == RewardEntryKind.CREDIT || !practice) { "practice is credit-shaped only" }
        require(
            penaltyBaseSec >= 0 && penaltyDeviceBonusSec >= 0 &&
                penaltyStaticBonusSec >= 0 && penaltyLedgerSec >= 0 &&
                penaltyCarriedSec >= 0,
        ) { "bad penalty breakdown" }
        require(kind == RewardEntryKind.PENALTY || penaltyTotalSec == 0) {
            "penalty breakdown is penalty-only"
        }
        require('\n' !in actorUid && '\n' !in actorName) { "bad actor" }
        require(actorUid.length <= 128 && actorName.length <= 40) { "actor too long" }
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
     * Reward-pool balance (CREDIT - SPEND - penalty ledger part).
     * A #181 PENALTY entry's [RewardEntry.creditedMinutes] is exactly
     * the ledger minutes it spent, so it counts here; the other pools
     * are deducted from the wallet by the recorded breakdown, never
     * twice. Legacy PENALTY entries (no breakdown) deducted base time
     * only and stay audit-only, or upgrading would suddenly eat the
     * reward balance a second time.
     */
    fun balanceMinutes(childId: String): Int =
        entries.filter {
            it.childId == childId &&
                (it.kind != RewardEntryKind.PENALTY || it.hasPenaltyBreakdown)
        }.sumOf { it.deltaMinutes }

    fun penaltyMinutes(childId: String): Int =
        entries.filter { it.childId == childId && it.kind == RewardEntryKind.PENALTY }
            .sumOf { it.displayMinutes }

    /** Penalty seconds recorded on [dayKey] ("오늘 벌점" display). */
    fun penaltySecOn(childId: String, dayKey: String): Int =
        entries.filter {
            it.childId == childId && it.dayKey == dayKey &&
                it.kind == RewardEntryKind.PENALTY
        }.sumOf {
            if (it.hasPenaltyBreakdown) it.penaltyTotalSec
            else it.creditedMinutes * 60
        }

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
     * append-only union by sessionId. The Firestore document is
     * create-only (first writer wins), so when the same sessionId
     * exists locally with a different amount — e.g. both devices
     * settled the same day and each recorded its own settle SPEND
     * (2026-12-28: parent remaining time 15분 less than the child's
     * because its local settle entry was larger) — the remote copy
     * is canonical and replaces the local one, so every device
     * converges on the same balance. Returns the merged ledger and
     * how many entries were new or corrected.
     */
    fun mergedWith(remote: List<RewardEntry>): Pair<RewardLedger, Int> {
        val known = entries.map { it.sessionId }.toSet()
        val fresh = remote.filter { it.sessionId !in known }
            .distinctBy { it.sessionId }
        val remoteById = remote.associateBy { it.sessionId }
        var filled = 0
        val upgraded = entries.map { entry ->
            val other = remoteById[entry.sessionId]
            if (other == null) {
                entry
            } else {
                // Same id, different record: adopt the server copy,
                // keeping a local actor name the server lacks (#198).
                // Compare the MERGED result, not the raw server copy:
                // the server actorName stays blank forever, so
                // comparing against it re-counted a fill on every
                // sync and rewrote the ledger each time (Gemini
                // review 2026-12-28).
                val merged = if (other.actorName.isBlank() &&
                    entry.actorName.isNotBlank()
                ) {
                    other.copy(
                        actorUid = entry.actorUid,
                        actorName = entry.actorName,
                    )
                } else {
                    other
                }
                if (merged != entry) filled += 1
                merged
            }
        }
        if (fresh.isEmpty() && filled == 0) return this to 0
        return copy(entries = (upgraded + fresh)
            .sortedBy { it.createdAtMs }) to (fresh.size + filled)
    }

    /** Drop every entry for one child (#197 real delete, local side). */
    fun withoutChild(childId: String): RewardLedger =
        copy(entries = entries.filterNot { it.childId == childId })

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
        actorUid: String = "",
        actorName: String = "",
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
            actorUid = actorUid,
            actorName = actorName,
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
     * Legacy base-time penalty record (pre-#181 shape; kept so old
     * entries and their tests keep their meaning). New penalties go
     * through [penaltyBreakdown].
     */
    fun penalty(
        penaltyId: String,
        childId: String,
        minutes: Int,
        createdAtMs: Long,
        dayKey: String,
    ): CreditResult = debit(penaltyId, childId, minutes, createdAtMs, dayKey, RewardEntryKind.PENALTY)

    /**
     * #181 penalty: deduct from the child's TOTAL time (base +
     * bonus + leftover), never carried to tomorrow. The caller
     * ([TimeWallet.applyPenalty]) already deducted the wallet pools
     * locally; this entry records the per-pool breakdown so other
     * devices deduct the same pools exactly once, and its
     * creditedMinutes (ledger minutes spent) reduces the reward
     * balance on every device through the ledger merge itself.
     */
    fun penaltyBreakdown(
        penaltyId: String,
        childId: String,
        baseSec: Int,
        deviceBonusSec: Int,
        staticBonusSec: Int,
        ledgerSec: Int,
        carriedSec: Int,
        createdAtMs: Long,
        dayKey: String,
        actorUid: String = "",
        actorName: String = "",
    ): CreditResult {
        entries.firstOrNull { it.sessionId == penaltyId }?.let {
            return CreditResult.Duplicate(this, it)
        }
        val totalSec = baseSec + deviceBonusSec + staticBonusSec +
            ledgerSec + carriedSec
        require(totalSec > 0) { "penalty must deduct something" }
        val ledgerMinutes = if (ledgerSec > 0) (ledgerSec + 59) / 60 else 0
        val entry = RewardEntry(
            sessionId = penaltyId,
            childId = childId,
            creditedMinutes = ledgerMinutes,
            computedMinutes = maxOf((totalSec + 59) / 60, ledgerMinutes),
            score = 0,
            totalQuestions = 0,
            firstCorrect = 0,
            retryCorrect = 0,
            practice = false,
            createdAtMs = createdAtMs,
            dayKey = dayKey,
            kind = RewardEntryKind.PENALTY,
            penaltyBaseSec = baseSec,
            penaltyDeviceBonusSec = deviceBonusSec,
            penaltyStaticBonusSec = staticBonusSec,
            penaltyLedgerSec = ledgerSec,
            penaltyCarriedSec = carriedSec,
            actorUid = actorUid,
            actorName = actorName,
        )
        return CreditResult.Credited(copy(entries = entries + entry), entry)
    }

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
        val base = listOf(
            e.sessionId, e.childId, e.creditedMinutes, e.computedMinutes, e.score,
            e.totalQuestions, e.firstCorrect, e.retryCorrect,
            if (e.practice) 1 else 0, e.createdAtMs, e.dayKey, e.kind.name,
        )
        // Breakdown fields ride along only when present, so lines an
        // older build wrote keep their exact shape. Actor fields
        // (#198) append after that, URL-encoded: 14 fields = actor
        // only, 19 = breakdown + actor; 11/12/17 stay legacy shapes.
        var fields: List<Any> = if (e.hasPenaltyBreakdown) {
            base + listOf(
                e.penaltyBaseSec, e.penaltyDeviceBonusSec,
                e.penaltyStaticBonusSec, e.penaltyLedgerSec,
                e.penaltyCarriedSec,
            )
        } else {
            base
        }
        if (e.actorUid.isNotBlank() || e.actorName.isNotBlank()) {
            fields = fields + listOf(
                URLEncoder.encode(e.actorUid, "UTF-8"),
                URLEncoder.encode(e.actorName, "UTF-8"),
            )
        }
        fields.joinToString("|")
    }

    companion object {
        /** Malformed lines are skipped, never fatal: a corrupt line must not wipe the balance. */
        fun deserialize(raw: String?): RewardLedger {
            if (raw.isNullOrBlank()) return RewardLedger()
            val parsed = raw.lineSequence().mapNotNull { line ->
                val p = line.split("|")
                // v1 lines have 11 fields (implicit CREDIT); v2 adds
                // kind; v3 (#181) appends the 5 penalty-breakdown secs;
                // v4 (#198) appends actor uid/name (14 or 19 fields).
                if (p.size !in listOf(11, 12, 14, 17, 19)) {
                    return@mapNotNull null
                }
                val hasBreakdown = p.size == 17 || p.size == 19
                val actorIndex = when (p.size) {
                    14 -> 12
                    19 -> 17
                    else -> -1
                }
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
                        kind = if (p.size >= 12) {
                            try {
                                RewardEntryKind.valueOf(p[11])
                            } catch (e: IllegalArgumentException) {
                                return@mapNotNull null
                            }
                        } else {
                            RewardEntryKind.CREDIT
                        },
                        penaltyBaseSec = if (hasBreakdown) p[12].toInt() else 0,
                        penaltyDeviceBonusSec =
                            if (hasBreakdown) p[13].toInt() else 0,
                        penaltyStaticBonusSec =
                            if (hasBreakdown) p[14].toInt() else 0,
                        penaltyLedgerSec = if (hasBreakdown) p[15].toInt() else 0,
                        penaltyCarriedSec = if (hasBreakdown) p[16].toInt() else 0,
                        actorUid = if (actorIndex >= 0) {
                            URLDecoder.decode(p[actorIndex], "UTF-8")
                        } else {
                            ""
                        },
                        actorName = if (actorIndex >= 0) {
                            URLDecoder.decode(p[actorIndex + 1], "UTF-8")
                        } else {
                            ""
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
