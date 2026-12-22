package com.kimsh5725.studyreward.domain

/**
 * Lock engine separation (confirmed 2026-12-23).
 *
 * Soft lock (accessibility service + overlay) is built first.
 * Hard lock (Device Owner) is deferred: only this interface is
 * separated now so a hard implementation can be attached later
 * without reworking callers. Device Owner cannot be enabled by
 * an in-app toggle; it needs a dedicated provisioning procedure
 * and its unlock/recovery paths must be verified on a spare
 * device before it is offered to parents.
 */
enum class LockMode {
    /** Accessibility + overlay. Bypassable, testable on any phone. */
    SOFT,

    /** Device Owner. Deferred; not offered yet. */
    HARD_DEVICE_OWNER,
}

interface LockEngine {
    val mode: LockMode

    /** Show the lock screen, allowing only [allowedPackages]. */
    fun lock(allowedPackages: Set<String>)

    /** Remove the lock (parent PIN unlock path). */
    fun unlock()
}

object LockPolicy {

    /** Default and only mode offered for now. */
    val DEFAULT_MODE: LockMode = LockMode.SOFT

    /** Hard lock is deferred until provisioning/recovery are verified. */
    const val HARD_LOCK_OFFERED = false

    fun isOffered(mode: LockMode): Boolean = when (mode) {
        LockMode.SOFT -> true
        LockMode.HARD_DEVICE_OWNER -> HARD_LOCK_OFFERED
    }
}
