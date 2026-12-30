package com.kimsh5725.studyreward.domain

/**
 * Shared charge-rate gate (2026-12-30 critical: remaining time
 * drained ~30s per real second). Every metering path (child-home
 * tick, guard service) must pass through here, so no combination
 * of duplicate ticks, extra activity instances, preview renders
 * or remainder backlogs can charge more seconds than real
 * elapsed time. The baseline is process-wide and monotonic
 * (elapsedRealtime), never wall clock.
 */
object ChargeGate {
    private var lastChargedElapsedMs = 0L
    private var tickGeneration = 0

    /** Newest child-home tick wins; older ticks must not charge. */
    @Synchronized
    fun claimTick(): Int {
        tickGeneration += 1
        return tickGeneration
    }

    @Synchronized
    fun isCurrentTick(generation: Int): Boolean =
        generation == tickGeneration

    /**
     * Seconds of [requestedSec] that may be charged at monotonic
     * [nowElapsedMs]. Total charged across all callers never
     * exceeds real elapsed time since the first charge. A first
     * charge (or a reboot resetting the monotonic clock) may
     * charge at most [firstChargeCapSec] so a stale backlog can
     * never flush in one burst.
     */
    @Synchronized
    fun chargeableSeconds(
        nowElapsedMs: Long,
        requestedSec: Int,
        firstChargeCapSec: Int = 5,
    ): Int {
        if (requestedSec <= 0) return 0
        if (lastChargedElapsedMs == 0L || nowElapsedMs < lastChargedElapsedMs) {
            val allowed = minOf(requestedSec, firstChargeCapSec)
            lastChargedElapsedMs = nowElapsedMs
            return allowed
        }
        val elapsedSec = ((nowElapsedMs - lastChargedElapsedMs) / 1000L)
            .toInt().coerceAtLeast(0)
        val allowed = minOf(requestedSec, elapsedSec)
        if (allowed > 0) {
            lastChargedElapsedMs += allowed * 1000L
        }
        return allowed
    }

    @Synchronized
    fun resetForTest() {
        lastChargedElapsedMs = 0L
        tickGeneration = 0
    }
}
