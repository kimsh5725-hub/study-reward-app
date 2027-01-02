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
 *  - usage/{deviceId}: plain per-minute spend (SPEND ledger +
 *    usage deltas), throttled to one hint per [USAGE_THROTTLE_MS].
 */
object SignalPolicy {

    const val USAGE_THROTTLE_MS = 5 * 60_000L

    enum class Channel { POLICY, EVENT, USAGE }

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
     * single RTDB write per round): an immediate event wins over
     * plain spend in the same round, and that event hint also
     * covers the spend, so the caller resets the usage throttle.
     */
    fun classify(
        docIds: List<String>,
        ledgerKinds: Map<String, String>,
        isParent: Boolean,
    ): PublishDecision? {
        var sawSpend = false
        var sawStudy = false
        var sawLock = false
        var sawReward = false
        for (id in docIds) {
            when {
                id.startsWith("study:") -> sawStudy = true
                id.startsWith("lock:") -> sawLock = true
                id.startsWith("usage:") -> sawSpend = true
                id.startsWith("ledger:") -> {
                    val kind = ledgerKinds[id]?.lowercase()
                    // SPEND is the per-minute drain; every other
                    // ledger kind (credit bonus, penalty, settle,
                    // allowance, ...) is an event the other side
                    // should see at once.
                    if (kind == "spend") sawSpend = true
                    else sawReward = true
                }
            }
        }
        val eventChannel =
            if (isParent) Channel.POLICY else Channel.EVENT
        return when {
            sawReward -> PublishDecision(eventChannel, true, "ledger")
            sawStudy -> PublishDecision(eventChannel, true, "study")
            sawLock -> PublishDecision(eventChannel, true, "lock")
            sawSpend -> PublishDecision(
                if (isParent) Channel.POLICY else Channel.USAGE,
                false, "usage",
            )
            else -> null
        }
    }

    /**
     * Whether a spend hint may go out now. Immediate events always
     * may; spend hints are at most one per [USAGE_THROTTLE_MS] per
     * publishing device. A throttled spend hint is not dropped: the
     * caller remembers it as pending and flushes it on the first
     * upload round after the window, even if that round is empty.
     */
    fun mayPublish(
        decision: PublishDecision,
        lastUsageSignalMs: Long,
        nowMs: Long,
    ): Boolean {
        if (decision.immediate) return true
        if (lastUsageSignalMs <= 0L) return true
        // Clock moved backwards: do not let a future stamp mute
        // spend hints for longer than one window.
        if (lastUsageSignalMs > nowMs + USAGE_THROTTLE_MS) return true
        return nowMs - lastUsageSignalMs >= USAGE_THROTTLE_MS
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
