package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockLogAnchorTest {

    private fun chain(count: Int): List<LockEvent> {
        var prev: LockEvent? = null
        val out = mutableListOf<LockEvent>()
        repeat(count) { i ->
            val next = LockLogChain.next(prev, atMs = i.toLong(), type = LockEventType.HEARTBEAT)
            out += next
            prev = next
        }
        return out
    }

    @Test
    fun trimmedQueueVerifiesAgainstPrunedHead() {
        val all = chain(502)
        val kept = all.takeLast(500)
        val lastPruned = all[all.size - kept.size - 1]
        assertTrue(
            LockLogChain.verifyWithAnchor(kept, lastPruned.seq, lastPruned.hash),
        )
        // Dropping the first kept event after a trim is detected.
        assertFalse(
            LockLogChain.verifyWithAnchor(kept.drop(1), lastPruned.seq, lastPruned.hash),
        )
        // Un-trimmed queue anchors at (0, "").
        assertTrue(LockLogChain.verifyWithAnchor(all.take(3), 0L, ""))
        assertFalse(LockLogChain.verifyWithAnchor(all.drop(1).take(3), 0L, ""))
    }
}
