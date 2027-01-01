package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RewardLedgerTest {

    private fun credit(
        ledger: RewardLedger,
        sessionId: String = "s1",
        childId: String = "child-1",
        minutes: Int = 15,
        practice: Boolean = false,
        dayKey: String = "2026-12-23",
        config: RewardLedgerConfig = RewardLedgerConfig(),
    ) = ledger.credit(
        sessionId = sessionId, childId = childId, computedMinutes = minutes,
        score = 80, totalQuestions = 10, firstCorrect = 7, retryCorrect = 1,
        practice = practice, createdAtMs = 1_000L, dayKey = dayKey, config = config,
    )

    @Test
    fun creditAddsToChildBalanceOnly() {
        val result = credit(RewardLedger())
        assertTrue(result is RewardLedger.CreditResult.Credited)
        assertEquals(15, result.ledger.balanceMinutes("child-1"))
        assertEquals(0, result.ledger.balanceMinutes("child-2"))
    }

    @Test
    fun sameSessionNeverCreditsTwice() {
        val first = credit(RewardLedger())
        val second = credit(first.ledger)
        assertTrue(second is RewardLedger.CreditResult.Duplicate)
        assertEquals(15, second.ledger.balanceMinutes("child-1"))
        assertEquals(1, second.ledger.entries.size)
    }

    @Test
    fun practiceIsRecordedButCreditsNothing() {
        val result = credit(RewardLedger(), minutes = 0, practice = true)
        assertEquals(0, result.ledger.balanceMinutes("child-1"))
        assertEquals(1, result.ledger.entries.size)
        assertTrue(result.entry.practice)
    }

    @Test
    fun dailyCapLimitsCreditWithoutChangingStructure() {
        val config = RewardLedgerConfig(dailyCapMinutes = 20)
        val first = credit(RewardLedger(), sessionId = "s1", minutes = 15, config = config)
        val second = credit(first.ledger, sessionId = "s2", minutes = 15, config = config)
        assertEquals(5, second.entry.creditedMinutes)
        assertEquals(15, second.entry.computedMinutes)
        assertEquals(20, second.ledger.balanceMinutes("child-1"))
        val nextDay = credit(second.ledger, sessionId = "s3", minutes = 15, dayKey = "2026-12-24", config = config)
        assertEquals(15, nextDay.entry.creditedMinutes)
    }

    @Test
    fun serializeRoundTripAndCorruptLinesSkipped() {
        val ledger = credit(RewardLedger()).ledger
        val restored = RewardLedger.deserialize(ledger.serialize() + "\nbroken|line\n" + ledger.serialize())
        assertEquals(1, restored.entries.size)
        assertEquals(15, restored.balanceMinutes("child-1"))
        assertEquals(0, RewardLedger.deserialize(null).entries.size)
        assertEquals(0, RewardLedger.deserialize("").entries.size)
    }

    @Test
    fun spendIsIdempotentAndClampedToBalance() {
        val credited = credit(RewardLedger(), minutes = 15).ledger
        val spent = credited.spend("sp1", "child-1", 20, 2_000L, "2026-12-23")
        assertEquals(15, spent.entry.creditedMinutes)
        assertEquals(20, spent.entry.computedMinutes)
        assertEquals(0, spent.ledger.balanceMinutes("child-1"))
        val again = spent.ledger.spend("sp1", "child-1", 20, 3_000L, "2026-12-23")
        assertTrue(again is RewardLedger.CreditResult.Duplicate)
        assertEquals(15, spent.ledger.spentOn("child-1", "2026-12-23"))
        assertEquals(15, spent.ledger.creditedOn("child-1", "2026-12-23"))
    }

    @Test
    fun penaltyDisplayMinutesCoversAllPoolsWhileBalanceKeepsLedgerOnly() {
        // 2027-01-01 v0.10.210: a penalty deducted only from the
        // base/bonus pools stores creditedMinutes 0 (ledger share is
        // 0) and used to display as "-0분". displayMinutes/penaltyMinutes
        // show ceil(penaltyTotalSec / 60) while the balance math stays
        // on creditedMinutes/deltaMinutes.
        val ledger = RewardLedger().penaltyBreakdown(
            penaltyId = "penalty-child-1-1000", childId = "child-1",
            baseSec = 600, deviceBonusSec = 60, staticBonusSec = 300,
            ledgerSec = 0, carriedSec = 0,
            createdAtMs = 1000, dayKey = "2027-01-01",
        ).ledger
        val entry = ledger.entries.single()
        assertEquals(0, entry.creditedMinutes)
        assertEquals(16, entry.displayMinutes) // ceil(960 / 60)
        assertEquals(16, ledger.penaltyMinutes("child-1"))
        assertEquals(0, ledger.balanceMinutes("child-1"))
        // Partial ledger share: ceil over the WHOLE deduction, not
        // just the ledger minutes (ceil(61/60)=2 vs ceil(182/60)=4).
        val mixed = ledger.penaltyBreakdown(
            penaltyId = "penalty-child-1-2000", childId = "child-1",
            baseSec = 60, deviceBonusSec = 0, staticBonusSec = 60,
            ledgerSec = 61, carriedSec = 0,
            createdAtMs = 2000, dayKey = "2027-01-01",
        ).ledger
        val mixedEntry = mixed.entries.last()
        assertEquals(2, mixedEntry.creditedMinutes)
        assertEquals(4, mixedEntry.displayMinutes)
        assertEquals(20, mixed.penaltyMinutes("child-1"))
        // Balance still deducts only the ledger share (0 - 2).
        assertEquals(-2, mixed.balanceMinutes("child-1"))
        // Recomputed after persistence too.
        val restored = RewardLedger.deserialize(mixed.serialize())
        assertEquals(4, restored.entries.last().displayMinutes)
        assertEquals(20, restored.penaltyMinutes("child-1"))
    }

    @Test
    fun legacyPenaltyIsAuditOnlyAndDoesNotDoubleDeductRewardBalance() {
        // Legacy base-time penalty: the PENALTY entry is the audit
        // trail only, so the reward balance is unchanged even after
        // the #181 upgrade.
        val credited = credit(RewardLedger(), minutes = 10).ledger
        val penalised = credited.penalty("pen1", "child-1", 25, 2_000L, "2026-12-23").ledger
        assertEquals(10, penalised.balanceMinutes("child-1"))
        assertEquals(25, penalised.penaltyMinutes("child-1"))
        // Legacy base-only penalty keeps creditedMinutes as its display.
        assertEquals(25, penalised.entries.last().displayMinutes)
        val restored = RewardLedger.deserialize(penalised.serialize())
        assertEquals(10, restored.balanceMinutes("child-1"))
        assertEquals(25, restored.penaltyMinutes("child-1"))
        assertEquals(RewardEntryKind.PENALTY, restored.entries.last().kind)
    }

    @Test
    fun legacyElevenFieldLinesStillLoadAsCredit() {
        val legacy = "s9|child-1|12|12|80|10|7|1|0|1000|2026-12-23"
        val restored = RewardLedger.deserialize(legacy)
        assertEquals(12, restored.balanceMinutes("child-1"))
        assertEquals(RewardEntryKind.CREDIT, restored.entries.single().kind)
    }

    @Test
    fun dayKeyHonoursResetHour() {
        val tz = java.util.TimeZone.getTimeZone("Asia/Seoul")
        val cal = java.util.Calendar.getInstance(tz).apply {
            set(2026, 11, 24, 5, 30, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        // 05:30 is before the 06:00 reset, so it belongs to the 23rd.
        assertEquals("2026-12-23", RewardDayKey.of(cal.timeInMillis, timeZone = tz))
        cal.set(java.util.Calendar.HOUR_OF_DAY, 6)
        assertEquals("2026-12-24", RewardDayKey.of(cal.timeInMillis, timeZone = tz))
        // 2026-12-23 is a Wednesday -> Monday-based index 2.
        cal.set(2026, 11, 23, 12, 0, 0)
        assertEquals(2, RewardDayKey.weekdayIndex(cal.timeInMillis, timeZone = tz))
    }

    @Test
    fun mergedWithAppendsOnlyNewRemoteEntries() {
        val local = RewardLedger().credit(
            "quiz-1", "child-1", 30, 100, 10, 10, 0,
            practice = false, createdAtMs = 1000, dayKey = "2026-12-24",
        ).ledger
        val remote = listOf(
            local.entries.single(),
            RewardEntry(
                sessionId = "bonus-1", childId = "child-1",
                creditedMinutes = 5, computedMinutes = 5, score = 0,
                totalQuestions = 0, firstCorrect = 0, retryCorrect = 0,
                practice = false, createdAtMs = 2000,
                dayKey = "2026-12-24",
            ),
        )
        val (merged, fresh) = local.mergedWith(remote)
        assertEquals(1, fresh)
        assertEquals(35, merged.balanceMinutes("child-1"))
        val (again, freshAgain) = merged.mergedWith(remote)
        assertEquals(0, freshAgain)
        assertEquals(merged, again)
    }

    @Test
    fun mergedWithAdoptsServerCopyWhenAmountsDiverge() {
        // 2026-12-28: both devices settled the same day; the parent
        // recorded a larger settle SPEND locally, the child's smaller
        // entry reached Firestore first, and the parent's remaining
        // time stayed 15 minutes below the child's forever because
        // the local copy won every merge.
        val local = RewardLedger(
            listOf(
                RewardEntry(
                    sessionId = "lesson-1", childId = "child-1",
                    creditedMinutes = 15, computedMinutes = 15, score = 0,
                    totalQuestions = 0, firstCorrect = 0, retryCorrect = 0,
                    practice = false, createdAtMs = 1000,
                    dayKey = "2026-12-28",
                ),
                RewardEntry(
                    sessionId = "settle-child-1-2026-12-27",
                    childId = "child-1",
                    creditedMinutes = 15, computedMinutes = 15, score = 0,
                    totalQuestions = 0, firstCorrect = 0, retryCorrect = 0,
                    practice = false, createdAtMs = 2000,
                    dayKey = "2026-12-27", kind = RewardEntryKind.SPEND,
                ),
            ),
        )
        assertEquals(0, local.balanceMinutes("child-1"))
        val remote = listOf(
            local.entries[0],
            local.entries[1].copy(creditedMinutes = 0, computedMinutes = 0),
        )
        val (merged, changed) = local.mergedWith(remote)
        assertEquals(1, changed)
        assertEquals(15, merged.balanceMinutes("child-1"))
        val (again, changedAgain) = merged.mergedWith(remote)
        assertEquals(0, changedAgain)
        assertEquals(merged, again)
    }

    @Test
    fun mergedWithActorNameFillIsIdempotent() {
        // Gemini review 2026-12-28: the server copy's actorName
        // stays blank, so comparing against it re-counted a fill
        // (and rewrote the ledger) on every sync.
        val local = RewardLedger(
            listOf(
                RewardEntry(
                    sessionId = "bonus-1", childId = "child-1",
                    creditedMinutes = 10, computedMinutes = 10, score = 0,
                    totalQuestions = 0, firstCorrect = 0, retryCorrect = 0,
                    practice = false, createdAtMs = 1000,
                    dayKey = "2026-12-28",
                    actorUid = "parent-uid", actorName = "아빠",
                ),
            ),
        )
        val remote = listOf(
            local.entries.single().copy(
                creditedMinutes = 15, computedMinutes = 15,
                actorUid = "", actorName = "",
            ),
        )
        val (merged, changed) = local.mergedWith(remote)
        assertEquals(1, changed)
        assertEquals(15, merged.balanceMinutes("child-1"))
        assertEquals("아빠", merged.entries.single().actorName)
        val (again, changedAgain) = merged.mergedWith(remote)
        assertEquals(0, changedAgain)
        assertEquals(merged, again)
    }

    @Test
    fun deserializeDropsNegativeAndUnknownKind() {
        // v0.10.40 ledger parsing defense: a corrupt/foreign line
        // must be dropped, never crash or mint free minutes.
        val raw = listOf(
            "ok|child-1|10|10|80|10|7|1|0|1000|2026-12-23|CREDIT",
            "neg|child-1|-50|-50|0|0|0|0|0|1000|2026-12-23|CREDIT",
            "unk|child-1|50|50|0|0|0|0|0|1000|2026-12-23|BONUS",
            "spendneg|child-1|-5|-5|0|0|0|0|0|1000|2026-12-23|SPEND",
        ).joinToString("\n")
        val ledger = RewardLedger.deserialize(raw)
        assertEquals(1, ledger.entries.size)
        assertEquals(10, ledger.balanceMinutes("child-1"))
    }
}
