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
    ): List<SyncDocument> {
        require(familyId.isNotBlank() && '/' !in familyId) { "bad familyId" }
        val docs = mutableListOf<SyncDocument>()
        for (entry in ledger.entries) {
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

    fun pendingCount(
        ledger: RewardLedger,
        wallet: TimeWalletState,
        lockEvents: List<LockEvent>,
        syncedIds: Set<String> = emptySet(),
        deviceId: String = "",
    ): Int {
        var count = 0
        count += ledger.entries.count { "ledger:${it.sessionId}" !in syncedIds }
        count += wallet.deltas.count { "usage:${it.id}" !in syncedIds }
        count += lockEvents.count { "lock:$deviceId:${it.seq}" !in syncedIds }
        return count
    }
}