package com.kimsh5725.studyreward.domain

/**
 * Parent unlock on the child's phone (2026-12-23 user request).
 *
 * Confirmed 2026-12-23: parent PIN only, fixed at 6 digits. No
 * biometric unlock (the fingerprint enrolled on the child's phone
 * is usually the child's), no character password, and no shorter
 * or variable-length PIN.
 *
 * Unlocking must work with no internet connection at all (airplane
 * mode included), so the parent PIN is verified entirely on
 * the device: the PIN hash lives in local protected storage
 * (Android Keystore-backed) and no Firebase/server call is made on
 * the unlock path. Network state is deliberately not an input to
 * the decision. The unlock (and any bonus time granted with it) is
 * recorded locally first and synced later when connectivity returns.
 *
 * Forgotten-PIN recovery (confirmed 2026-12-23): re-authenticate
 * with the parent account, then set a new PIN. No parent-phone
 * approval and no "no recovery / wipe app data" path. Re-login is
 * the one path that needs connectivity; once the new PIN hash is
 * stored locally, offline unlock works again and the old PIN is
 * invalid immediately.
 */
object ParentUnlockPolicy {

    /** Fixed parent PIN length, confirmed 2026-12-23. */
    const val PIN_LENGTH = 6

    /** True only for exactly [PIN_LENGTH] decimal digits. */
    fun isValidPinFormat(pin: String): Boolean =
        pin.length == PIN_LENGTH && pin.all { it in '0'..'9' }

    /**
     * True only when the parent account has just been
     * re-authenticated and the new PIN is a valid 6-digit PIN.
     * Without re-authentication there is no PIN reset path.
     */
    fun canResetPin(parentAccountReauthenticated: Boolean, newPin: String): Boolean =
        parentAccountReauthenticated && isValidPinFormat(newPin)

    /** Consecutive failures before further attempts are delayed. */
    const val MAX_CONSECUTIVE_FAILURES = 5

    /** Delay imposed once [MAX_CONSECUTIVE_FAILURES] is reached. */
    const val FAILURE_DELAY_MILLIS = 60_000L

    enum class Result {
        /** PIN matched: unlock now, regardless of network. */
        UNLOCKED,

        /** PIN did not match. */
        REJECTED,

        /** Too many consecutive failures: wait out the delay. */
        DELAYED,
    }

    /**
     * Decide an unlock attempt.
     *
     * @param credentialMatches whether the entered PIN matches
     *   the locally stored parent PIN hash.
     * @param consecutiveFailures failures since the last success.
     * @param millisSinceLastFailure time since the most recent failure.
     */
    fun decide(
        credentialMatches: Boolean,
        consecutiveFailures: Int,
        millisSinceLastFailure: Long,
    ): Result {
        require(consecutiveFailures >= 0) { "consecutiveFailures must be >= 0" }
        require(millisSinceLastFailure >= 0) { "millisSinceLastFailure must be >= 0" }
        if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES &&
            millisSinceLastFailure < FAILURE_DELAY_MILLIS
        ) {
            return Result.DELAYED
        }
        return if (credentialMatches) Result.UNLOCKED else Result.REJECTED
    }
}
