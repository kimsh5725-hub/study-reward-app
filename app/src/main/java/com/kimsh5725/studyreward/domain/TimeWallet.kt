package com.kimsh5725.studyreward.domain

/**
 * Local time wallet + 1-minute usage deltas (SCREEN_PLAN §6.1/§6.2b).
 *
 * Child-facing model (confirmed 2026-12-23): a child's own time is
 * base time + one unified bonus balance (parent grants, problem
 * rewards and random grants all land in the same bonus pool) +
 * leftover time from before ("지난번 남은 시간", [ChildWallet.carriedRemainingSec]).
 * Device bonus is NOT child time: it only opens that one device for a
 * while, so it is never added into the child's total.
 *
 * Pools, in draw order (waterfall):
 *  1. device temporary-open time (only when usable for this profile;
 *     while it lasts, the child's own time is preserved untouched)
 *  2. today's base time (refilled at [RewardLedgerConfig.resetHour],
 *     never rolls over; penalties never carry to tomorrow, #181)
 *  3. unified bonus: child+device bonus (narrowest), then the static
 *     child-wide pool plus the reward-ledger balance (CREDIT-SPEND
 *     minutes). Drawing from the ledger part appends an idempotent
 *     SPEND entry; a sub-minute remainder is returned to the static
 *     pool as change so seconds stay exact.
 *  4. leftover time from before (carried), only after today's pools
 *     are empty.
 *
 * Every draw appends a [UsageDelta] (deviceId+seq idempotency key),
 * which is exactly the pending-delta queue the Firebase step uploads
 * to families/{familyId}/usageLedger/{dateKey}/deltas. Tunable values
 * live in [UsageConfig] so they can change without restructuring.
 */
data class UsageConfig(
    val deltaSec: Int = 60,
    val maxDeltasKept: Int = 1000,
    /**
     * Largest wall gap one tick may charge (#3 P0-3). Polling is 8s;
     * a busy main thread or a delayed wake used to lose everything past
     * 15s. Gaps up to this many seconds are charged in full (catch-up),
     * anything larger is an abnormal jump and clamps here so a clock /
     * Doze anomaly cannot dump hours into one draw.
     */
    val maxCatchUpSec: Int = 120,
) {
    init {
        require(deltaSec > 0) { "deltaSec must be > 0" }
        require(maxDeltasKept > 0) { "maxDeltasKept must be > 0" }
        require(maxCatchUpSec >= deltaSec) { "maxCatchUpSec must be >= deltaSec" }
    }
}

data class ChildWallet(
    val childId: String,
    val dayKey: String,
    val baseRemainingSec: Int,
    val baseGrantedSec: Int,
    val childWideBonusSec: Int = 0,
    val childDeviceBonusSec: Int = 0,
    /** Leftover time from before ("지난번 남은 시간"); drawn last. */
    val carriedRemainingSec: Int = 0,
    /**
     * Legacy carry-over penalty (pre-#181). Penalties no longer carry
     * over and any balance left here is extinguished on sight
     * (user decision 2026-12-25); the field stays only so old
     * serialized wallets still parse.
     */
    val carryoverPenaltySec: Int = 0,
    val usedTodaySec: Int = 0,
    /**
     * True once the one-time settlement migration ran for this child
     * (legacy bonus/ledger balance moved 100% into carried time).
     * Wallets created after the feature start migrated.
     */
    val settlementMigrated: Boolean = false,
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
    val carriedSec: Int = 0,
) {
    val appliedSec: Int
        get() = baseSec + childDeviceSec + deviceCommonSec + childWideSec + carriedSec
    val insufficientSec: Int get() = (requestedSec - appliedSec).coerceAtLeast(0)

    /**
     * Plausibility check for usage deltas before applying them (#5 review
     * HIGH): each pool part must be 0..requestedSec, the sum may never
     * exceed the requested seconds, and seq must be a sane positive id.
     * A forged/corrupt delta must never inflate or deflate pools.
     */
    fun isPlausible(): Boolean {
        if (requestedSec !in 1..60) return false
        if (seq !in 1L..MAX_SYNC_SEQ) return false
        val parts = listOf(baseSec, childDeviceSec, deviceCommonSec, childWideSec, carriedSec)
        if (parts.any { it < 0 || it > requestedSec }) return false
        return parts.sum() <= requestedSec
    }

    companion object {
        const val MAX_SYNC_SEQ = 1_000_000L
    }
}

