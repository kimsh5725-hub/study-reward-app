package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.10.37 review MEDIUM 2·3: waiting-screen watch decisions. */
class PairingWatchPolicyTest {

    @Test
    fun pendingKeepsWaitingAndApprovedFinishes() {
        assertEquals(
            PairingWatchAction.KEEP_WAITING,
            PairingWatchPolicy.actionFor(PairingRequestDoc.State.PENDING, approved = false, error = false),
        )
        assertEquals(
            PairingWatchAction.FINISH,
            PairingWatchPolicy.actionFor(PairingRequestDoc.State.APPROVED, approved = true, error = false),
        )
    }

    @Test
    fun listenerProblemStatesAreReportedNotDropped() {
        assertEquals(
            PairingWatchAction.RECOVER,
            PairingWatchPolicy.actionFor(PairingRequestDoc.State.EXPIRED, approved = false, error = false),
        )
        assertEquals(
            PairingWatchAction.RECOVER,
            PairingWatchPolicy.actionFor(PairingRequestDoc.State.MISSING, approved = false, error = false),
        )
        assertEquals(
            PairingWatchAction.RECOVER,
            PairingWatchPolicy.actionFor(PairingRequestDoc.State.INCOMPLETE, approved = false, error = false),
        )
        assertEquals(
            PairingWatchAction.RECOVER,
            PairingWatchPolicy.actionFor(state = null, approved = false, error = true),
        )
        // An error is never mistaken for completion.
        assertEquals(
            PairingWatchAction.RECOVER,
            PairingWatchPolicy.actionFor(PairingRequestDoc.State.PENDING, approved = false, error = true),
        )
    }

    @Test
    fun resumeOnlyRearmsOnTheVisibleWaitingScreenWithTheSameCode() {
        assertTrue(PairingWatchPolicy.shouldRearmOnResume(true, "123456", "123456"))
        assertFalse(PairingWatchPolicy.shouldRearmOnResume(true, "123456", "654321"))
        assertFalse(PairingWatchPolicy.shouldRearmOnResume(true, "123456", null))
        assertFalse(PairingWatchPolicy.shouldRearmOnResume(true, null, "123456"))
        // Left the waiting screen (e.g. widget deep link): never re-arm.
        assertFalse(PairingWatchPolicy.shouldRearmOnResume(false, "123456", "123456"))
    }

    @Test
    fun deadCodesAreClearedButAnErrorKeepsTheCode() {
        assertTrue(PairingWatchPolicy.clearsPendingCode(PairingRequestDoc.State.EXPIRED, error = false))
        assertTrue(PairingWatchPolicy.clearsPendingCode(PairingRequestDoc.State.MISSING, error = false))
        assertTrue(PairingWatchPolicy.clearsPendingCode(PairingRequestDoc.State.INCOMPLETE, error = false))
        assertFalse(PairingWatchPolicy.clearsPendingCode(PairingRequestDoc.State.PENDING, error = false))
        assertFalse(PairingWatchPolicy.clearsPendingCode(PairingRequestDoc.State.APPROVED, error = false))
        assertFalse(PairingWatchPolicy.clearsPendingCode(state = null, error = true))
        assertFalse(PairingWatchPolicy.clearsPendingCode(PairingRequestDoc.State.EXPIRED, error = true))
    }
}
