package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #196/#197/#198: per-parent PBKDF2 PIN records, the child-mode
 * permission gate, actor fields on bonus/penalty entries, and the
 * local purge helpers behind archived-child hard delete.
 */
class ParentPinActorTest {

    private fun record(
        pin: String = "123456",
        uid: String = "dad-uid",
        name: String = "아빠",
        salt: ByteArray = ByteArray(16) { it.toByte() },
        nowMs: Long = 1_000L,
    ) = ParentPinCrypto.newRecord(
        pin, uid, name, nowMs,
        salt = salt, iterations = ParentPinCrypto.MIN_ITERATIONS,
    )

    @Test
    fun pbkdf2RecordMatchesOnlyItsPin() {
        val dad = record()
        assertTrue(ParentPinCrypto.matches("123456", dad))
        assertFalse(ParentPinCrypto.matches("123457", dad))
        assertFalse(ParentPinCrypto.matches("12345", dad))
        // The stored record is a salted slow hash, not the PIN.
        assertNotEquals("123456", dad.hashHex)
        assertEquals(32, dad.saltHex.length)
        assertEquals(64, dad.hashHex.length)
    }

    @Test
    fun samePinDifferentSaltDifferentHash() {
        val a = record(salt = ByteArray(16) { 1 })
        val b = record(salt = ByteArray(16) { 2 })
        assertNotEquals(a.saltHex, b.saltHex)
        assertNotEquals(a.hashHex, b.hashHex)
        assertTrue(ParentPinCrypto.matches("123456", a))
        assertTrue(ParentPinCrypto.matches("123456", b))
    }

    @Test
    fun eitherParentPinUnlocksAndNamesTheActor() {
        val dad = record(pin = "111111", uid = "dad-uid", name = "아빠")
        val mom = record(
            pin = "222222", uid = "mom-uid", name = "엄마",
            salt = ByteArray(16) { 9 },
        )
        val records = listOf(dad, mom)
        assertEquals("아빠", ParentPinCrypto.matchAny("111111", records)?.actorName)
        assertEquals("엄마", ParentPinCrypto.matchAny("222222", records)?.actorName)
        assertNull(ParentPinCrypto.matchAny("333333", records))
    }

    @Test
    fun changedPinReplacesOldRecord() {
        val old = record(pin = "111111")
        val changed = record(pin = "999999", nowMs = 2_000L)
        val merged = ParentPinCrypto.upsert(listOf(old), changed)
        assertEquals(1, merged.size)
        assertNull(ParentPinCrypto.matchAny("111111", merged))
        assertEquals(
            "dad-uid",
            ParentPinCrypto.matchAny("999999", merged)?.actorUid,
        )
    }

    @Test
    fun encodeDecodeRoundTripAndCorruptLinesSkipped() {
        val dad = record()
        val mom = record(
            pin = "222222", uid = "mom-uid", name = "엄마",
            salt = ByteArray(16) { 9 },
        )
        val raw = ParentPinCrypto.encode(listOf(dad, mom)) + "\ngarbage|line"
        assertEquals(listOf(dad, mom), ParentPinCrypto.decode(raw))
        assertEquals(emptyList<ParentPinRecord>(), ParentPinCrypto.decode(null))
        assertEquals(emptyList<ParentPinRecord>(), ParentPinCrypto.decode(""))
    }

    @Test
    fun serverListRetiresLocalOnlyRecord() {
        // Once a synced parent record exists, the local/shared PIN
        // must not outlive a PIN change or family departure (#198).
        val local = record(
            uid = ParentPinRecord.LOCAL_ACTOR_UID, name = "부모님",
        )
        val dad = record()
        assertEquals(
            listOf(local),
            ParentPinCrypto.mergeServerRecords(listOf(local), emptyList()),
        )
        assertEquals(
            listOf(dad),
            ParentPinCrypto.mergeServerRecords(listOf(local), listOf(dad)),
        )
        // A departed parent's record disappears with the server list.
        val mom = record(
            pin = "222222", uid = "mom-uid", name = "엄마",
            salt = ByteArray(16) { 9 },
        )
        assertEquals(
            listOf(mom),
            ParentPinCrypto.mergeServerRecords(listOf(dad, mom), listOf(mom)),
        )
    }

    @Test
    fun childPermissionGateBlocksOnlyPairedChildWithoutAccessibility() {
        val block = ChildPermissionGate.Decision.BLOCK_ACCESSIBILITY_OFF
        val allow = ChildPermissionGate.Decision.ALLOW
        assertEquals(
            block,
            ChildPermissionGate.decide(
                isChildDevice = true, paired = true,
                accessibilityOn = false, preview = false,
            ),
        )
        assertEquals(
            allow,
            ChildPermissionGate.decide(
                isChildDevice = true, paired = true,
                accessibilityOn = true, preview = false,
            ),
        )
        // Parent preview and unpaired/test devices are not gated.
        assertEquals(
            allow,
            ChildPermissionGate.decide(
                isChildDevice = true, paired = true,
                accessibilityOn = false, preview = true,
            ),
        )
        assertEquals(
            allow,
            ChildPermissionGate.decide(
                isChildDevice = true, paired = false,
                accessibilityOn = false, preview = false,
            ),
        )
        assertEquals(
            allow,
            ChildPermissionGate.decide(
                isChildDevice = false, paired = true,
                accessibilityOn = false, preview = false,
            ),
        )
    }

