package com.kimsh5725.studyreward.domain

/**
 * RTDB hint-signal policy (v0.10.215): the signal is only a hint
 * that new Firestore data exists; the ledger / calculation /
 * polling paths stay exactly as they were, so a lost signal only
 * costs latency until the next poll, never correctness.
 *
 * Channels under /dapulgo_sync/v1/families/{familyId}/signal/
 * (a namespace that cannot collide with the dalto app's tree):
 *  - policy: parent-side events (bonus/penalty ledger, allowed
 *    apps, lock switch) -- published immediately.
 *  - event/{deviceId}: child lock transitions, study completion
 *    and reward ledger entries -- published immediately.
 *
 * Plain time spend (SPEND ledger + usage deltas) publishes NO
 * hint (v0.10.216, user decision): the parent only reads the
 * remaining time on the home screen, so home entry / foreground
 * return fetches the latest value behind a "싱크 중…" display
 * instead of waking the parent app every few minutes for a
 * figure nobody is looking at. Every other event stays
 * immediate. (The v0.10.215 usage/{deviceId} node is left in the
 * rules unused; old builds may still write it and receivers
 * ignore it.)
 */
object SignalPolicy {

    enum class Channel { POLICY, EVENT }

    /** What one finished upload round should publish, if anything. */
    data class PublishDecision(
        val channel: Channel,
        /** True for an immediate event, false for throttled spend. */
        val immediate: Boolean,
        /** Signal kind string carried in the payload. */
        val kind: String,
    )

    /**
     * Classify the documents that actually landed in one upload
     * round (created or already present). [docIds] are SyncPlan ids
     * ("ledger:...", "usage:...", "study:...", "lock:...") and
     * [ledgerKinds] maps a ledger doc id to its kind field
     * ("credit"/"penalty"/"spend"/...). Returns null when the round
     * carried nothing worth a hint.
     *
     * One round publishes at most one hint (the caller sends a
     * single RTDB write per round). A round carrying only plain
     * spend publishes nothing; spend riding along with an event
     * is covered by that event's hint.
     */
    fun classify(
        docIds: List<String>,
        ledgerKinds: Map<String, String>,
        isParent: Boolean,
    ): PublishDecision? {
        var sawStudy = false
        var sawLock = false
        var sawReward = false
        for (id in docIds) {
            when {
                id.startsWith("study:") -> sawStudy = true
                id.startsWith("lock:") -> sawLock = true
                // usage: plain spend -- no hint (see class doc).
                id.startsWith("usage:") -> Unit
                id.startsWith("ledger:") -> {
                    val kind = ledgerKinds[id]?.lowercase()
                    // SPEND is the per-minute drain; every other
                    // ledger kind (credit bonus, penalty, settle,
                    // allowance, ...) is an event the other side
                    // should see at once.
                    if (kind != "spend") sawReward = true
                }
            }
        }
        val eventChannel =
            if (isParent) Channel.POLICY else Channel.EVENT
        return when {
            sawReward -> PublishDecision(eventChannel, true, "ledger")
            sawStudy -> PublishDecision(eventChannel, true, "study")
            sawLock -> PublishDecision(eventChannel, true, "lock")
            else -> null
        }
    }

    /**
     * Receiver-side dedupe: a hint is fresh when its (atMs, seq)
     * pair is strictly after the last one applied from the same
     * sender. atMs is the RTDB server timestamp, so sender clock
     * skew cannot reorder hints; seq breaks same-millisecond ties
     * from one sender. Own hints are filtered by the caller.
     */
    fun isFresh(
        atMs: Long,
        seq: Long,
        lastAtMs: Long,
        lastSeq: Long,
    ): Boolean {
        if (atMs <= 0L) return false
        if (atMs != lastAtMs) return atMs > lastAtMs
        return seq > lastSeq
    }
}
