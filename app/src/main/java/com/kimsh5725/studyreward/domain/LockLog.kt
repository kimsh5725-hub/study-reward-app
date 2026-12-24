package com.kimsh5725.studyreward.domain

import java.security.MessageDigest

/**
 * Append-only lock event log with a hash chain (DESIGN.md §9.10).
 *
 * Notification arrivals are deliberately not an event type: only actual
 * foreground transitions are recorded (SCREEN_PLAN.md §6.8). The sequence
 * number + heartbeat let the parent timeline show "확인 불가 구간" instead
 * of silently treating a gap as normal. Server upload (families/{id}/
 * lockLogs) comes with the Firebase step; until then events queue locally
 * in this serialized form.
 */
enum class LockEventType {
    LOCK_ON, LOCK_OFF, GUARD_ESCAPED, BLOCKED_APP,
    SETTINGS_ATTEMPT, PERM_REVOKED, HEARTBEAT, CLOCK_JUMP, UNVERIFIABLE_GAP,
    ADMIN_ENABLED, ADMIN_DISABLED,
}

data class LockEvent(
    val seq: Long,
    val atMs: Long,
    val type: LockEventType,
    val pkg: String = "",
    val trigger: GuardTrigger = GuardTrigger.OTHER,
    val recoverMs: Long = -1,
    val prevHash: String = "",
    val hash: String = "",
) {
    fun serialize(): String =
        listOf(seq, atMs, type.name, pkg, trigger.name, recoverMs, prevHash, hash)
            .joinToString("|")

    companion object {
        fun parse(line: String): LockEvent? {
            val p = line.split("|")
            if (p.size != 8) return null
            return try {
                LockEvent(
                    seq = p[0].toLong(), atMs = p[1].toLong(),
                    type = LockEventType.valueOf(p[2]), pkg = p[3],
                    trigger = GuardTrigger.valueOf(p[4]),
                    recoverMs = p[5].toLong(), prevHash = p[6], hash = p[7],
                )
            } catch (e: Exception) {
                null
            }
        }
    }
}

object LockLogChain {
    fun hashOf(event: LockEvent): String {
        val body = listOf(
            event.seq, event.atMs, event.type.name, event.pkg,
            event.trigger.name, event.recoverMs, event.prevHash,
        ).joinToString("|")
        return MessageDigest.getInstance("SHA-256").digest(body.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    /** Next event chained onto [prev] (null for the first event). */
    fun next(
        prev: LockEvent?,
        atMs: Long,
        type: LockEventType,
        pkg: String = "",
        trigger: GuardTrigger = GuardTrigger.OTHER,
        recoverMs: Long = -1,
    ): LockEvent {
        val draft = LockEvent(
            seq = (prev?.seq ?: 0) + 1,
            atMs = atMs, type = type, pkg = pkg,
            trigger = trigger, recoverMs = recoverMs,
            prevHash = prev?.hash ?: "",
        )
        return draft.copy(hash = hashOf(draft))
    }

    /** False if any event was edited, removed, or reordered. */
    fun verify(events: List<LockEvent>): Boolean =
        events.isEmpty() || verifyFrom(events, events.first().seq, events.first().prevHash)

    /**
     * Verify a queue whose tail was trimmed at 500 events (#17 P2-17).
     * [prunedUpToSeq]/[prunedUpToHash] are the last event dropped from
     * the head (0/"" when nothing was dropped), so the kept list must
     * continue exactly after it. Removing the first kept event after a
     * trim now fails the check (the old head-anchored check could not
     * detect that).
     */
    fun verifyWithAnchor(
        events: List<LockEvent>,
        prunedUpToSeq: Long,
        prunedUpToHash: String,
    ): Boolean {
        if (events.isEmpty()) return true
        if (events.first().seq != prunedUpToSeq + 1) return false
        return verifyFrom(events, prunedUpToSeq + 1, prunedUpToHash)
    }

    /**
     * Verify a queue whose head was trimmed after upload: the first kept
     * event anchors at ([startSeq], [startPrevHash]) instead of seq 1, so
     * a legitimately trimmed queue does not read as tampering, while edits
     * or removals inside the kept range still break the chain.
     */
    fun verifyFrom(events: List<LockEvent>, startSeq: Long, startPrevHash: String): Boolean {
        var expectedSeq = startSeq
        var expectedPrevHash = startPrevHash
        for (event in events) {
            if (event.seq != expectedSeq) return false
            if (event.prevHash != expectedPrevHash) return false
            if (event.hash != hashOf(event)) return false
            expectedSeq = event.seq + 1
            expectedPrevHash = event.hash
        }
        return true
    }
}
