package com.kimsh5725.studyreward.domain

/**
 * Local P01/P03/P04 administration state (2026-12-23).
 *
 * This is the single local source for the family, children, devices and
 * per-child weekday base-time policy until Firebase sync lands. The
 * serialized line format is deliberately plain (like [RewardLedger]) so
 * the same payload can move to Firestore documents later without a
 * structure change. Values that may change often (pairing TTL, history
 * size, profile colours) live in [FamilyAdminConfig].
 */
data class FamilyAdminConfig(
    val pairingTtlMs: Long = 5 * 60 * 1000L,
    // 이력 탭에서 다 확인하는 기록이라 20건은 금방 밀린다 (2026-12-24).
    val historyLimit: Int = 100,
    val profileColors: List<String> = listOf("coral", "mint", "sky", "butter", "lavender", "rose"),
) {
    init {
        require(pairingTtlMs > 0) { "pairingTtlMs must be > 0" }
        require(historyLimit > 0) { "historyLimit must be > 0" }
        require(profileColors.isNotEmpty()) { "profileColors must not be empty" }
    }
}

data class ManagedChild(
    val id: String,
    val name: String,
    val grade: Int,
    val level: Int,
    val colorName: String,
    /** Monday..Sunday base minutes (P04). 06:00 refill is applied by callers. */
    val baseMinutesByWeekday: List<Int>,
    val childWideBonusSec: Int = 0,
    val childDeviceBonusSec: Int = 0,
    /** 06:00 leftover-time carryover rule for this child (P04). */
    val carryoverConfig: CarryoverConfig = CarryoverConfig(),
) {
    init {
        require(id.isNotBlank() && '|' !in id && '\n' !in id) { "bad child id" }
        require(name.isNotBlank()) { "child name required" }
        require(grade in 1..6) { "grade must be 1..6" }
        require(level in 1..5) { "level must be 1..5" }
        // No practical cap below a full day (user 2026-12-24): 0..1439.
        require(baseMinutesByWeekday.size == 7 && baseMinutesByWeekday.all { it in 0..1439 }) {
            "baseMinutesByWeekday must be 7 values in 0..1439"
        }
    }

    val gradeLabel: String get() = "초$grade"

    /** [weekdayIndex] 0=Monday .. 6=Sunday. */
    fun baseMinutesOn(weekdayIndex: Int): Int =
        baseMinutesByWeekday[weekdayIndex.coerceIn(0, 6)]

    fun toChildProfile(weekdayIndex: Int): ChildProfile = ChildProfile(
        id = id,
        name = name,
        gradeLabel = gradeLabel,
        level = level,
        colorName = colorName,
        baseRemainingSec = baseMinutesOn(weekdayIndex) * 60,
        childWideBonusSec = childWideBonusSec,
        childDeviceBonusSec = childDeviceBonusSec,
    )
}

enum class PairingState { NONE, PENDING, EXPIRED, REVOKED }

data class ManagedDevice(
    val id: String,
    val name: String,
    /** "phone" or "tablet" (explicit parent choice, P03). */
    val deviceType: String,
    val childIds: List<String>,
    val bonusRemainingSec: Int = 0,
    val pairingCode: String? = null,
    val pairingExpiresAtMs: Long = 0L,
    val revoked: Boolean = false,
    /**
     * When the parent approved this device's pairing code (v0.10.38).
     * Registering a device (name/type) alone must not look paired on
     * the parent home; only code approval sets this.
     */
    val pairedAtMs: Long = 0L,
) {
    init {
        require(id.isNotBlank() && '|' !in id && '\n' !in id) { "bad device id" }
        require(name.isNotBlank()) { "device name required" }
        require(deviceType == "phone" || deviceType == "tablet") { "bad deviceType" }
        require(childIds.isNotEmpty()) { "device needs at least one child" }
        require(pairingCode == null || (pairingCode.length == 6 && pairingCode.all { it.isDigit() })) {
            "pairing code must be 6 digits"
        }
    }

    val isShared: Boolean get() = childIds.size >= 2

    /** True only after pairing-code approval, not mere registration. */
    val isPaired: Boolean get() = pairedAtMs > 0L && !revoked

    fun pairingState(nowMs: Long): PairingState = when {
        revoked -> PairingState.REVOKED
        pairingCode == null -> PairingState.NONE
        nowMs >= pairingExpiresAtMs -> PairingState.EXPIRED
        else -> PairingState.PENDING
    }

    fun toDeviceProfile(): DeviceProfile = DeviceProfile(
        id = id,
        name = name,
        deviceType = deviceType,
        childIds = childIds,
        bonusRemainingSec = bonusRemainingSec,
    )
}