data class TimeWalletState(
    val children: List<ChildWallet> = emptyList(),
    val devices: List<DeviceWallet> = emptyList(),
    val deltas: List<UsageDelta> = emptyList(),
    val nextSeq: Long = 1,
    /**
     * PENALTY ledger entry ids already deducted from this wallet
     * (v0.10.39). The parent deducts locally and records the id;
     * every other device deducts once when the entry syncs in.
     * Without this the child wallet never saw parent penalties.
     */
    val appliedPenaltyIds: Set<String> = emptySet(),
) {
    fun child(id: String): ChildWallet? = children.firstOrNull { it.childId == id }
    fun device(id: String): DeviceWallet? = devices.firstOrNull { it.deviceId == id }

    /** Drop one child's wallet + usage deltas (#197 real delete). */
    fun withoutChild(childId: String): TimeWalletState = copy(
        children = children.filterNot { it.childId == childId },
        deltas = deltas.filterNot { it.childId == childId },
        appliedPenaltyIds = appliedPenaltyIds.filterNot {
            it.startsWith("penalty-$childId-")
        }.toSet(),
    )

    /**
     * Seed wallets for new children/devices and run the 06:00 refill
     * when [dayKey] moved on. The full policy grant lands; a legacy
     * carry-over penalty is extinguished, never deducted (#181).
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
                        settlementMigrated = true,
                    ),
                )
            } else if (dayKey > existing.dayKey) {
                // Monotonic refill (#13 P1-9): a clock rollback
                // (dayKey < existing.dayKey) never re-grants base time.
                // #181: no carry-over penalty comes off the grant; any
                // legacy balance is extinguished (user 2026-12-25).
                val grant = managed.baseMinutesOn(weekdayIndex) * 60
                state = state.copy(
                    children = state.children.map {
                        if (it.childId == managed.id) {
                            it.copy(
                                dayKey = dayKey,
                                baseRemainingSec = grant,
                                baseGrantedSec = grant,
                                carryoverPenaltySec = 0,
                                usedTodaySec = 0,
                            )
                        } else {
                            it
                        }
                    },
                )
            } else if (existing.carryoverPenaltySec != 0) {
                // Same-day upgrade path: extinguish the legacy
                // carry-over now instead of at the next refill.
                state = state.copy(
                    children = state.children.map {
                        if (it.childId == managed.id) {
                            it.copy(carryoverPenaltySec = 0)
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

    /** Child-facing breakdown: base + unified bonus + leftover. */
    data class ChildTimeBreakdown(
        val baseSec: Int,
        val bonusSec: Int,
        val carriedSec: Int,
        /** Today's base grant before use (0 when unknown, e.g. remote preview). */
        val baseGrantedSec: Int = 0,
    ) {
        val totalSec: Int get() = baseSec + bonusSec + carriedSec

        /** Gross tiles under the remaining-time hero (see [todayTiles]). */
        data class TodayTimeTiles(
            val baseSec: Int,
            val bonusSec: Int,
            val carriedSec: Int,
            val penaltySec: Int,
        )

        /**
         * Tiles showing what was received today in total, not what
         * is left (2026-12-29 user: only the orange hero number
         * should count down; the tiles below stay fixed so
         * base + bonus + carried - penalty = remaining + used
         * today). Carried is derived from that identity, which
         * also folds any pre-existing bonus balance into 이월 —
         * it is leftover from before either way. When today's
         * base grant is unknown (remote preview), falls back to
         * the remaining pools.
         */
        fun todayTiles(
            todayBonusMinutes: Int,
            usedTodaySec: Int,
            penaltySec: Int,
        ): TodayTimeTiles {
            if (baseGrantedSec <= 0) {
                return TodayTimeTiles(baseSec, bonusSec, carriedSec, penaltySec)
            }
            val bonusGrossSec = todayBonusMinutes.coerceAtLeast(0) * 60
            val carriedGrossSec = (
                totalSec + usedTodaySec.coerceAtLeast(0) +
                    penaltySec.coerceAtLeast(0) - baseGrantedSec - bonusGrossSec
                ).coerceAtLeast(carriedSec)
            return TodayTimeTiles(
                baseSec = baseGrantedSec,
                bonusSec = bonusGrossSec,
                carriedSec = carriedGrossSec,
                penaltySec = penaltySec.coerceAtLeast(0),
            )
        }

        /**
         * Minute figures for the home card, rounded as one set
         * (2026-12-29 Gemini note, promised in the room): from the
         * same seconds snapshot, used minutes are floored and the
         * displayed remaining minutes are derived as
         * total received minutes - displayed used minutes, so
         * remaining + used always equals
         * base + bonus + carried - penalty on screen. Tile
         * minutes keep their labels (carried rounds up, the rest
         * floor). Actual deduction/expiry still uses the exact
         * seconds; this only fixes the display. When the gross
         * identity does not hold (unknown grant / remote preview,
         * or inconsistent pools), remaining falls back to the
         * plain ceiling of the actual remaining seconds, and an
         * exhausted balance always shows 0.
         */
        data class TodayDisplayMinutes(
            val baseMin: Int,
            val bonusMin: Int,
            val carriedMin: Int,
            val penaltyMin: Int,
            val usedMin: Int,
            val remainingMin: Int,
        ) {
            val totalMin: Int
                get() = baseMin + bonusMin + carriedMin - penaltyMin
        }

        fun todayDisplayMinutes(
            todayBonusMinutes: Int,
            usedTodaySec: Int,
            penaltySec: Int,
        ): TodayDisplayMinutes {
            val tiles = todayTiles(todayBonusMinutes, usedTodaySec, penaltySec)
            val usedSec = usedTodaySec.coerceAtLeast(0)
            val baseMin = tiles.baseSec.coerceAtLeast(0) / 60
            val bonusMin = tiles.bonusSec.coerceAtLeast(0) / 60
            val carriedMin = (tiles.carriedSec.coerceAtLeast(0) + 59) / 60
            val penaltyMin = tiles.penaltySec.coerceAtLeast(0) / 60
            val usedMin = usedSec / 60
            val identityHolds = baseGrantedSec > 0 &&
                tiles.baseSec + tiles.bonusSec + tiles.carriedSec -
                tiles.penaltySec == totalSec + usedSec
            val remainingMin = when {
                totalSec <= 0 -> 0
                identityHolds -> (baseMin + bonusMin + carriedMin -
                    penaltyMin - usedMin).coerceAtLeast(0)
                else -> (totalSec + 59) / 60
            }
            return TodayDisplayMinutes(
                baseMin = baseMin,
                bonusMin = bonusMin,
                carriedMin = carriedMin,
                penaltyMin = penaltyMin,
                usedMin = usedMin,
                remainingMin = remainingMin,
            )
        }
    }

    fun childTimeBreakdown(childId: String, rewardBalanceMinutes: Int): ChildTimeBreakdown {
        val child = child(childId) ?: return ChildTimeBreakdown(0, 0, 0)
        // SSOT stages 2-3 (#15): derived usage the pools have not
        // deducted yet comes off the breakdown in waterfall order,
        // so home display and lock (both read through here) use the
        // delta-derived value even before SsotShadow.reconcile has
        // folded it into the pools. After reconcile the excess is
        // 0, so this never double-counts. Missing deltas (derived
        // behind the counter) change nothing: no phantom time.
        //
        // v0.10.210: follow the exact same order as
        // SsotShadow.reconcile — base -> child-device bonus -> static
        // child-wide bonus -> carried — and leave the reward-ledger
        // balance untouched. A delta that drew from the ledger already
        // reduced it through its SPEND entry, so taking the excess out
        // of the lumped bonus pool (including rewardBalanceMinutes)
        // double-charged the ledger minutes and left carried unspent,
        // disagreeing with reconcile before it ran.
        var owed = SsotShadow.excessUsedSec(this, childId)
        fun take(poolSec: Int): Int {
            val used = minOf(poolSec.coerceAtLeast(0), owed)
            owed -= used
            return poolSec.coerceAtLeast(0) - used
        }
        val base = take(child.baseRemainingSec)
        val device = take(child.childDeviceBonusSec)
        val static = take(child.childWideBonusSec)
        val carried = take(child.carriedRemainingSec)
        val bonus = device + static +
            rewardBalanceMinutes.coerceAtLeast(0) * 60
        return ChildTimeBreakdown(
            baseSec = base,
            bonusSec = bonus,
            carriedSec = carried,
            baseGrantedSec = child.baseGrantedSec.coerceAtLeast(0),
        )
    }

    /**
     * The child's own remaining time. Device temporary-open time is
     * deliberately excluded: it is not the child's balance.
     */
    fun personalRemainingSec(childId: String, rewardBalanceMinutes: Int): Int =
        childTimeBreakdown(childId, rewardBalanceMinutes).totalSec

    /** Temporary-open time left on this device alone (0 = hidden). */
    fun deviceOpenRemainingSec(deviceId: String): Int =
        (device(deviceId)?.bonusRemainingSec ?: 0).coerceAtLeast(0)

    /**
     * Time the device may stay unlocked: the child's own time plus,
     * when usable for this profile, the device temporary-open time.
     * Lock decisions use this; child/parent totals use
     * [personalRemainingSec].
     */
    fun usableRemainingSec(
        childId: String,
        deviceId: String,
        rewardBalanceMinutes: Int,
        deviceCommonUsable: Boolean,
    ): Int = personalRemainingSec(childId, rewardBalanceMinutes) +
        if (deviceCommonUsable) deviceOpenRemainingSec(deviceId) else 0

    /** Kept for callers that show the child's total: personal only. */
    fun totalRemainingSec(
        childId: String,
        deviceId: String,
        rewardBalanceMinutes: Int,
        deviceCommonUsable: Boolean,
    ): Int = personalRemainingSec(childId, rewardBalanceMinutes)

    data class DrawResult(
        val wallet: TimeWalletState,
        val ledger: RewardLedger,
        val delta: UsageDelta,
        /** Personal + device-open: what lock decisions check. */
        val remainingTotalSec: Int,
        val remainingPersonalSec: Int,
        val remainingDeviceOpenSec: Int,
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
        // SSOT (#15): draw from derived pools; excess derived
        // usage is folded in first so it cannot be spent twice.
        val start = SsotShadow.reconcile(this)
        val child = start.child(childId) ?: error("unknown child $childId")
        val device = start.device(deviceId) ?: DeviceWallet(deviceId)
        var remaining = seconds

        // Device temporary-open time is spent first and alone: while
        // it lasts, the child's own time does not decrease. When it
        // reaches zero mid-draw, the rest falls through to personal
        // pools (auto-return to personal mode); with no personal
        // time left, remainingTotalSec hits 0 and the guard locks.
        val deviceCommonSec = if (deviceCommonUsable) {
            minOf(remaining, device.bonusRemainingSec.coerceAtLeast(0))
        } else {
            0
        }
        remaining -= deviceCommonSec
        val baseSec = minOf(remaining, child.baseRemainingSec.coerceAtLeast(0))
        remaining -= baseSec
        val childDeviceSec = minOf(remaining, child.childDeviceBonusSec.coerceAtLeast(0))
        remaining -= childDeviceSec

        // Child-wide: static seconds first, then reward-ledger minutes.
        val staticSec = minOf(remaining, child.childWideBonusSec.coerceAtLeast(0))
        remaining -= staticSec
        val ledgerBalanceMin = ledger.balanceMinutes(childId).coerceAtLeast(0)
        val ledgerSec = minOf(remaining, ledgerBalanceMin * 60)
        remaining -= ledgerSec
        val childWideSec = staticSec + ledgerSec
        // Leftover time from before is touched only once today's
        // base + bonus are empty.
        val carriedSec = minOf(remaining, child.carriedRemainingSec.coerceAtLeast(0))
        remaining -= carriedSec

        val seq = start.nextSeq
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
            carriedSec = carriedSec,
        )
        val newChild = child.copy(
            baseRemainingSec = child.baseRemainingSec - baseSec,
            childDeviceBonusSec = child.childDeviceBonusSec - childDeviceSec,
            childWideBonusSec = child.childWideBonusSec - staticSec + changeSec,
            carriedRemainingSec = child.carriedRemainingSec - carriedSec,
            // Device-open seconds are not the child's usage.
            usedTodaySec = child.usedTodaySec + delta.appliedSec - deviceCommonSec,
        )
        val newDevice = device.copy(
            bonusRemainingSec = device.bonusRemainingSec - deviceCommonSec,
        )
        val wallet = start.copy(
            children = start.children.map {
                if (it.childId == childId) newChild else it
            },
            devices = if (start.device(deviceId) == null) {
                start.devices + newDevice
            } else {
                start.devices.map {
                    if (it.deviceId == deviceId) newDevice else it
                }
            },
            deltas = (start.deltas + delta).takeLast(config.maxDeltasKept),
            nextSeq = seq + 1,
        )
        return DrawResult(
            wallet = wallet,
            ledger = newLedger,
            delta = delta,
            remainingTotalSec = wallet.usableRemainingSec(
                childId, deviceId, newLedger.balanceMinutes(childId), deviceCommonUsable,
            ),
            remainingPersonalSec = wallet.personalRemainingSec(
                childId, newLedger.balanceMinutes(childId),
            ),
            remainingDeviceOpenSec = wallet.deviceOpenRemainingSec(deviceId),
        )
    }

    /** Parent bonus grant (P07): lands in the unified bonus pool. */
    fun grantBonus(childId: String, minutes: Int): TimeWalletState {
        require(minutes > 0) { "minutes must be > 0" }
        if (child(childId) == null) error("unknown child $childId")
        return copy(
            children = children.map {
                if (it.childId == childId) {
                    it.copy(childWideBonusSec = it.childWideBonusSec + minutes * 60)
                } else {
                    it
                }
            },
        )
    }

    /**
     * Apply usage deltas synced from the child device (#5 P1-1).
     *
     * The child device owns the real draw; the parent copies the same
     * consumption so its remaining time and 오늘 사용 match. Ledger SPEND
     * entries already reduce the ledger balance through the ledger merge,
     * so only the static-style pools (base / device / carried / static
     * child-wide bonus) are deducted here. Deltas from an older reward
     * day are recorded for idempotency without touching today's pools.
     * Idempotent by delta id. Returns (new state, applied count).
     */
    fun withRemoteUsage(
        remote: List<UsageDelta>,
        ledger: RewardLedger,
    ): Pair<TimeWalletState, Int> {
        if (remote.isEmpty()) return this to 0
        val known = deltas.map { it.id }.toSet()
        val fresh = remote
            .filter { it.id !in known }
            .distinctBy { it.id }
            .sortedBy { it.windowEndMs }
        if (fresh.isEmpty()) return this to 0
        var state = this
        var applied = 0
        for (delta in fresh) {
            // #5 review HIGH: reject implausible deltas outright.
            if (!delta.isPlausible()) continue
            val child = state.child(delta.childId) ?: continue
            // A future dayKey (clock ahead on the source device) is HELD,
            // not consumed by its id, so it can apply once the day arrives.
            if (delta.dayKey > child.dayKey) continue
            val sameDay = delta.dayKey == child.dayKey
            val spendMinutes = ledger.entries.firstOrNull {
                it.sessionId == "spend-${delta.dayKey}-${delta.id}"
            }?.creditedMinutes?.coerceAtLeast(0) ?: 0
            val staticWideSec = (delta.childWideSec - spendMinutes * 60)
                .coerceAtLeast(0)
            val updatedChild = if (sameDay) {
                child.copy(
                    baseRemainingSec =
                        (child.baseRemainingSec - delta.baseSec).coerceAtLeast(0),
                    childDeviceBonusSec =
                        (child.childDeviceBonusSec - delta.childDeviceSec)
                            .coerceAtLeast(0),
                    childWideBonusSec =
                        (child.childWideBonusSec - staticWideSec).coerceAtLeast(0),
                    carriedRemainingSec =
                        (child.carriedRemainingSec - delta.carriedSec).coerceAtLeast(0),
                    // Gemini #5: device-open time is not the child's usage;
                    // guard so a malformed delta can never reduce it below 0.
                    usedTodaySec = child.usedTodaySec +
                        (delta.appliedSec - delta.deviceCommonSec).coerceAtLeast(0),
                )
            } else {
                child
            }
            val updatedDevices = if (sameDay && delta.deviceCommonSec > 0) {
                state.devices.map {
                    if (it.deviceId == delta.deviceId) {
                        it.copy(
                            bonusRemainingSec =
                                (it.bonusRemainingSec - delta.deviceCommonSec)
                                    .coerceAtLeast(0),
                        )
                    } else {
                        it
                    }
                }
            } else {
                state.devices
            }
            state = state.copy(
                children = state.children.map {
                    if (it.childId == delta.childId) updatedChild else it
                },
                devices = updatedDevices,
                deltas = (state.deltas + delta).takeLast(UsageConfig().maxDeltasKept),
                nextSeq = maxOf(state.nextSeq, delta.seq + 1),
            )
            applied++
        }
        return state to applied
    }

    /**
     * Adopt the child device's carried balance for today (#256).
     * Settlement runs per device on local snapshots, so a parent
     * that settled before yesterday's usage deltas arrived keeps
     * an inflated carried pool that late deltas cannot fix (they
     * are recorded without touching today's pools). The child
     * device publishes its carried seconds; the parent copies
     * them verbatim for the same reward day. Other days and
     * unknown children are ignored, so a stale publish can never
     * resurrect yesterday's balance.
     */
    fun withRemoteCarried(
        childId: String,
        dayKey: String,
        carriedSec: Int,
    ): TimeWalletState {
        val child = child(childId) ?: return this
        if (child.dayKey != dayKey) return this
        val adopted = carriedSec.coerceAtLeast(0)
        if (child.carriedRemainingSec == adopted) return this
        return copy(
            children = children.map {
                if (it.childId == childId) {
                    it.copy(carriedRemainingSec = adopted)
                } else {
                    it
                }
            },
        )
    }

    /** Per-pool seconds one penalty deducted (#181). */
    data class PenaltyBreakdown(
        val baseSec: Int = 0,
        val deviceBonusSec: Int = 0,
        val staticBonusSec: Int = 0,
        val ledgerSec: Int = 0,
        val carriedSec: Int = 0,
    ) {
        val totalSec: Int
            get() = baseSec + deviceBonusSec + staticBonusSec +
                ledgerSec + carriedSec
        /** Whole ledger minutes spent (sub-minute part is change). */
        val ledgerMinutes: Int
            get() = if (ledgerSec > 0) (ledgerSec + 59) / 60 else 0
        val changeSec: Int get() = ledgerMinutes * 60 - ledgerSec

        /** This breakdown with [seconds] already spent, waterfall order. */
        fun minusWaterfall(seconds: Int): PenaltyBreakdown {
            var left = seconds.coerceAtLeast(0)
            fun take(pool: Int): Int {
                val used = minOf(left, pool.coerceAtLeast(0))
                left -= used
                return pool.coerceAtLeast(0) - used
            }
            return PenaltyBreakdown(
                baseSec = take(baseSec),
                deviceBonusSec = take(deviceBonusSec),
                staticBonusSec = take(staticBonusSec),
                ledgerSec = take(ledgerSec),
                carriedSec = take(carriedSec),
            )
        }
    }

    data class PenaltyResult(
        val wallet: TimeWalletState,
        val breakdown: PenaltyBreakdown,
        /** Child's own total left after the penalty (seconds). */
        val remainingTotalSec: Int,
    )

    /**
     * #181 penalty: deduct [seconds] from the child's TOTAL time in
     * the usage waterfall order (base -> child-device bonus ->
     * static child-wide bonus -> reward-ledger balance -> leftover),
     * clamped at zero; any excess is dropped, never carried to
     * tomorrow. Device temporary-open time is not the child's and
     * is never touched. The ledger part is spent in whole minutes
     * by the PENALTY entry the caller records
     * ([RewardLedger.penaltyBreakdown]); the sub-minute change
     * returns to the static pool here so seconds stay exact and
     * "전부 차감" really reaches 0.
     */
    fun applyPenalty(
        childId: String,
        seconds: Int,
        ledgerBalanceMinutes: Int,
        availableOverride: PenaltyBreakdown? = null,
    ): PenaltyResult {
        require(seconds >= 0) { "seconds must be >= 0" }
        // 2026-12-31: on a parent whose local wallet drifted below
        // the child device, the caller passes the child's published
        // pools as [availableOverride] and the penalty is planned
        // against those; the local pools only clamp in
        // withPenaltyBreakdown, and a parent wallet that has no
        // entry for the child yet must not block the penalty.
        // SSOT (#15): plan against derived pools, not phantom
        // seconds the deltas already spent.
        val reconciled = SsotShadow.reconcile(this)
        val available = availableOverride ?: reconciled.child(childId)?.let {
            PenaltyBreakdown(
                baseSec = it.baseRemainingSec.coerceAtLeast(0),
                deviceBonusSec = it.childDeviceBonusSec.coerceAtLeast(0),
                staticBonusSec = it.childWideBonusSec.coerceAtLeast(0),
                ledgerSec = ledgerBalanceMinutes.coerceAtLeast(0) * 60,
                carriedSec = it.carriedRemainingSec.coerceAtLeast(0),
            )
        } ?: error("unknown child $childId")
        var remaining = seconds
        fun take(poolSec: Int): Int {
            val used = minOf(remaining, poolSec.coerceAtLeast(0))
            remaining -= used
            return used
        }
        val breakdown = PenaltyBreakdown(
            baseSec = take(available.baseSec),
            deviceBonusSec = take(available.deviceBonusSec),
            staticBonusSec = take(available.staticBonusSec),
            ledgerSec = take(available.ledgerSec),
            carriedSec = take(available.carriedSec),
        )
        val wallet = reconciled.withPenaltyBreakdown(childId, breakdown)
        return PenaltyResult(
            wallet = wallet,
            breakdown = breakdown,
            remainingTotalSec = if (availableOverride != null) {
                (available.totalSec - breakdown.totalSec).coerceAtLeast(0)
            } else {
                wallet.personalRemainingSec(
                    childId,
                    ledgerBalanceMinutes - breakdown.ledgerMinutes,
                )
            },
        )
    }

    /**
     * Deduct a recorded penalty breakdown from the wallet pools
     * (remote apply). Pools clamp at zero: usage synced in the
     * meantime may already have spent part of a pool, and a penalty
     * must never drive a pool negative. The ledger part is NOT
     * deducted here — the PENALTY entry itself reduces the ledger
     * balance through the merge — only its change seconds land.
     */
    fun withPenaltyBreakdown(
        childId: String,
        breakdown: PenaltyBreakdown,
    ): TimeWalletState = copy(
        children = children.map {
            if (it.childId == childId) {
                // v0.10.48: deduct the TOTAL across pools in order,
                // carrying any shortfall to the next pool. Usage
                // synced in the meantime may have already spent the
                // pool the penalty was recorded against; clamping
                // each pool separately silently evaporated part of
                // the penalty and the devices diverged.
                var owed = breakdown.baseSec + breakdown.deviceBonusSec +
                    breakdown.staticBonusSec + breakdown.carriedSec
                fun take(available: Int): Int {
                    val used = minOf(available.coerceAtLeast(0), owed)
                    owed -= used
                    return available.coerceAtLeast(0) - used
                }
                val base = take(it.baseRemainingSec)
                val device = take(it.childDeviceBonusSec)
                val static = take(it.childWideBonusSec)
                val carried = take(it.carriedRemainingSec)
                it.copy(
                    baseRemainingSec = base,
                    childDeviceBonusSec = device,
                    childWideBonusSec = static + breakdown.changeSec,
                    carriedRemainingSec = carried,
                    carryoverPenaltySec = 0,
                )
            } else {
                it
            }
        },
    )

    /** Record a locally-applied penalty so sync never re-applies it. */
    fun markPenaltyApplied(penaltyId: String): TimeWalletState =
        if (penaltyId in appliedPenaltyIds) this
        else copy(appliedPenaltyIds = appliedPenaltyIds + penaltyId)

    /**
     * Apply PENALTY entries that arrived via ledger sync (v0.10.39
     * P0: a parent penalty only deducted on the parent phone; the
     * child wallet had no path to apply the synced record, so the
     * two devices disagreed by exactly the penalty). Idempotent by
     * entry id. An entry for a future reward day is held unmarked;
     * one from any earlier reward day is marked without deducting
     * (#181 no-carryover: a penalty issued yesterday but synced only
     * after today's 06:00 refill must not eat today's time, and
     * stale history on a fresh install must not either). Same-day
     * entries still deduct, including ones synced before the 06:00
     * boundary while the wallet dayKey is still the issue day.
     * Returns (new state, applied count).
     */
    fun withRemotePenalties(
        entries: List<RewardEntry>,
    ): Pair<TimeWalletState, Int> {
        var state = this
        var applied = 0
        for (entry in entries) {
            if (entry.kind != RewardEntryKind.PENALTY) continue
            if (entry.sessionId in state.appliedPenaltyIds) continue
            val child = state.child(entry.childId) ?: continue
            if (entry.dayKey > child.dayKey) continue
            state = if (entry.dayKey == child.dayKey) {
                if (entry.hasPenaltyBreakdown) {
                    // #181: deduct the exact recorded pools once. The
                    // ledger part already left the balance through
                    // the ledger merge, so it is not deducted again.
                    state.withPenaltyBreakdown(
                        entry.childId,
                        PenaltyBreakdown(
                            baseSec = entry.penaltyBaseSec,
                            deviceBonusSec = entry.penaltyDeviceBonusSec,
                            staticBonusSec = entry.penaltyStaticBonusSec,
                            ledgerSec = entry.penaltyLedgerSec,
                            carriedSec = entry.penaltyCarriedSec,
                        ),
                    )
                } else {
                    // Legacy base-only penalty: deduct base time; the
                    // old carry-over remainder is extinguished (#181).
                    state.copy(
                        children = state.children.map {
                            if (it.childId == entry.childId) {
                                it.copy(
                                    baseRemainingSec = (
                                        it.baseRemainingSec -
                                            entry.creditedMinutes * 60
                                        ).coerceAtLeast(0),
                                    carryoverPenaltySec = 0,
                                )
                            } else {
                                it
                            }
                        },
                    )
                }
            } else {
                state
            }.markPenaltyApplied(entry.sessionId)
            applied++
        }
        return state to applied
    }

    fun serialize(): String {
        val lines = mutableListOf<String>()
        lines += "S|$nextSeq"
        for (c in children) {
            lines += listOf(
                "C", c.childId, c.dayKey, c.baseRemainingSec, c.baseGrantedSec,
                c.childWideBonusSec, c.childDeviceBonusSec, c.carryoverPenaltySec,
                c.usedTodaySec, c.carriedRemainingSec,
                if (c.settlementMigrated) 1 else 0,
            ).joinToString("|")
        }
        for (d in devices) {
            lines += listOf(
                "D", d.deviceId, d.bonusRemainingSec,
                if (d.bonusAutoDrawForPersonal) 1 else 0,
            ).joinToString("|")
        }
        for (id in appliedPenaltyIds.sorted()) {
            lines += "P|$id"
        }
        for (u in deltas) {
            lines += listOf(
                "U", u.id, u.childId, u.deviceId, u.dayKey, u.seq, u.pkg,
                u.windowStartMs, u.windowEndMs, u.requestedSec, u.baseSec,
                u.childDeviceSec, u.deviceCommonSec, u.childWideSec, u.carriedSec,
            ).joinToString("|")
        }
        return lines.joinToString("\n")
    }

    companion object {
        /** Malformed lines are skipped, never fatal. */
        fun deserialize(raw: String?): TimeWalletState {
            if (raw.isNullOrBlank()) return TimeWalletState()
            var nextSeq = 1L
            val appliedPenaltyIds = mutableSetOf<String>()
            val children = mutableListOf<ChildWallet>()
            val devices = mutableListOf<DeviceWallet>()
            val deltas = mutableListOf<UsageDelta>()
            for (line in raw.lineSequence()) {
                val p = line.split("|")
                try {
                    when (p.firstOrNull()) {
                        "S" -> if (p.size == 2) nextSeq = p[1].toLong().coerceAtLeast(1)
                        "P" -> if (p.size == 2 && p[1].isNotBlank()) {
                            appliedPenaltyIds += p[1]
                        }
                        // 9 = pre-carried, 10 = pre-settlement-migration.
                        "C" -> if (p.size in 9..11) {
                            children += ChildWallet(
                                childId = p[1], dayKey = p[2],
                                baseRemainingSec = p[3].toInt(),
                                baseGrantedSec = p[4].toInt(),
                                childWideBonusSec = p[5].toInt(),
                                childDeviceBonusSec = p[6].toInt(),
                                carryoverPenaltySec = p[7].toInt(),
                                usedTodaySec = p[8].toInt(),
                                carriedRemainingSec =
                                    if (p.size >= 10) p[9].toInt() else 0,
                                settlementMigrated =
                                    p.size == 11 && p[10] == "1",
                            )
                        }
                        "D" -> if (p.size == 4) {
                            devices += DeviceWallet(
                                deviceId = p[1],
                                bonusRemainingSec = p[2].toInt(),
                                bonusAutoDrawForPersonal = p[3] == "1",
                            )
                        }
                        // 14 fields = pre-carried-pool format.
                        "U" -> if (p.size == 14 || p.size == 15) {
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
                                carriedSec = if (p.size == 15) p[14].toInt() else 0,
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
                appliedPenaltyIds = appliedPenaltyIds,
            )
        }
    }
}