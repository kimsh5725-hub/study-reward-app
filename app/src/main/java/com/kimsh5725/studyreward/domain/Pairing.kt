package com.kimsh5725.studyreward.domain

import java.security.SecureRandom

/**
 * Child-device pairing code (docs/FIREBASE.md): the anonymous child
 * device mints a 6-digit code as the pairingRequests document id and
 * the parent approves it. The code alone grants nothing — approval by
 * a signed-in parent is what writes the device binding — but it is
 * still short-lived and generated with [SecureRandom] because anyone
 * holding it can ask a parent to approve the wrong device.
 */
object PairingCode {

    const val LENGTH = 6
    const val TTL_MS = 10 * 60 * 1000L

    private val random = SecureRandom()

    fun generate(): String =
        "%0${LENGTH}d".format(random.nextInt(1_000_000))

    fun isValid(code: String): Boolean =
        code.length == LENGTH && code.all { it.isDigit() }
}

/**
 * Co-parent (spouse) join-request code (2026-12-24): the joining
 * parent mints "P-" + 8 digits as the parentJoinRequests document
 * id and an existing parent approves it. The P- prefix keeps it
 * unmistakable from the 6-digit child-device pairing code, and 8
 * digits (vs 6) make guessing a live code impractical during its
 * 10-minute life. The code alone grants nothing: approval by an
 * existing parent is what adds the requester to parentUids.
 */
object ParentJoinCode {

    const val PREFIX = "P-"
    const val DIGITS = 8
    const val TTL_MS = 10 * 60 * 1000L

    private val random = SecureRandom()

    fun generate(): String =
        PREFIX + "%0${DIGITS}d".format(random.nextInt(100_000_000))

    fun isValid(code: String): Boolean =
        code.length == PREFIX.length + DIGITS &&
            code.startsWith(PREFIX) &&
            code.drop(PREFIX.length).all { it.isDigit() }

    /** Accept "P-12345678", "p12345678" or bare 8 digits from typing. */
    fun normalize(input: String): String? {
        val compact = input.trim().uppercase().replace(" ", "")
        val digits = when {
            compact.startsWith(PREFIX) -> compact.drop(PREFIX.length)
            compact.startsWith("P") -> compact.drop(1)
            else -> compact
        }
        val code = PREFIX + digits
        return code.takeIf { isValid(it) }
    }
}
