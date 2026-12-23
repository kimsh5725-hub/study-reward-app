package com.kimsh5725.studyreward.domain

/**
 * Local time wallet + 1-minute usage deltas (SCREEN_PLAN §6.1/§6.2b).
 *
 * Pools, in draw order (waterfall):
 *  1. today's base time (refilled at [RewardLedgerConfig.resetHour],
 *     carry-over penalty deducted first, never rolls over)
 *  2. child+device bonus (narrowest)
 *  3. device-common bonus (only when usable for this profile)
 *  4. child-wide bonus: the static pool here plus the reward-ledger
 *     balance (CREDIT-SPEND minutes). Drawing from the ledger part
 *     appends an idempotent SPEND entry; a sub-minute remainder is
 *     returned to the static pool as change so seconds stay exact.
 *
 * Every draw appends a [UsageDelta] (deviceId+seq idempotency key),
 * which is exactly the pending-delta queue the Firebase step uploads
 * to families/{familyId}/usageLedger/{dateKey}/deltas. Tunable values
 * live in [UsageConfig] so they can change without restructuring.
 */
data class UsageConfig(
    val deltaSec: Int = 60,
    val maxDeltasKept: Int = 1000,
) {
    init {
        require(deltaSec > 0) { "deltaSec must be > 0" }
        require(maxDeltasKept > 0) { "maxDeltasKept must be > 0" }
    }
}

data class ChildWallet(
    val childId: String,
    val dayKey: String,
    val baseRemainingSec: Int,
    val baseGrantedSec: Int,
    val childWideBonusSec: Int = 0,
    val childDeviceBonusSec: Int = 0,
    val carryoverPenaltySec: Int = 0,
    val usedTodaySec: Int = 0,
)

data class DeviceWallet(
    val deviceId: String,
    val bonusRemainingSec: Int = 0,
    val bonusAutoDrawForPersonal: Boolean = true,
)

data class UsageDelta(
    val id: String,
    val childId: String,
    val deviceId: String,
    val dayKey: String,
    val seq: Long,
    val pkg: String,
    val windowStartMs: Long,
    val windowEndMs: Long,
    val requestedSec: Int,
    val baseSec: Int,
    val childDeviceSec: Int,
    val deviceCommonSec: Int,
    val childWideSec: Int,
) {
    val appliedSec: Int get() = baseSec + childDeviceSec + deviceCommonSec + childWideSec
    val insufficientSec: Int get() = (requestedSec - appliedSec).coerceAtLeast(0)
}