data class PolicyHistoryEntry(
    val childId: String,
    val updatedBy: String,
    val updatedAtMs: Long,
    val summary: String,
)

data class FamilyAdminState(
    val familyName: String = "우리 가족",
    val parentName: String = "부모님",
    val children: List<ManagedChild> = emptyList(),
    val devices: List<ManagedDevice> = emptyList(),
    val history: List<PolicyHistoryEntry> = emptyList(),
    val policyVersion: Int = 1,
) {
    fun child(id: String): ManagedChild? = children.firstOrNull { it.id == id }
    fun device(id: String): ManagedDevice? = devices.firstOrNull { it.id == id }

    /**
     * Drop the built-in sample family (민서/서연 + their devices,
     * v0.10.46 P0). Pairing approval used to append the real child
     * next to the samples when more than one local child existed, so
     * a paired child device showed 3 children. [keepChildIds] never
     * loses a child even if its id collides with a sample id.
     * Devices left with no surviving child are dropped; a real
     * device linked to both a sample and a real child keeps only
     * the real link.
     */
    fun withoutSampleFamily(keepChildIds: Set<String> = emptySet()): FamilyAdminState {
        val removed = children
            .filter { it.id in SAMPLE_CHILD_IDS && it.id !in keepChildIds }
            .map { it.id }.toSet()
        if (removed.isEmpty() && devices.none { it.id in SAMPLE_DEVICE_IDS }) {
            return this
        }
        val keptChildren = children.filterNot { it.id in removed }
        val keptIds = keptChildren.map { it.id }.toSet()
        return copy(
            children = keptChildren,
            devices = devices
                .filterNot { it.id in SAMPLE_DEVICE_IDS }
                .mapNotNull { device ->
                    val linked = device.childIds.filter { it in keptIds }
                    if (linked.isEmpty()) null else device.copy(childIds = linked)
                },
            history = history.filterNot { it.childId in removed },
        )
    }

    /**
     * Child-device registry after pairing (v0.10.46 P0): only the
     * children the parent bound to this device and only this
     * device's own record survive. This heals installs that paired
     * before sample removal existed (sample 2 + real 1 -> real 1,
     * devices 3 -> 1) on the next app start, with no re-pairing.
     * Guard: when none of the paired children exists locally yet
     * (profiles never landed), nothing is pruned — wiping the only
     * local profiles would leave the device with no child at all.
     */
    fun pairedOnly(
        pairedChildIds: List<String>,
        pairedDeviceId: String?,
    ): FamilyAdminState {
        val paired = pairedChildIds.filter { child(it) != null }
        if (paired.isEmpty()) return this
        val pairedSet = paired.toSet()
        return copy(
            children = children.filter { it.id in pairedSet },
            devices = devices.mapNotNull { device ->
                if (pairedDeviceId != null && device.id != pairedDeviceId) {
                    null
                } else {
                    val linked = device.childIds.filter { it in pairedSet }
                    if (linked.isEmpty()) null else device.copy(childIds = linked)
                }
            },
            history = history.filter { it.childId in pairedSet },
        )
    }

    /**
     * Which child is active on this device (v0.10.46 P0).
     *
     * With a pairing binding, an unpaired child (sample or sibling)
     * can never become active: a still-valid current pick wins (so
     * switching profiles on a shared device works), then the stored
     * profile from before the restart, then the first paired child
     * that exists locally. Before this, [currentId] reset to the
     * sample child-1 on every process start. Without a binding
     * (parent device / test mode) the previous fallback order
     * applies. Null only when a binding exists but none of its
     * children exists locally — callers must not fall back to a
     * sample child in that case.
     */
    fun resolveActiveChildId(
        currentId: String?,
        storedId: String?,
        pairedChildIds: List<String>,
    ): String? {
        if (pairedChildIds.isNotEmpty()) {
            return currentId?.takeIf { it in pairedChildIds && child(it) != null }
                ?: storedId?.takeIf { it in pairedChildIds && child(it) != null }
                ?: pairedChildIds.firstOrNull { child(it) != null }
        }
        return currentId?.takeIf { child(it) != null }
            ?: storedId?.takeIf { child(it) != null }
            ?: children.firstOrNull()?.id
    }

    /**
     * Device shown for [childId]: only a non-revoked device actually
     * linked to that child. Never falls back to another child's device
     * or to the sample tablet (pickle review 2026-12-23): when nothing
     * is linked, a 0-second "연결된 기기 없음" placeholder is returned
     * so no bonus time can appear from a revoked/unlinked device.
     */
    fun deviceProfileFor(childId: String, preferredDeviceId: String? = null): DeviceProfile {
        val usable = devices.filterNot { it.revoked }
        val device = usable.firstOrNull { it.id == preferredDeviceId && childId in it.childIds }
            ?: usable.firstOrNull { childId in it.childIds }
        return device?.toDeviceProfile() ?: NO_DEVICE
    }


    fun addChild(
        id: String,
        name: String,
        grade: Int,
        level: Int,
        config: FamilyAdminConfig = FamilyAdminConfig(),
        colorName: String? = null,
    ): FamilyAdminState {
        require(children.none { it.id == id }) { "duplicate child id" }
        val used = children.map { it.colorName }.toSet()
        // Parent-chosen colour wins (2026-12-24); an unknown value
        // falls back to the first unused colour as before.
        val color = colorName?.takeIf { it in config.profileColors }
            ?: config.profileColors.firstOrNull { it !in used }
            ?: config.profileColors[children.size % config.profileColors.size]
        // Initial base time (user 2026-12-24): Mon-Thu 60, Fri 90,
        // Sat-Sun 120, regardless of grade.
        val base = DEFAULT_BASE_MINUTES
        return copy(children = children + ManagedChild(id, name.trim(), grade, level, color, base))
    }

    fun updateChildBasic(
        id: String,
        name: String,
        grade: Int,
        level: Int,
        colorName: String? = null,
        config: FamilyAdminConfig = FamilyAdminConfig(),
    ): FamilyAdminState =
        copy(children = children.map {
            if (it.id == id) {
                it.copy(
                    name = name.trim(), grade = grade, level = level,
                    // Null/unknown keeps the stored colour, so older
                    // callers cannot wipe it by omission.
                    colorName = colorName?.takeIf { c -> c in config.profileColors }
                        ?: it.colorName,
                )
            } else {
                it
            }
        })

    /** Removing a child also unlinks devices; a device left with no child is dropped. */
    fun removeChild(id: String): FamilyAdminState {
        // The last child may be removed too: the parent home then
        // shows the empty child card with the pairing button.
        return copy(
        children = children.filterNot { it.id == id },
        devices = devices.mapNotNull { device ->
            val remaining = device.childIds.filterNot { c -> c == id }
            if (remaining.isEmpty()) null else device.copy(childIds = remaining)
        },
        )
    }

    /**
     * P04 save: weekday base minutes + one history line + version bump.
     * The summary is generated here (not by the UI) so every caller
     * records the same human-readable diff.
     */
    fun updateChildPolicy(
        id: String,
        baseMinutesByWeekday: List<Int>,
        updatedBy: String,
        nowMs: Long,
        config: FamilyAdminConfig = FamilyAdminConfig(),
        carryoverConfig: CarryoverConfig? = null,
    ): FamilyAdminState {
        val before = child(id) ?: return this
        val after = before.copy(
            baseMinutesByWeekday = baseMinutesByWeekday,
            carryoverConfig = carryoverConfig ?: before.carryoverConfig,
        )
        val days = listOf("월", "화", "수", "목", "금", "토", "일")
        val changes = days.indices
            .filter { before.baseMinutesByWeekday[it] != baseMinutesByWeekday[it] }
            .joinToString(", ") {
                "${days[it]} 기본 ${before.baseMinutesByWeekday[it]}→${baseMinutesByWeekday[it]}분"
            }
        val entry = PolicyHistoryEntry(
            childId = id,
            updatedBy = updatedBy.ifBlank { parentName },
            updatedAtMs = nowMs,
            summary = listOf(
                changes,
                if (after.carryoverConfig != before.carryoverConfig) {
                    "이월 " + ParentHomeModel.carryoverSummary(after.carryoverConfig)
                } else {
                    ""
                },
            ).filter { it.isNotBlank() }.joinToString(", ")
                .ifBlank { "정책 확인(변경 없음)" },
        )
        return copy(
            children = children.map { if (it.id == id) after else it },
            history = (listOf(entry) + history).take(config.historyLimit),
            policyVersion = policyVersion + 1,
        )
    }

    /**
     * Apply a parent policy that arrived through Firestore (#6 P1-2) to
     * the child device's local state: weekday base minutes + carryover.
     * No history line or summary — the parent device already recorded
     * it; this only converges the child copy.
     */
    fun withRemotePolicy(
        id: String,
        baseMinutesByWeekday: List<Int>,
        carryoverConfig: CarryoverConfig,
    ): FamilyAdminState {
        val before = child(id) ?: return this
        val safeBase = baseMinutesByWeekday.map { it.coerceIn(0, 1439) }
        if (safeBase.size != 7) return this
        if (before.baseMinutesByWeekday == safeBase &&
            before.carryoverConfig == carryoverConfig
        ) return this
        return copy(
            children = children.map {
                if (it.id == id) {
                    it.copy(
                        baseMinutesByWeekday = safeBase,
                        carryoverConfig = carryoverConfig,
                    )
                } else {
                    it
                }
            },
            policyVersion = policyVersion + 1,
        )
    }

    /** Append one family-history line (bonus grants, settlements). */
    fun recordHistory(
        childId: String,
        summary: String,
        updatedBy: String,
        nowMs: Long,
        config: FamilyAdminConfig = FamilyAdminConfig(),
    ): FamilyAdminState = copy(
        history = (
            listOf(
                PolicyHistoryEntry(
                    childId = childId,
                    updatedBy = updatedBy.ifBlank { parentName },
                    updatedAtMs = nowMs,
                    summary = summary,
                ),
            ) + history
            ).take(config.historyLimit),
    )

    fun historyFor(childId: String): List<PolicyHistoryEntry> =
        history.filter { it.childId == childId }

    fun addDevice(device: ManagedDevice): FamilyAdminState {
        require(devices.none { it.id == device.id }) { "duplicate device id" }
        require(device.childIds.all { id -> children.any { it.id == id } }) { "unknown child" }
        return copy(devices = devices + device)
    }

    /**
     * Upsert this device's own pairing record (v0.10.34). Pairing
     * approval used to adopt only the child profiles on the child
     * device, never the device itself, so the child home fell back
     * to the "연결된 기기 없음" placeholder and sync bookkeeping keyed
     * off a device the local state did not know. Existing local
     * bonus/pairing fields survive; only identity fields refresh.
     * Child ids not present locally are dropped, and a device left
     * with no known child is not stored at all.
     */
    fun withPairedDevice(device: ManagedDevice): FamilyAdminState {
        val known = device.childIds.filter { id -> children.any { it.id == id } }
        if (known.isEmpty()) return this
        val existing = device(device.id)
        val merged = (existing ?: device).copy(
            name = device.name,
            deviceType = device.deviceType,
            childIds = known,
            revoked = false,
        )
        return copy(
            devices = if (existing == null) {
                devices + merged
            } else {
                devices.map { if (it.id == device.id) merged else it }
            },
        )
    }

    fun issuePairingCode(
        deviceId: String,
        code: String,
        nowMs: Long,
        config: FamilyAdminConfig = FamilyAdminConfig(),
    ): FamilyAdminState = copy(devices = devices.map {
        if (it.id == deviceId) {
            it.copy(
                pairingCode = code,
                pairingExpiresAtMs = nowMs + config.pairingTtlMs,
                revoked = false,
            )
        } else {
            it
        }
    })

    fun revokeDevice(deviceId: String): FamilyAdminState = copy(devices = devices.map {
        if (it.id == deviceId) it.copy(revoked = true, pairingCode = null, pairingExpiresAtMs = 0L, pairedAtMs = 0L)
        else it
    })


    /** Pairing release = delete: the device leaves the list at once. */
    fun removeDevice(deviceId: String): FamilyAdminState =
        copy(devices = devices.filterNot { it.id == deviceId })

    fun serialize(): String {
        fun clean(value: String): String = value.replace('|', ' ').replace('\n', ' ').trim()
        val lines = mutableListOf<String>()
        lines += listOf("F", clean(familyName), clean(parentName), policyVersion).joinToString("|")
        for (c in children) {
            lines += listOf(
                "C", c.id, clean(c.name), c.grade, c.level, c.colorName,
                c.baseMinutesByWeekday.joinToString(","), c.childWideBonusSec, c.childDeviceBonusSec,
                if (c.carryoverConfig.enabled) 1 else 0, c.carryoverConfig.ratioPercent,
                c.carryoverConfig.minScorePercent?.toString() ?: "",
            ).joinToString("|")
        }
        for (d in devices) {
            lines += listOf(
                "D", d.id, clean(d.name), d.deviceType, d.childIds.joinToString(","),
                d.bonusRemainingSec, d.pairingCode ?: "", d.pairingExpiresAtMs,
                if (d.revoked) 1 else 0, d.pairedAtMs,
            ).joinToString("|")
        }
        for (h in history) {
            lines += listOf("H", h.childId, clean(h.updatedBy), h.updatedAtMs, clean(h.summary))
                .joinToString("|")
        }
        return lines.joinToString("\n")
    }

    companion object {
        /** Mon..Sun initial base minutes for a new child (2026-12-24). */
        val DEFAULT_BASE_MINUTES = listOf(60, 60, 60, 60, 90, 120, 120)

        val NO_DEVICE = DeviceProfile(
            id = "no-device",
            name = "연결된 기기 없음",
            deviceType = "phone",
            childIds = emptyList(),
            bonusRemainingSec = 0,
        )

        /** Built-in sample ids; real children/devices carry a UUID suffix. */
        val SAMPLE_CHILD_IDS = setOf("child-1", "child-2")
        val SAMPLE_DEVICE_IDS = setOf("device-phone", "device-tablet")

        /** Sample family used until the parent edits P01 (test mode / first run). */
        fun sample(): FamilyAdminState = FamilyAdminState(
            children = listOf(
                ManagedChild(
                    "child-1", "민서", 2, 3, "coral",
                    DEFAULT_BASE_MINUTES, childWideBonusSec = 10 * 60,
                ),
                ManagedChild(
                    "child-2", "서연", 1, 1, "mint",
                    DEFAULT_BASE_MINUTES, childWideBonusSec = 5 * 60,
                ),
            ),
            devices = listOf(
                ManagedDevice("device-phone", "민서 폰", "phone", listOf("child-1")),
                ManagedDevice(
                    "device-tablet", "거실 태블릿", "tablet",
                    listOf("child-1", "child-2"), bonusRemainingSec = 30 * 60,
                ),
            ),
        )

        /** Malformed lines are skipped; an empty result falls back to [sample]. */
        fun deserialize(raw: String?): FamilyAdminState {
            if (raw.isNullOrBlank()) return sample()
            var familyName = "우리 가족"
            var parentName = "부모님"
            var policyVersion = 1
            val children = mutableListOf<ManagedChild>()
            val devices = mutableListOf<ManagedDevice>()
            val history = mutableListOf<PolicyHistoryEntry>()
            for (line in raw.lineSequence()) {
                val p = line.split("|")
                try {
                    when (p.firstOrNull()) {
                        "F" -> if (p.size == 4) {
                            familyName = p[1].ifBlank { familyName }
                            parentName = p[2].ifBlank { parentName }
                            policyVersion = p[3].toInt().coerceAtLeast(1)
                        }
                        // 9 fields = pre-carryover-config format (defaults apply).
                        "C" -> if (p.size == 9 || p.size == 12) {
                            children += ManagedChild(
                                id = p[1], name = p[2], grade = p[3].toInt(),
                                level = p[4].toInt(), colorName = p[5],
                                baseMinutesByWeekday = p[6].split(",").map { it.toInt() },
                                childWideBonusSec = p[7].toInt(),
                                childDeviceBonusSec = p[8].toInt(),
                                carryoverConfig = if (p.size == 12) {
                                    CarryoverConfig(
                                        enabled = p[9] == "1",
                                        ratioPercent = p[10].toInt().coerceIn(0, 100),
                                        minScorePercent = p[11].toIntOrNull()
                                            ?.coerceIn(0, 100),
                                    )
                                } else {
                                    CarryoverConfig()
                                },
                            )
                        }
                        // 9 fields = pre-pairedAtMs format (defaults apply).
                        "D" -> if (p.size == 9 || p.size == 10) {
                            devices += ManagedDevice(
                                id = p[1], name = p[2], deviceType = p[3],
                                childIds = p[4].split(",").filter { it.isNotBlank() },
                                bonusRemainingSec = p[5].toInt(),
                                pairingCode = p[6].ifBlank { null },
                                pairingExpiresAtMs = p[7].toLong(),
                                revoked = p[8] == "1",
                                pairedAtMs = if (p.size == 10) p[9].toLong() else 0L,
                            )
                        }
                        "H" -> if (p.size == 5) {
                            history += PolicyHistoryEntry(p[1], p[2], p[3].toLong(), p[4])
                        }
                    }
                } catch (e: Exception) {
                    // Skip the corrupt line; the rest of the family survives.
                }
            }
            // A saved family with no children yet (parent onboarding
            // finished before pairing) must stay empty; only truly
            // absent/malformed data falls back to the sample.
            if (children.isEmpty() &&
                raw.lineSequence().none { it.startsWith("F|") }
            ) {
                return sample()
            }
            val validDevices = devices.filter { d -> d.childIds.all { id -> children.any { it.id == id } } }
            return FamilyAdminState(familyName, parentName, children, validDevices, history, policyVersion)
        }
    }
}
