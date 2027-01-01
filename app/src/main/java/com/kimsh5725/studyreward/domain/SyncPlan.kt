package com.kimsh5725.studyreward.domain

/**
 * Firebase sync mapping (pre-connection step).
 *
 * The local append-only stores already are the offline queues:
 * reward ledger entries, usage deltas and lock events. This object
 * turns the not-yet-synced ones into Firestore documents with stable
 * ids, so the actual SDK step only has to execute the plan
 * (create-if-absent per document) and record synced ids. Re-running
 * the plan after a partial upload is safe: ids are deterministic
 * and already-synced ids are filtered out.
 *
 * Paths follow SCREEN_PLAN: families/{familyId}/...
 * Field values are String/Long/Boolean only, matching what the
 * Firestore rules validate.
 */
data class SyncDocument(
    val id: String,
    val path: String,
    val fields: Map<String, Any>,
)

object SyncPlan {

    fun pendingDocuments(
        familyId: String,
        ledger: RewardLedger,
        wallet: TimeWalletState,
        lockEvents: List<LockEvent>,
        deviceId: String,
        syncedIds: Set<String> = emptySet(),
        history: StudyHistory = StudyHistory(),
        includeSettleEntries: Boolean = true,
    ): List<SyncDocument> {
        require(familyId.isNotBlank() && '/' !in familyId) { "bad familyId" }
        val docs = mutableListOf<SyncDocument>()
        for (entry in ledger.entries) {
            // 06:00 settlement is the child device's alone (Gemini
            // review 2026-12-28): Firestore ledger docs are
            // create-only, so a parent that settles first on a stale
            // snapshot would make its wrong amount canonical for
            // every device. The parent still settles locally for
            // display; mergedWith adopts the child's entry when it
            // arrives. Only a paired child device uploads settle-*.
            if (!includeSettleEntries &&
                entry.sessionId.startsWith("settle-")
            ) {
                continue
            }
            val id = "ledger:${entry.sessionId}"
            if (id in syncedIds) continue
            docs += SyncDocument(
                id = id,
                path = "families/$familyId/ledger/${entry.sessionId}",
                fields = mapOf(
                    "childId" to entry.childId,
                    // Rules bind a child device's SPEND to
                    // devices/{deviceId}.authUid, so every ledger doc
                    // carries the uploading device id.
                    "deviceId" to deviceId,
                    "kind" to entry.kind.name.lowercase(),
                    "creditedMinutes" to entry.creditedMinutes.toLong(),
                    "computedMinutes" to entry.computedMinutes.toLong(),
                    "deltaMinutes" to entry.deltaMinutes.toLong(),
                    "score" to entry.score.toLong(),
                    "totalQuestions" to entry.totalQuestions.toLong(),
                    "firstCorrect" to entry.firstCorrect.toLong(),
                    "retryCorrect" to entry.retryCorrect.toLong(),
                    "practice" to entry.practice,
                    "createdAtMs" to entry.createdAtMs,
                    "dayKey" to entry.dayKey,
                    // #181 penalty pool breakdown (0 for other kinds);
                    // the receiving device deducts these exact pools.
                    "penaltyBaseSec" to entry.penaltyBaseSec.toLong(),
                    "penaltyDeviceBonusSec" to
                        entry.penaltyDeviceBonusSec.toLong(),
                    "penaltyStaticBonusSec" to
                        entry.penaltyStaticBonusSec.toLong(),
                    "penaltyLedgerSec" to entry.penaltyLedgerSec.toLong(),
                    "penaltyCarriedSec" to entry.penaltyCarriedSec.toLong(),
                    // #198 actor: which parent granted/deducted.
                    // Rules verify actorUid (auth uid or a family
                    // parent) and actorName against parentPins.
                    "actorUid" to entry.actorUid,
                    "actorName" to entry.actorName,
                ),
            )
        }
        // 문항별 상세 goes right after the ledger (2027-01-02
        // 전수점검): it used to upload last, behind the per-minute
        // usage deltas, so a quota stop mid-round starved it
        // round after round. Newest first so the session the
        // parent is waiting for lands before older backlog.
        // 문항별 상세 + 풀이노트 (v0.10.26): one append-only doc per
        // finished session so a parent device can show every
        // question, both answers and the note strokes. Answers and
        // strokes ride as compact strings (SolutionNote wire form).
        for (record in history.records.sortedByDescending { it.createdAtMs }) {
            val id = "study:${record.sessionId}"
            if (id in syncedIds) continue
            docs += SyncDocument(
                id = id,
                path = "families/$familyId/studyHistory/${record.sessionId}",
                fields = mapOf(
                    "childId" to record.childId,
                    "deviceId" to deviceId,
                    "dayKey" to record.dayKey,
                    "createdAtMs" to record.createdAtMs,
                    "score" to record.score.toLong(),
                    "totalQuestions" to record.totalQuestions.toLong(),
                    "firstCorrect" to record.firstCorrect.toLong(),
                    "retryCorrect" to record.retryCorrect.toLong(),
                    "questionIds" to record.questionIds.joinToString(","),
                    "wrongQuestionIds" to
                        record.wrongQuestionIds.joinToString(","),
                    "firstAnswers" to encodeSyncAnswers(record.firstAnswers),
                    "retryAnswers" to encodeSyncAnswers(record.retryAnswers),
                    "noteStrokes" to limitNoteStrokes(
                        encodeSyncAnswers(record.noteStrokes),
                    ),
                    "creditedMinutes" to record.creditedMinutes.toLong(),
                    "allowanceWon" to record.allowanceWon.toLong(),
                    "perfectBonusMinutes" to record.perfectBonusMinutes.toLong(),
                    "perfectBonusWon" to record.perfectBonusWon.toLong(),
                    "durationSeconds" to record.durationSeconds,
                    "parentCorrectQuestionIds" to
                        record.parentCorrectQuestionIds.joinToString(","),
                    "reportedQuestionIds" to
                        record.reportedQuestionIds.joinToString(","),
                ),
            )
        }
        for (delta in wallet.deltas) {
            val id = "usage:${delta.id}"
            if (id in syncedIds) continue
            docs += SyncDocument(
                id = id,
                path = "families/$familyId/usageLedger/${delta.dayKey}/deltas/${delta.id}",
                fields = mapOf(
                    "childId" to delta.childId,
                    "deviceId" to delta.deviceId,
                    "seq" to delta.seq,
                    "pkg" to delta.pkg,
                    "windowStartMs" to delta.windowStartMs,
                    "windowEndMs" to delta.windowEndMs,
                    "requestedSec" to delta.requestedSec.toLong(),
                    "baseSec" to delta.baseSec.toLong(),
                    "childDeviceSec" to delta.childDeviceSec.toLong(),
                    "deviceCommonSec" to delta.deviceCommonSec.toLong(),
                    "childWideSec" to delta.childWideSec.toLong(),
                    "carriedSec" to delta.carriedSec.toLong(),
                    "insufficientSec" to delta.insufficientSec.toLong(),
                ),
            )
        }
        for (event in lockEvents) {
            val id = "lock:$deviceId:${event.seq}"
            if (id in syncedIds) continue
            docs += SyncDocument(
                id = id,
                path = "families/$familyId/lockLogs/${deviceId}_${event.seq}",
                fields = mapOf(
                    "deviceId" to deviceId,
                    "seq" to event.seq,
                    "atMs" to event.atMs,
                    "type" to event.type.name.lowercase(),
                    "pkg" to event.pkg,
                    "trigger" to event.trigger.name.lowercase(),
                    "recoverMs" to event.recoverMs,
                    "prevHash" to event.prevHash,
                    "hash" to event.hash,
                ),
            )
        }
        return docs
    }

