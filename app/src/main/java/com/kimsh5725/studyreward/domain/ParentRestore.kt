package com.kimsh5725.studyreward.domain

/**
 * #193 parent roster restore: merge the server children/devices lists
 * into this device's local [FamilyAdminState] by server id.
 *
 * Why: ensureFamily used to restore only the familyId, so a parent who
 * cleared app data (or a spouse joining) saw an empty child/device
 * list and created a brand-new child id for the same kid, splitting
 * the ledger and forcing re-pairing. Restoring first, then writing
 * local children back, keeps one child id per kid.
 *
 * Rules (pure, unit-tested):
 * - A server child missing locally is restored with its server id,
 *   profile, weekday base minutes and carryover rule.
 * - A child present on both sides keeps the LOCAL profile: this device
 *   may hold an unsynced edit (childEditDialog saves locally, then
 *   calls ensureFamily), and restore must never revert it. The local
 *   copy is pushed back right after the merge.
 * - A local-only child (never synced) is kept; it uploads on the same
 *   ensureFamily pass.
 * - An archived server child (soft delete: firestore.rules deny hard
 *   delete, and families childUids/parentUids can only grow) is never
 *   restored, and a stale local copy of it is removed with its device
 *   links, so one parent's cleanup propagates instead of resurrecting.
 * - Devices merge the same way by id. A restored device whose child
 *   links all point at archived/unknown children is dropped (orphan).
 *   Local bonus/pairing fields survive; a server-paired device
 *   (authUid bound) restores as paired so no re-pairing is needed.
 */
object ParentRestore {

    data class RemoteChild(
        val id: String,
        val name: String,
        val grade: Int,
        val level: Int,
        val colorName: String,
        val baseMinutesByWeekday: List<Int>,
        val carryoverConfig: CarryoverConfig = CarryoverConfig(),
        val archived: Boolean = false,
    )

    data class RemoteDevice(
        val id: String,
        val name: String,
        val deviceType: String,
        val childIds: List<String>,
        /** True when a child device auth uid is bound on the server. */
        val paired: Boolean = false,
        val archived: Boolean = false,
    )

    data class MergeResult(
        val state: FamilyAdminState,
        val restoredChildIds: List<String>,
        val restoredDeviceIds: List<String>,
        /** Local copies dropped because the server archived them. */
        val removedArchivedChildIds: List<String>,
    )

    fun merge(
        local: FamilyAdminState,
        remoteChildren: List<RemoteChild>,
        remoteDevices: List<RemoteDevice>,
        nowMs: Long,
    ): MergeResult {
        val archivedIds = remoteChildren.filter { it.archived }
            .map { it.id }.toSet()
        val removedArchived = local.children
            .filter { it.id in archivedIds }.map { it.id }
        var children = local.children.filterNot { it.id in archivedIds }
        val restoredChildren = mutableListOf<String>()
        for (remote in remoteChildren) {
            if (remote.archived) continue
            if (children.any { it.id == remote.id }) continue
            val child = runCatching {
                ManagedChild(
                    id = remote.id,
                    name = remote.name.trim().ifBlank { "자녀" },
                    grade = remote.grade.coerceIn(1, 6),
                    level = remote.level.coerceIn(1, 5),
                    colorName = remote.colorName.ifBlank { "coral" },
                    baseMinutesByWeekday = remote.baseMinutesByWeekday
                        .takeIf { it.size == 7 }
                        ?.map { it.coerceIn(0, 1439) }
                        ?: FamilyAdminState.DEFAULT_BASE_MINUTES,
                    carryoverConfig = remote.carryoverConfig,
                )
            }.getOrNull() ?: continue
            children = children + child
            restoredChildren += child.id
        }
        val knownChildIds = children.map { it.id }.toSet()
        var devices = local.devices.mapNotNull { device ->
            val remaining = device.childIds.filter { it in knownChildIds }
            if (remaining.isEmpty()) null
            else device.copy(childIds = remaining)
        }
        val restoredDevices = mutableListOf<String>()
        for (remote in remoteDevices) {
            if (remote.archived) continue
            val linked = remote.childIds.filter { it in knownChildIds }
                .distinct()
            if (linked.isEmpty()) continue
            val existing = devices.firstOrNull { it.id == remote.id }
            if (existing == null) {
                val device = runCatching {
                    ManagedDevice(
                        id = remote.id,
                        name = remote.name.trim().ifBlank { "자녀 기기" },
                        deviceType = if (remote.deviceType == "phone") {
                            "phone"
                        } else {
                            "tablet"
                        },
                        childIds = linked,
                        pairedAtMs = if (remote.paired) nowMs else 0L,
                    )
                }.getOrNull() ?: continue
                devices = devices + device
                restoredDevices += device.id
            } else {
                // Refresh identity/linkage from the server (another
                // parent may have re-paired or renamed it) while local
                // bonus seconds and pairing code state survive.
                devices = devices.map {
                    if (it.id == remote.id) {
                        it.copy(
                            name = remote.name.trim().ifBlank { it.name },
                            deviceType = if (remote.deviceType == "phone" ||
                                remote.deviceType == "tablet"
                            ) {
                                remote.deviceType
                            } else {
                                it.deviceType
                            },
                            childIds = linked,
                            revoked = if (remote.paired) false else it.revoked,
                            pairedAtMs = when {
                                it.pairedAtMs > 0L -> it.pairedAtMs
                                remote.paired -> nowMs
                                else -> 0L
                            },
                        )
                    } else {
                        it
                    }
                }
            }
        }
        return MergeResult(
            state = local.copy(children = children, devices = devices),
            restoredChildIds = restoredChildren,
            restoredDeviceIds = restoredDevices,
            removedArchivedChildIds = removedArchived,
        )
    }

    /** Normalised name key for duplicate detection (spaces/case-insensitive). */
    fun nameKey(name: String): String =
        name.trim().replace(Regex("\\s+"), "").lowercase()

    /** Existing children that a new profile with [name] would duplicate. */
    fun sameNameChildren(
        children: List<ManagedChild>,
        name: String,
    ): List<ManagedChild> {
        val key = nameKey(name)
        if (key.isBlank()) return emptyList()
        return children.filter { nameKey(it.name) == key }
    }

    /**
     * Cleanup candidates for the parent-confirmed 정리 screen (#193):
     * active server children with no paired/linked device, or sharing a
     * name with another active child. Never auto-deleted — the parent
     * reviews this list and archives one by one.
     */
    data class CleanupCandidate(
        val child: RemoteChild,
        val linkedDeviceNames: List<String>,
        val duplicateName: Boolean,
    ) {
        val orphan: Boolean get() = linkedDeviceNames.isEmpty()
        val needsReview: Boolean get() = orphan || duplicateName
    }

    fun cleanupCandidates(
        remoteChildren: List<RemoteChild>,
        remoteDevices: List<RemoteDevice>,
    ): List<CleanupCandidate> {
        val active = remoteChildren.filterNot { it.archived }
        val nameCounts = active.groupingBy { nameKey(it.name) }.eachCount()
        val liveDevices = remoteDevices.filterNot { it.archived }
        return active.map { child ->
            CleanupCandidate(
                child = child,
                linkedDeviceNames = liveDevices
                    .filter { child.id in it.childIds }
                    .map { it.name },
                duplicateName = (nameCounts[nameKey(child.name)] ?: 0) > 1,
            )
        }.sortedWith(
            compareByDescending<CleanupCandidate> { it.needsReview }
                .thenBy { it.child.name },
        )
    }
}