    private fun entry(
        sessionId: String,
        childId: String = "child-1",
        kind: RewardEntryKind = RewardEntryKind.CREDIT,
        penaltyLedgerSec: Int = 0,
        actorUid: String = "",
        actorName: String = "",
    ) = RewardEntry(
        sessionId = sessionId, childId = childId,
        creditedMinutes = 10, computedMinutes = 10, score = 0,
        totalQuestions = 0, firstCorrect = 0, retryCorrect = 0,
        practice = false, createdAtMs = 1_000L, dayKey = "2026-12-25",
        kind = kind, penaltyLedgerSec = penaltyLedgerSec,
        actorUid = actorUid, actorName = actorName,
    )

    @Test
    fun actorFieldsRoundTripInLedgerSerialization() {
        val bonus = entry(
            "bonus-1", actorUid = "dad-uid", actorName = "아빠",
        )
        val penalty = entry(
            "penalty-1", kind = RewardEntryKind.PENALTY,
            penaltyLedgerSec = 600,
            actorUid = "mom-uid", actorName = "엄마",
        )
        val plain = entry("quiz-1")
        val ledger = RewardLedger(listOf(bonus, penalty, plain))
        val lines = ledger.serialize().lines()
        // 14 = actor only, 19 = penalty breakdown + actor, 12 = legacy.
        assertEquals(14, lines[0].split("|").size)
        assertEquals(19, lines[1].split("|").size)
        assertEquals(12, lines[2].split("|").size)
        assertEquals(ledger, RewardLedger.deserialize(ledger.serialize()))
    }

    @Test
    fun legacyLedgerLinesStillLoadWithoutActor() {
        val legacy11 = "s9|child-1|12|12|80|10|7|1|0|1000|2026-12-23"
        val legacy17 =
            "p9|child-1|5|5|0|0|0|0|0|1000|2026-12-23|PENALTY|300|0|0|0|0"
        val restored = RewardLedger.deserialize("$legacy11\n$legacy17")
        assertEquals(2, restored.entries.size)
        assertTrue(restored.entries.all { it.actorUid.isEmpty() })
        assertTrue(restored.entries.all { it.actorName.isEmpty() })
    }

    @Test
    fun mergeFillsActorFromRemoteCopy() {
        val local = RewardLedger(listOf(entry("bonus-1")))
        val remote = listOf(
            entry("bonus-1", actorUid = "dad-uid", actorName = "아빠"),
        )
        val (merged, fresh) = local.mergedWith(remote)
        // No new entry, but the actor fill counts as a change so
        // callers refresh the history screen.
        assertEquals(1, fresh)
        assertEquals("아빠", merged.entries.single().actorName)
        assertEquals("dad-uid", merged.entries.single().actorUid)
    }

    @Test
    fun syncPlanCarriesActorFieldsForRulesValidation() {
        val ledger = RewardLedger(
            listOf(entry("bonus-1", actorUid = "dad-uid", actorName = "아빠")),
        )
        val docs = SyncPlan.pendingDocuments(
            familyId = "fam-1", ledger = ledger,
            wallet = TimeWalletState(), lockEvents = emptyList(),
            deviceId = "device-1",
        )
        val doc = docs.single { it.path.endsWith("ledger/bonus-1") }
        assertEquals("dad-uid", doc.fields["actorUid"])
        assertEquals("아빠", doc.fields["actorName"])
    }

    @Test
    fun withoutChildPurgesOnlyThatChild() {
        val ledger = RewardLedger(
            listOf(
                entry("a", childId = "child-1"),
                entry("b", childId = "child-2"),
            ),
        )
        assertEquals(
            listOf("b"),
            ledger.withoutChild("child-1").entries.map { it.sessionId },
        )
        assertEquals(ledger, ledger.withoutChild("nobody"))
    }

    @Test
    fun pairedChildDeviceWaitsForSyncInsteadOfInventingPin() {
        // New paired tablet, empty PIN cache: wait for the parents'
        // records, never set a local-only PIN (2026-12-30).
        assertEquals(
            ParentPinSetupPolicy.GateAction.WAIT_FOR_SYNC,
            ParentPinSetupPolicy.gateAction(
                pinSet = false, pairedChildDevice = true,
            ),
        )
        assertEquals(
            ParentPinSetupPolicy.GateAction.VERIFY,
            ParentPinSetupPolicy.gateAction(
                pinSet = true, pairedChildDevice = true,
            ),
        )
        // Parent device / unpaired test device still sets its PIN.
        assertEquals(
            ParentPinSetupPolicy.GateAction.SET_OWN_PIN,
            ParentPinSetupPolicy.gateAction(
                pinSet = false, pairedChildDevice = false,
            ),
        )
        // Missing records are explained as sync, not a wrong PIN.
        assertTrue(
            ParentPinSetupPolicy.missingRecordsMessage(true)
                .contains("틀린 게 아니에요"),
        )
        assertTrue(
            ParentPinSetupPolicy.missingRecordsMessage(false)
                .contains("틀린 게 아니에요"),
        )
    }
}
