package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalPolicyTest {

    @Test
    fun `parent bonus ledger is an immediate policy event`() {
        val decision = SignalPolicy.classify(
            listOf("ledger:bonus-1"),
            mapOf("ledger:bonus-1" to "credit"),
            isParent = true,
        )
        assertEquals(SignalPolicy.Channel.POLICY, decision?.channel)
        assertEquals(true, decision?.immediate)
        assertEquals("ledger", decision?.kind)
    }

    @Test
    fun `plain spend publishes no hint`() {
        // v0.10.216: remaining time is fetched on parent-home
        // entry instead of hinting every few minutes.
        assertNull(
            SignalPolicy.classify(
                listOf("ledger:spend-1", "usage:d1"),
                mapOf("ledger:spend-1" to "spend"),
                isParent = false,
            ),
        )
        assertNull(
            SignalPolicy.classify(
                listOf("usage:d1"), emptyMap(), isParent = true,
            ),
        )
    }

    @Test
    fun `study and lock events win over spend in the same round`() {
        val study = SignalPolicy.classify(
            listOf("usage:d1", "study:s1"),
            emptyMap(),
            isParent = false,
        )
        assertEquals(true, study?.immediate)
        assertEquals("study", study?.kind)
        val lock = SignalPolicy.classify(
            listOf("usage:d1", "lock:dev:3"),
            emptyMap(),
            isParent = false,
        )
        assertEquals(true, lock?.immediate)
        assertEquals("lock", lock?.kind)
    }

    @Test
    fun `empty round publishes nothing`() {
        assertNull(SignalPolicy.classify(emptyList(), emptyMap(), false))
    }

    @Test
    fun `receiver dedupe is monotonic per sender`() {
        assertTrue(SignalPolicy.isFresh(200L, 1L, 100L, 9L))
        assertFalse(SignalPolicy.isFresh(100L, 9L, 200L, 1L))
        assertTrue(SignalPolicy.isFresh(100L, 10L, 100L, 9L))
        assertFalse(SignalPolicy.isFresh(100L, 9L, 100L, 9L))
        assertFalse(SignalPolicy.isFresh(0L, 1L, 0L, 0L))
    }
}
