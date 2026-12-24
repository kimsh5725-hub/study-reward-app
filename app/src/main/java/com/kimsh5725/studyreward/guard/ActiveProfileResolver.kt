package com.kimsh5725.studyreward.guard

import android.content.Context
import com.kimsh5725.studyreward.domain.FamilyAdminState
import com.kimsh5725.studyreward.sync.FamilyAuth

/** The child/device pair this device's usage meter charges. */
data class ActiveProfile(val childId: String, val deviceId: String)

/**
 * Resolves which child this device meters and locks (#4 P0-4, full
 * review 2026-12-24).
 *
 * Before v0.10.35 the meter read two SharedPreferences keys that only
 * the child home UI wrote, and it failed OPEN when they were missing
 * (no charge, no lock, ever). The resolver derives the profile from
 * the parent-registered pairing binding first:
 *
 *  1. `FamilyAuth.pairedDeviceId` + `pairedChildIds`, limited to
 *     children that exist in the local family (so the wallet can seed).
 *  2. Otherwise the stored active profile, only when its child exists
 *     and its device is live and linked (local test mode / pre-pairing).
 *
 * When nothing resolvable is left the contract is FAIL-CLOSED: callers
 * lock with [com.kimsh5725.studyreward.domain.LockRule.REASON_NO_PROFILE]
 * and the lock screen asks the parent to check the device link, instead
 * of quietly disabling the meter.
 */
object ActiveProfileResolver {
    private const val PREFS = "parent_settings"
    private const val KEY_FAMILY_ADMIN = "family_admin_v1"

    fun family(context: Context): FamilyAdminState =
        FamilyAdminState.deserialize(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_FAMILY_ADMIN, null),
        )

    @Synchronized
    fun resolve(context: Context): ActiveProfile? {
        val family = family(context)
        val pairedDevice = FamilyAuth.pairedDeviceId(context)
        val pairedChildIds = FamilyAuth.pairedChildIds(context)
        val storedChild = GuardState.activeChildId(context)
        val storedDevice = GuardState.activeDeviceId(context)

        val candidate: ActiveProfile? = if (pairedDevice != null) {
            val current = storedChild?.takeIf {
                it in pairedChildIds && family.child(it) != null
            }
            val childId = current
                ?: pairedChildIds.firstOrNull { family.child(it) != null }
            if (childId != null) ActiveProfile(childId, pairedDevice) else null
        } else {
            if (storedChild == null || storedDevice == null) {
                null
            } else if (family.child(storedChild) == null) {
                null
            } else {
                val device = family.device(storedDevice)
                if (device == null || (!device.revoked && storedChild in device.childIds)) {
                    ActiveProfile(storedChild, storedDevice)
                } else {
                    null
                }
            }
        }

        if (candidate != null &&
            (candidate.childId != storedChild || candidate.deviceId != storedDevice)
        ) {
            // Repair the cache so drawDelta, widgets and the UI agree.
            GuardState.setActiveProfile(context, candidate.childId, candidate.deviceId)
        }
        return candidate
    }
}
