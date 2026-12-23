package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockLogTest {

    private fun chain(): List<LockEvent> {
        val e1 = LockLogChain.next(null, 1_000, LockEventType.LOCK_ON)
        val e2 = LockLogChain.next(
            e1, 2_000, LockEventType.GUARD_ESCAPED,
            pkg = "com.game", trigger = GuardTrigger.NOTIFICATION_CLICK, recoverMs = 2_500,
        )
        val e3 = LockLogChain.next(e2, 3_000, LockEventType.LOCK_OFF)
        return listOf(e1, e2, e3)
    }

    @Test
    fun chainVerifiesAndSequences() {
        val events = chain()
        assertTrue(LockLogChain.verify(events))
        assertEquals(listOf(1L, 2L, 3L), events.map { it.seq })
    }

    @Test
    fun editedEventBreaksChain() {
        val events = chain().toMutableList()
        events[1] = events[1].copy(pkg = "com.other")
        assertFalse(LockLogChain.verify(events))
    }

    @Test
    fun removedEventBreaksChain() {
        val events = chain()
        assertFalse(LockLogChain.verify(listOf(events[0], events[2])))
    }

    @Test
    fun trimmedQueueStillVerifiesFromAnchor() {
        val events = chain()
        val trimmed = events.drop(1)
        assertTrue(LockLogChain.verify(trimmed))
        assertTrue(
            LockLogChain.verifyFrom(trimmed, trimmed.first().seq, trimmed.first().prevHash),
        )
        assertFalse(LockLogChain.verifyFrom(trimmed, 1, ""))
    }

    @Test
    fun serializeRoundTrip() {
        for (event in chain()) {
            assertEquals(event, LockEvent.parse(event.serialize()))
        }
    }
}