data class TimeWalletState(
    val children: List<ChildWallet> = emptyList(),
    val devices: List<DeviceWallet> = emptyList(),
    val deltas: List<UsageDelta> = emptyList(),
    val nextSeq: Long = 1,
) {
    fun child(id: String): ChildWallet? = children.firstOrNull { it.childId == id }
    fun device(id: String): DeviceWallet? = devices.firstOrNull { it.deviceId == id }

    /**
     * Seed wallets for new children/devices and run the 06:00 refill
     * when [dayKey] moved on: carry-over penalty comes off today's
     * grant first and any remainder stays carried over.
     */
    fun ensureDay(family: FamilyAdminState, dayKey: String, weekdayIndex: Int): TimeWalletState {
        var state = this
        for (managed in family.children) {
            val existing = state.child(managed.id)
            if (existing == null) {
                val grant = managed.baseMinutesOn(weekdayIndex) * 60
                state = state.copy(
                    children = state.children + ChildWallet(
                        childId = managed.id,
                        dayKey = dayKey,
                        baseRemainingSec = grant,
                        baseGrantedSec = grant,
                        childWideBonusSec = managed.childWideBonusSec.coerceAtLeast(0),
                        childDeviceBonusSec = managed.childDeviceBonusSec.coerceAtLeast(0),
                    ),
                )
            } else if (existing.dayKey != dayKey) {
                val policySec = managed.baseMinutesOn(weekdayIndex) * 60
                val grant = (policySec - existing.carryoverPenaltySec).coerceAtLeast(0)
                val carry = (existing.carryoverPenaltySec - policySec).coerceAtLeast(0)
                state = state.copy(
                    children = state.children.map {
                        if (it.childId == managed.id) {
                            it.copy(
                                dayKey = dayKey,
                                baseRemainingSec = grant,
                                baseGrantedSec = grant,
                                carryoverPenaltySec = carry,
                                usedTodaySec = 0,
                            )
                        } else {
                            it
                        }
                    },
                )
            }
        }
        for (managed in family.devices) {
            if (state.device(managed.id) == null) {
                state = state.copy(
                    devices = state.devices + DeviceWallet(
                        deviceId = managed.id,
                        bonusRemainingSec = managed.bonusRemainingSec.coerceAtLeast(0),
                    ),
                )
            }
        }
        return state
    }

    fun totalRemainingSec(
        childId: String,
        deviceId: String,
        rewardBalanceMinutes: Int,
        deviceCommonUsable: Boolean,
    ): Int {
        val child = child(childId) ?: return 0
        var total = child.baseRemainingSec + child.childDeviceBonusSec +
            child.childWideBonusSec + rewardBalanceMinutes.coerceAtLeast(0) * 60
        if (deviceCommonUsable) total += device(deviceId)?.bonusRemainingSec ?: 0
        return total.coerceAtLeast(0)
    }

    data class DrawResult(
        val wallet: TimeWalletState,
        val ledger: RewardLedger,
        val delta: UsageDelta,
        val remainingTotalSec: Int,
    )

    /** Draw [seconds] through the §6.1 waterfall; clamped at zero. */
    fun draw(
        childId: String,
        deviceId: String,
        deviceCommonUsable: Boolean,
        seconds: Int,
        pkg: String,
        windowStartMs: Long,
        windowEndMs: Long,
        dayKey: String,
        ledger: RewardLedger,
        config: UsageConfig = UsageConfig(),
    ): DrawResult {
        require(seconds > 0) { "seconds must be > 0" }
        val child = child(childId) ?: error("unknown child $childId")
        val device = device(deviceId) ?: DeviceWallet(deviceId)
        var remaining = seconds

        val baseSec = minOf(remaining, child.baseRemainingSec.coerceAtLeast(0))
        remaining -= baseSec
        val childDeviceSec = minOf(remaining, child.childDeviceBonusSec.coerceAtLeast(0))
        remaining -= childDeviceSec
        val deviceCommonSec = if (deviceCommonUsable) {
            minOf(remaining, device.bonusRemainingSec.coerceAtLeast(0))
        } else {
            0
        }
        remaining -= deviceCommonSec

        // Child-wide: static seconds first, then reward-ledger minutes.
        val staticSec = minOf(remaining, child.childWideBonusSec.coerceAtLeast(0))
        remaining -= staticSec
        val ledgerBalanceMin = ledger.balanceMinutes(childId).coerceAtLeast(0)
        val ledgerSec = minOf(remaining, ledgerBalanceMin * 60)
        remaining -= ledgerSec
        val childWideSec = staticSec + ledgerSec

        val seq = nextSeq
        val deltaId = "usage-$deviceId-$seq"
        var newLedger = ledger
        var changeSec = 0
        if (ledgerSec > 0) {
            val spendMinutes = (ledgerSec + 59) / 60
            changeSec = spendMinutes * 60 - ledgerSec
            val outcome = ledger.spend(
                spendId = "spend-$dayKey-$deltaId",
                childId = childId,
                minutes = spendMinutes,
                createdAtMs = windowEndMs,
                dayKey = dayKey,
            )
            newLedger = outcome.ledger
        }

        val delta = UsageDelta(
            id = deltaId,
            childId = childId,
            deviceId = deviceId,
            dayKey = dayKey,
            seq = seq,
            pkg = pkg.replace('|', ' ').replace('\n', ' '),
            windowStartMs = windowStartMs,
            windowEndMs = windowEndMs,
            requestedSec = seconds,
            baseSec = baseSec,
            childDeviceSec = childDeviceSec,
            deviceCommonSec = deviceCommonSec,
            childWideSec = childWideSec,
        )
        val newChild = child.copy(
            baseRemainingSec = child.baseRemainingSec - baseSec,
            childDeviceBonusSec = child.childDeviceBonusSec - childDeviceSec,
            childWideBonusSec = child.childWideBonusSec - staticSec + changeSec,
            usedTodaySec = child.usedTodaySec + delta.appliedSec,
        )
        val newDevice = device.copy(
            bonusRemainingSec = device.bonusRemainingSec - deviceCommonSec,
        )
        val wallet = copy(
            children = children.map { if (it.childId == childId) newChild else it },
            devices = if (device(deviceId) == null) {
                devices + newDevice
            } else {
                devices.map { if (it.deviceId == deviceId) newDevice else it }
            },
            deltas = (deltas + delta).takeLast(config.maxDeltasKept),
            nextSeq = seq + 1,
        )
        return DrawResult(
            wallet = wallet,
            ledger = newLedger,
            delta = delta,
            remainingTotalSec = wallet.totalRemainingSec(
                childId, deviceId, newLedger.balanceMinutes(childId), deviceCommonUsable,
            ),
        )
    }

    data class PenaltyResult(
        val wallet: TimeWalletState,
        val todaySec: Int,
        val carryoverSec: Int,
    )

    /**
     * D02 penalty: today's base time first, the rest carries over to
     * the next 06:00 grant. Bonus pools are never touched.
     */
    fun applyPenalty(childId: String, minutes: Int): PenaltyResult {
        require(minutes >= 0) { "minutes must be >= 0" }
        val child = child(childId) ?: error("unknown child $childId")
        val totalSec = minutes * 60
        val todaySec = minOf(totalSec, child.baseRemainingSec.coerceAtLeast(0))
        val carrySec = totalSec - todaySec
        val wallet = copy(
            children = children.map {
                if (it.childId == childId) {
                    it.copy(
                        baseRemainingSec = it.baseRemainingSec - todaySec,
                        carryoverPenaltySec = it.carryoverPenaltySec + carrySec,
                    )
                } else {
                    it
                }
            },
        )
        return PenaltyResult(wallet, todaySec, carrySec)
    }

    fun serialize(): String {
        val lines = mutableListOf<String>()
        lines += "S|$nextSeq"
        for (c in children) {
            lines += listOf(
                "C", c.childId, c.dayKey, c.baseRemainingSec, c.baseGrantedSec,
                c.childWideBonusSec, c.childDeviceBonusSec, c.carryoverPenaltySec,
                c.usedTodaySec,
            ).joinToString("|")
        }
        for (d in devices) {
            lines += listOf(
                "D", d.deviceId, d.bonusRemainingSec,
                if (d.bonusAutoDrawForPersonal) 1 else 0,
            ).joinToString("|")
        }
        for (u in deltas) {
            lines += listOf(
                "U", u.id, u.childId, u.deviceId, u.dayKey, u.seq, u.pkg,
                u.windowStartMs, u.windowEndMs, u.requestedSec, u.baseSec,
                u.childDeviceSec, u.deviceCommonSec, u.childWideSec,
            ).joinToString("|")
        }
        return lines.joinToString("\n")
    }

    companion object {
        /** Malformed lines are skipped, never fatal. */
        fun deserialize(raw: String?): TimeWalletState {
            if (raw.isNullOrBlank()) return TimeWalletState()
            var nextSeq = 1L
            val children = mutableListOf<ChildWallet>()
            val devices = mutableListOf<DeviceWallet>()
            val deltas = mutableListOf<UsageDelta>()
            for (line in raw.lineSequence()) {
                val p = line.split("|")
                try {
                    when (p.firstOrNull()) {
                        "S" -> if (p.size == 2) nextSeq = p[1].toLong().coerceAtLeast(1)
                        "C" -> if (p.size == 9) {
                            children += ChildWallet(
                                childId = p[1], dayKey = p[2],
                                baseRemainingSec = p[3].toInt(),
                                baseGrantedSec = p[4].toInt(),
                                childWideBonusSec = p[5].toInt(),
                                childDeviceBonusSec = p[6].toInt(),
                                carryoverPenaltySec = p[7].toInt(),
                                usedTodaySec = p[8].toInt(),
                            )
                        }
                        "D" -> if (p.size == 4) {
                            devices += DeviceWallet(
                                deviceId = p[1],
                                bonusRemainingSec = p[2].toInt(),
                                bonusAutoDrawForPersonal = p[3] == "1",
                            )
                        }
                        "U" -> if (p.size == 14) {
                            deltas += UsageDelta(
                                id = p[1], childId = p[2], deviceId = p[3],
                                dayKey = p[4], seq = p[5].toLong(), pkg = p[6],
                                windowStartMs = p[7].toLong(),
                                windowEndMs = p[8].toLong(),
                                requestedSec = p[9].toInt(),
                                baseSec = p[10].toInt(),
                                childDeviceSec = p[11].toInt(),
                                deviceCommonSec = p[12].toInt(),
                                childWideSec = p[13].toInt(),
                            )
                        }
                    }
                } catch (e: Exception) {
                    // Skip the corrupt line; the rest of the wallet survives.
                }
            }
            val maxSeq = deltas.maxOfOrNull { it.seq } ?: 0L
            return TimeWalletState(
                children = children.distinctBy { it.childId },
                devices = devices.distinctBy { it.deviceId },
                deltas = deltas.distinctBy { it.id },
                nextSeq = maxOf(nextSeq, maxSeq + 1),
            )
        }
    }
}
