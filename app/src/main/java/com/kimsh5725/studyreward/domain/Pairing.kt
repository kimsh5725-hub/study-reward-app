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

    // Issued expiry stays 1 minute inside TTL_MS: the rules cap
    // expiresAtMs at server-now + 15 minutes, and a child clock
    // running fast must not push now + TTL over that cap and get
    // every mint denied (2026-12-25 pairing failure).
    const val ISSUE_TTL_MS = 9 * 60 * 1000L

    private val random = SecureRandom()

    fun generate(): String =
        "%0${LENGTH}d".format(random.nextInt(1_000_000))

    fun isValid(code: String): Boolean =
        code.length == LENGTH && code.all { it.isDigit() }
}

/**
 * The child device's view of a pairingRequests/{code} document
 * (docs/FIREBASE.md). Parsed from a plain map so the auto-complete
 * decision on the waiting screen is unit-testable without Firestore
 * types (v0.10.36).
 */
object PairingRequestDoc {

    const val STATUS_APPROVED = "approved"

    data class Profile(
        val id: String,
        val name: String,
        val grade: Int,
        val level: Int,
        val colorName: String,
        val baseMinutesByWeekday: List<Int>,
    )

    enum class State { PENDING, APPROVED, INCOMPLETE, EXPIRED, MISSING }

    data class Parsed(
        val state: State,
        val familyId: String? = null,
        val deviceId: String? = null,
        val childIds: List<String> = emptyList(),
        val profiles: List<Profile> = emptyList(),
    )

    private val DEFAULT_BASE_MINUTES = listOf(20, 20, 20, 20, 30, 60, 60)

    /**
     * [raw] is the document data (null when the document does not
     * exist). Approval wins over expiry: a parent approves only an
     * unexpired request, and the child should not drop an approval it
     * already received because its own clock says the code is old.
     */
    fun parse(raw: Map<String, Any?>?, nowMs: Long): Parsed {
        if (raw == null) return Parsed(State.MISSING)
        if (raw["status"] == STATUS_APPROVED) {
            val familyId = (raw["familyId"] as? String)?.takeIf { it.isNotBlank() }
            val deviceId = (raw["deviceId"] as? String)?.takeIf { it.isNotBlank() }
            if (familyId == null || deviceId == null) return Parsed(State.INCOMPLETE)
            val childIds = (raw["childIds"] as? List<*>)
                ?.filterIsInstance<String>()
                ?.filter { it.isNotBlank() } ?: emptyList()
            val profiles = (raw["childProfiles"] as? List<*>)
                ?.mapNotNull { parseProfile(it) } ?: emptyList()
            return Parsed(State.APPROVED, familyId, deviceId, childIds, profiles)
        }
        val expiresAtMs = (raw["expiresAtMs"] as? Number)?.toLong() ?: 0L
        return if (expiresAtMs <= nowMs) Parsed(State.EXPIRED) else Parsed(State.PENDING)
    }

    private fun parseProfile(item: Any?): Profile? {
        val map = item as? Map<*, *> ?: return null
        val id = (map["id"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val name = (map["name"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val base = (map["baseMinutesByWeekday"] as? List<*>)
            ?.mapNotNull { (it as? Number)?.toInt()?.coerceIn(0, 1439) }
            ?.takeIf { it.size == 7 }
            ?: DEFAULT_BASE_MINUTES
        return Profile(
            id = id,
            name = name,
            grade = (map["grade"] as? Number)?.toInt()?.coerceIn(1, 6) ?: 1,
            level = (map["level"] as? Number)?.toInt()?.coerceIn(1, 5) ?: 1,
            colorName = (map["colorName"] as? String)?.takeIf { it.isNotBlank() } ?: "coral",
            baseMinutesByWeekday = base,
        )
    }
}

/**
 * What the child waiting screen does with one answer from the pairing
 * watch (v0.10.37 review MEDIUM 3): keep listening on PENDING, finish
 * on APPROVED, and surface anything else instead of dropping it.
 */
enum class PairingWatchAction { KEEP_WAITING, FINISH, RECOVER }

object PairingWatchPolicy {

    fun actionFor(
        state: PairingRequestDoc.State?,
        approved: Boolean,
        error: Boolean,
    ): PairingWatchAction = when {
        approved -> PairingWatchAction.FINISH
        error -> PairingWatchAction.RECOVER
        state == PairingRequestDoc.State.PENDING -> PairingWatchAction.KEEP_WAITING
        else -> PairingWatchAction.RECOVER
    }

    /**
     * onResume re-arms the watcher only while the waiting screen is the
     * visible screen and its pending code is still the one that was
     * being watched (v0.10.37 review MEDIUM 2: a widget deep link left
     * the waiting screen but the stale code still re-armed it).
     */
    fun shouldRearmOnResume(
        onWaitingScreen: Boolean,
        resumeCode: String?,
        pendingCode: String?,
    ): Boolean = onWaitingScreen && resumeCode != null && resumeCode == pendingCode

    /**
     * EXPIRED / MISSING / INCOMPLETE codes are dead: drop the stored code
     * so the waiting screen offers 새 코드 받기. A listener error keeps the
     * code (it may still be valid) and asks for a retry.
     */
    fun clearsPendingCode(state: PairingRequestDoc.State?, error: Boolean): Boolean =
        !error && (state == PairingRequestDoc.State.EXPIRED ||
            state == PairingRequestDoc.State.MISSING ||
            state == PairingRequestDoc.State.INCOMPLETE)
}

/**
 * Parent flow after saving a child profile (user 2026-12-25): a newly
 * created child continues straight to the pairing-code approval
 * dialog (v0.10.38) — registering a device name/type first and
 * ending on the home screen read as "paired" when it was not.
 * Editing an existing profile stays in settings.
 */
enum class ChildSaveNext { PAIRING_CODE_DIALOG, STAY_IN_SETTINGS }

object ChildPairingFlow {

    const val DEVICE_NAME_MAX = 16
    const val DEVICE_NAME_SUFFIX = " 기기"

    fun nextAfterSave(isNewChild: Boolean): ChildSaveNext =
        if (isNewChild) ChildSaveNext.PAIRING_CODE_DIALOG else ChildSaveNext.STAY_IN_SETTINGS

    /**
     * Devices actually paired to [childId]: code approval recorded
     * ([ManagedDevice.isPaired]), or a heartbeat has arrived from the
     * device (approvals made before pairedAtMs existed). A merely
     * registered device is not paired.
     */
    fun pairedDevices(
        devices: List<ManagedDevice>,
        childId: String,
        heartbeatDeviceIds: Set<String> = emptySet(),
    ): List<ManagedDevice> = devices.filter {
        !it.revoked && childId in it.childIds &&
            (it.isPaired || it.id in heartbeatDeviceIds)
    }

    /** "나은" -> "나은 기기", capped at the device-name limit (16). */
    fun suggestedDeviceName(childName: String): String {
        val base = childName.trim()
        if (base.isEmpty()) return ""
        // Keep the " 기기" suffix intact (v0.10.37 review LOW 5): a long
        // child name is trimmed instead, not the suffix.
        val maxBase = (DEVICE_NAME_MAX - DEVICE_NAME_SUFFIX.length).coerceAtLeast(0)
        return base.take(maxBase).trimEnd() + DEVICE_NAME_SUFFIX
    }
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

    // Same clock-skew margin as PairingCode.ISSUE_TTL_MS.
    const val ISSUE_TTL_MS = 9 * 60 * 1000L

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