    /**
     * firestore.rules caps `noteStrokes` at 200,000 wire characters. A
     * session with long notes across many questions could exceed that
     * and be rejected forever (PERMISSION_DENIED retried every sync,
     * #19 P2-19). Cut at the last complete `id=value;` boundary so the
     * document always uploads; the rest of the session is kept.
     */
    const val MAX_NOTE_STROKES_WIRE_CHARS = 200_000

    private fun limitNoteStrokes(encoded: String): String {
        if (encoded.length <= MAX_NOTE_STROKES_WIRE_CHARS) return encoded
        val cut = encoded.lastIndexOf(';', MAX_NOTE_STROKES_WIRE_CHARS)
        return if (cut > 0) encoded.substring(0, cut) else ""
    }

    private fun encodeSyncAnswers(answers: Map<String, String>): String =
        answers.entries.joinToString(";") { (id, answer) ->
            "$id=${java.net.URLEncoder.encode(answer, "UTF-8")}"
        }

    fun pendingCount(
        ledger: RewardLedger,
        wallet: TimeWalletState,
        lockEvents: List<LockEvent>,
        syncedIds: Set<String> = emptySet(),
        deviceId: String = "",
        history: StudyHistory = StudyHistory(),
        includeSettleEntries: Boolean = true,
    ): Int {
        var count = 0
        count += history.records.count { "study:${it.sessionId}" !in syncedIds }
        count += ledger.entries.count {
            "ledger:${it.sessionId}" !in syncedIds &&
                (includeSettleEntries ||
                    !it.sessionId.startsWith("settle-"))
        }
        count += wallet.deltas.count { "usage:${it.id}" !in syncedIds }
        count += lockEvents.count { "lock:$deviceId:${it.seq}" !in syncedIds }
        return count
    }
}
