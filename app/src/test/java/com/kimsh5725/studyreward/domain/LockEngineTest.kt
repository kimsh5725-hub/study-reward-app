package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockEngineTest {

    @Test
    fun softLockIsDefaultAndOnlyOfferedMode() {
        assertEquals(LockMode.SOFT, LockPolicy.DEFAULT_MODE)
        assertTrue(LockPolicy.isOffered(LockMode.SOFT))
        // Hard lock deferred (2026-12-23): interface only for now.
        assertFalse(LockPolicy.HARD_LOCK_OFFERED)
        assertFalse(LockPolicy.isOffered(LockMode.HARD_DEVICE_OWNER))
    }
}
