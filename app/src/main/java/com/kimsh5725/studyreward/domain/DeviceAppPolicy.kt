package com.kimsh5725.studyreward.domain

/**
 * Per-device allowed-app policy (user direction 2026-12-24).
 *
 * Installed apps differ per device, so the allowed list belongs to a
 * device, never to the family-common settings: 공통 설정 → 기기 관리 →
 * 기기별 설정. The child device publishes its launcher-app list; the
 * parent picks allowed apps from that device's own list; the child
 * device applies the result to its local guard state.
 *
 * There is deliberately no separate "만료 차단" (expired-app) list:
 * study time is one shared pool, not a per-app quota. While time
 * remains every app may run (and drains the pool); once it ends the
 * lock allows only [allowedPackages] and blocks everything else.
 */
data class InstalledApp(
    val label: String,
    val packageName: String,
)

data class DeviceAppPolicy(
    val installedApps: List<InstalledApp> = emptyList(),
    val allowedPackages: Set<String> = emptySet(),
    /** When the child device last published its installed list. */
    val installedAppsUpdatedAtMs: Long = 0L,
    /** When a parent last changed the allowed list. */
    val policyUpdatedAtMs: Long = 0L,
    /** Reward day the usage map belongs to (yyyy-MM-dd, 06:00 rollover). */
    val appUsageDayKey: String = "",
    /** Today foreground seconds per package, published by the child. */
    val appUsageSec: Map<String, Long> = emptyMap(),
    /** Display labels for usage packages not in [installedApps]. */
    val appUsageLabels: Map<String, String> = emptyMap(),
    /** When the child device last published usage. */
    val appUsageUpdatedAtMs: Long = 0L,
    /**
     * Battery percent published on the device doc, separate from
     * location (2026-12-27 user: 위치와 배터리는 분리). Null until
     * the child build that publishes it has run once.
     */
    val batteryLevel: Int? = null,
    val batteryCharging: Boolean = false,
    /** When the child device last published battery. */
    val batteryUpdatedAtMs: Long = 0L,
    /**
     * Last installed-list publish failure on the child device
     * (exception class name only, no message/PII), cleared on the
     * next successful publish. Parent screen shows it instead of
     * a bare "아직 안 올라왔어요" (2026-12-27).
     */
    val installedAppsPublishError: String = "",
    val installedAppsPublishErrorAtMs: Long = 0L,
    /**
     * Carried-time (이월) balance published by the child device
     * (#256, 2026-12-28). The wallet is local-only and each device
     * ran the 06:00 settlement on its own snapshot, so the parent
     * could overstate carried time when yesterday's usage deltas
     * had not arrived before it settled (parent 2시간2분 vs child
     * 1시간29분). The child device owns the real draw, so its
     * carried balance for [walletDayKey] is authoritative and the
     * parent adopts it. Empty child id = nothing published yet.
     */
    val walletChildId: String = "",
    val walletDayKey: String = "",
    val walletCarriedSec: Int = 0,
    val walletUpdatedAtMs: Long = 0L,
    /**
     * Child-home snapshot published by the child device itself
     * (2026-12-28 user: the parent '아이 화면' must show the
     * numbers actually on the child's phone, even when sync is
     * behind — never a parent-side recalculation dressed up as the
     * child screen). One snapshot, rendered verbatim by the parent
     * preview with [childHomeUpdatedAtMs] shown; mixing in parent
     * values would reintroduce the mismatch. Zero updatedAt =
     * nothing published yet (old child build).
     */
    val childHomeRemainingSec: Int = 0,
    val childHomeUsedTodaySec: Int = 0,
    val childHomeBaseSec: Int = 0,
    val childHomeBonusSec: Int = 0,
    val childHomePenaltySec: Int = 0,
    val childHomePlannedCarryMin: Int = 0,
    /** Today bonus minutes by source [공부·문제, 부모, 도전, 기타]. */
    val childHomeTodayBonusMin: List<Int> = emptyList(),
    val childHomeUpdatedAtMs: Long = 0L,
) {
    /** Labels for usage display: installed list first, then published. */
    fun usageLabels(): Map<String, String> =
        appUsageLabels + installedApps.associate { it.packageName to it.label }

    /**
     * Allowed entries that are no longer installed on this device are
     * dropped from display, but kept out of the effective set so a
     * reinstalled app does not silently become allowed again without
     * the parent seeing it in the list first.
     */
    fun prunedToInstalled(): DeviceAppPolicy {
        if (installedApps.isEmpty()) return this
        val installed = installedApps.map { it.packageName }.toSet()
        return copy(allowedPackages = allowedPackages intersect installed)
    }

    fun withAllowed(packageName: String, allowed: Boolean, nowMs: Long): DeviceAppPolicy =
        copy(
            allowedPackages = if (allowed) {
                allowedPackages + packageName
            } else {
                allowedPackages - packageName
            },
            policyUpdatedAtMs = nowMs,
        )

    companion object {
        /** Cap the published list so a device doc stays small. */
        const val MAX_INSTALLED_APPS = 300

        fun normalizeInstalled(apps: List<InstalledApp>, ownPackage: String): List<InstalledApp> =
            apps.asSequence()
                .filter { it.packageName.isNotBlank() && it.packageName != ownPackage }
                .map {
                    InstalledApp(
                        label = it.label.trim().ifBlank { it.packageName }.take(60),
                        packageName = it.packageName.trim(),
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
                .take(MAX_INSTALLED_APPS)
                .toList()
    }
}