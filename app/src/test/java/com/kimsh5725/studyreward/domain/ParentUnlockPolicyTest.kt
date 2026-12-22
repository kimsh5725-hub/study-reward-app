package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParentUnlockPolicyTest {

    @Test
    fun pinIsFixedAtSixDigits() {
        assertEquals(6, ParentUnlockPolicy.PIN_LENGTH)
        assertTrue(ParentUnlockPolicy.isValidPinFormat("012345"))
        assertFalse(ParentUnlockPolicy.isValidPinFormat("1234"))
        assertFalse(ParentUnlockPolicy.isValidPinFormat("1234567"))
        assertFalse(ParentUnlockPolicy.isValidPinFormat("12345a"))
        assertFalse(ParentUnlockPolicy.isValidPinFormat(""))
    }

    @Test
    fun pinResetRequiresParentAccountReauthentication() {
        assertTrue(
            ParentUnlockPolicy.canResetPin(
                parentAccountReauthenticated = true,
                newPin = "012345",
            ),
        )
        assertFalse(
            ParentUnlockPolicy.canResetPin(
                parentAccountReauthenticated = false,
                newPin = "012345",
            ),
        )
        assertFalse(
            ParentUnlockPolicy.canResetPin(
                parentAccountReauthenticated = true,
                newPin = "1234",
            ),
        )
    }

    // Network state is not an input: a matching credential unlocks
    // the same way online, offline, or in airplane mode.
    @Test
    fun matchingCredentialUnlocksWithoutNetwork() {
        assertEquals(
            ParentUnlockPolicy.Result.UNLOCKED,
            ParentUnlockPolicy.decide(
                credentialMatches = true,
                consecutiveFailures = 0,
                millisSinceLastFailure = 0,
            ),
        )
    }

    @Test
    fun wrongCredentialIsRejected() {
        assertEquals(
            ParentUnlockPolicy.Result.REJECTED,
            ParentUnlockPolicy.decide(
                credentialMatches = false,
                consecutiveFailures = 1,
                millisSinceLastFailure = 0,
            ),
        )
    }

    @Test
    fun repeatedFailuresDelayFurtherAttempts() {
        assertEquals(
            ParentUnlockPolicy.Result.DELAYED,
            ParentUnlockPolicy.decide(
                credentialMatches = true,
                consecutiveFailures = ParentUnlockPolicy.MAX_CONSECUTIVE_FAILURES,
                millisSinceLastFailure = 1_000,
            ),
        )
        assertEquals(
            ParentUnlockPolicy.Result.UNLOCKED,
            ParentUnlockPolicy.decide(
                credentialMatches = true,
                consecutiveFailures = ParentUnlockPolicy.MAX_CONSECUTIVE_FAILURES,
                millisSinceLastFailure = ParentUnlockPolicy.FAILURE_DELAY_MILLIS,
            ),
        )
    }
}
