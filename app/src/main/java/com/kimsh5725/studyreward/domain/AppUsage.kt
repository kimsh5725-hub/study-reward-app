package com.kimsh5725.studyreward.domain

/**
 * Per-app foreground usage for one reward day (user request
 * 2026-12-27: 앱별 사용시간). The child guard already attributes every
 * metering interval to the foreground package; those seconds are
 * accumulated here (including lock-allowed apps, which are free
 * while locked but still "used"), published on the device doc, and
 * shown on the parent home device card and the per-device settings.
 */
object AppUsage {

    /** Cap the published map so a device doc stays small. */
    const val MAX_PACKAGES = 50

    data class Entry(
        val packageName: String,
        val label: String,
        val seconds: Long,
    )

    /** Add [seconds] of foreground time for [packageName]. */
    fun record(
        usageSec: Map<String, Long>,
        packageName: String,
        seconds: Long,
        ownPackage: String,
    ): Map<String, Long> {
        if (seconds <= 0L || packageName.isBlank() ||
            packageName == ownPackage
        ) {
            return usageSec
        }
        val next = usageSec.toMutableMap()
        next[packageName] = (next[packageName] ?: 0L) + seconds
        if (next.size <= MAX_PACKAGES) return next
        // Keep the heaviest packages; a long tail of one-second
        // foreground blips must not evict the apps that matter.
        return next.entries
            .sortedByDescending { it.value }
            .take(MAX_PACKAGES)
            .associate { it.key to it.value }
    }

    /** Heaviest apps first, labels resolved from the published list. */
    fun top(
        usageSec: Map<String, Long>,
        labels: Map<String, String>,
        limit: Int = 10,
    ): List<Entry> = usageSec.entries
        .filter { it.value > 0L }
        .sortedByDescending { it.value }
        .take(limit)
        .map { (pkg, sec) ->
            Entry(pkg, labels[pkg]?.takeIf { it.isNotBlank() } ?: pkg, sec)
        }

    /** "1시간 5분" / "12분" / "40초" for one app's usage. */
    fun durationLabel(seconds: Long): String {
        val totalMin = seconds / 60
        return when {
            totalMin >= 60 && totalMin % 60L == 0L -> "${totalMin / 60}시간"
            totalMin >= 60 -> "${totalMin / 60}시간 ${totalMin % 60}분"
            totalMin > 0 -> "${totalMin}분"
            else -> "${seconds.coerceAtLeast(0L)}초"
        }
    }
}
