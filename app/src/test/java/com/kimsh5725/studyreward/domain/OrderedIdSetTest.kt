package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrderedIdSetTest {

    @Test
    fun keepsInsertionOrderAndNeverEvicts() {
        var ids = emptyList<String>()
        for (i in 1..250) {
            val (next, added) = OrderedIdSet.add(ids, "req-$i")
            assertTrue(added)
            ids = next
        }
        assertEquals(250, ids.size)
        assertEquals("req-1", ids.first())
        assertEquals("req-250", ids.last())
        val (again, added) = OrderedIdSet.add(ids, "req-1")
        assertFalse(added)
        assertEquals(250, again.size)
        assertEquals(ids, OrderedIdSet.parse(OrderedIdSet.encode(ids)))
    }
}
