package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockRuleTest {

    @Test
    fun remainingTimeDerivesLock() {
        assertFalse(LockRule.decide(1, hasProfile = true).locked)
        assertFalse(LockRule.decide(70 * 60, hasProfile = true).locked)
        assertTrue(LockRule.decide(0, hasProfile = true).locked)
        assertTrue(LockRule.decide(-5, hasProfile = true).locked)
    }

    @Test
    fun noProfileFailsClosed() {
        val d = LockRule.decide(3600, hasProfile = false)
        assertTrue(d.locked)
        assertTrue(d.reason == LockRule.REASON_NO_PROFILE)
    }

    @Test
    fun parentUnlockGraceKeepsLockOffUntilWindowEnds() {
        assertFalse(
            LockRule.decide(0, hasProfile = true, parentUnlockActive = true).locked,
        )
        assertTrue(
            LockRule.decide(0, hasProfile = true, parentUnlockActive = false).locked,
        )
        // Time gained while locked must release the stale lock.
        assertTrue(LockRule.releasesOnTimeGain(60))
        assertFalse(LockRule.releasesOnTimeGain(0))
    }
}
