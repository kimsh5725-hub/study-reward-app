package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPlanTest {

    private fun ledger() = RewardLedger().credit(
        sessionId = "s1", childId = "child-1", computedMinutes = 10,
        score = 80, totalQuestions = 10, firstCorrect = 8, retryCorrect = 0,
        practice = false, createdAtMs = 1_000L, dayKey = "2026-12-23",
    ).ledger.spend("spend-2026-12-23-usage-device-1-1", "child-1", 1, 2_000L, "2026-12-23").ledger

    private fun wallet() = TimeWalletState(
        deltas = listOf(
            UsageDelta(
                id = "usage-device-1-1", childId = "child-1", deviceId = "device-1",
                dayKey = "2026-12-23", seq = 1, pkg = "com.example.game",
                windowStartMs = 0, windowEndMs = 60_000, requestedSec = 60,
                baseSec = 60, childDeviceSec = 0, deviceCommonSec = 0, childWideSec = 0,
            ),
        ),
        nextSeq = 2,
    )

    private fun lockEvents() = listOf(
        LockLogChain.next(null, 3_000L, LockEventType.LOCK_ON),
    )

    @Test
    fun mapsLedgerUsageAndLockEventsToFirestorePaths() {
        val docs = SyncPlan.pendingDocuments(
            familyId = "fam-1", ledger = ledger(), wallet = wallet(),
            lockEvents = lockEvents(), deviceId = "device-1",
        )
        assertEquals(4, docs.size)
        assertTrue(docs.any { it.path == "families/fam-1/ledger/s1" })
        assertTrue(
            docs.any {
                it.path == "families/fam-1/usageLedger/2026-12-23/deltas/usage-device-1-1"
            },
        )
        assertTrue(docs.any { it.path == "families/fam-1/lockLogs/device-1_1" })
        val spend = docs.first { it.fields["kind"] == "spend" }
        assertEquals(-1L, spend.fields["deltaMinutes"])
        // Rules bind child SPEND to devices/{deviceId}.authUid.
        assertEquals("device-1", spend.fields["deviceId"])
    }

    @Test
    fun settleEntriesUploadOnlyFromChildDevice() {
        // Gemini review 2026-12-28: create-only ledger docs mean a
        // parent settling first makes its stale amount canonical.
        val withSettle = ledger().spend(
            "settle-child-1-2026-12-22", "child-1", 5, 3_000L,
            "2026-12-22",
        ).ledger
        val parentDocs = SyncPlan.pendingDocuments(
            familyId = "fam-1", ledger = withSettle, wallet = wallet(),
            lockEvents = lockEvents(), deviceId = "parent-1",
            includeSettleEntries = false,
        )
        assertTrue(parentDocs.none { it.path.contains("settle-") })
        val childDocs = SyncPlan.pendingDocuments(
            familyId = "fam-1", ledger = withSettle, wallet = wallet(),
            lockEvents = lockEvents(), deviceId = "device-1",
            includeSettleEntries = true,
        )
        assertTrue(
            childDocs.any {
                it.path == "families/fam-1/ledger/settle-child-1-2026-12-22"
            },
        )
        assertEquals(
            parentDocs.size,
            SyncPlan.pendingCount(
                withSettle, wallet(), lockEvents(), emptySet(),
                "parent-1", includeSettleEntries = false,
            ),
        )
    }

    @Test
    fun syncedIdsAreFilteredForSafeRetry() {
        val all = SyncPlan.pendingDocuments(
            "fam-1", ledger(), wallet(), lockEvents(), "device-1",
        )
        val synced = all.take(2).map { it.id }.toSet()
        val rest = SyncPlan.pendingDocuments(
            "fam-1", ledger(), wallet(), lockEvents(), "device-1", synced,
        )
        assertEquals(all.size - 2, rest.size)
        assertEquals(
            rest.size,
            SyncPlan.pendingCount(ledger(), wallet(), lockEvents(), synced, "device-1"),
        )
    }
}
