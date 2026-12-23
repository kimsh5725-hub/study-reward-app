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
