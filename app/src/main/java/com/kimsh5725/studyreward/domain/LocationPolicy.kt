package com.kimsh5725.studyreward.domain

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Location sampling transplanted from 달토끼 동선 (RouteRules,
 * shared by 피클 2026-12-25): stop 15m, walk 2m, non-BT car 1m,
 * accuracy over 100m discarded, stay radius 80m. Registered car
 * Bluetooth / home Wi-Fi / step counts do not exist in 다풀고 yet,
 * so those branches are skipped and speed decides the mode.
 */
object LocationPolicy {
    const val STOP_INTERVAL_MS = 15 * 60 * 1000L
    const val WALK_INTERVAL_MS = 120 * 1000L
    const val CAR_INTERVAL_MS = 60 * 1000L
    const val MAX_ACCURACY_M = 100.0
    const val STAY_RADIUS_M = 80.0
    const val MIN_PLACE_STAY_MS = 60 * 1000L
    const val CAR_SPEED_KMH = 10.0
    const val WALK_MAX_SPEED_KMH = 9.0
    const val STOP_SPEED_KMH = 2.0
    const val RETENTION_DAYS = 30L
    const val REQUEST_STALE_MS = 2 * 60 * 1000L

    enum class Mode { STOP, WALK, CAR }

    fun dayKey(recordedAtMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.KOREAN).format(Date(recordedAtMs))

    fun modeForSpeedKmh(speedKmh: Double?): Mode = when {
        speedKmh == null || speedKmh < STOP_SPEED_KMH -> Mode.STOP
        speedKmh >= CAR_SPEED_KMH -> Mode.CAR
        else -> Mode.WALK
    }

    fun intervalMs(mode: Mode): Long = when (mode) {
        Mode.STOP -> STOP_INTERVAL_MS
        Mode.WALK -> WALK_INTERVAL_MS
        Mode.CAR -> CAR_INTERVAL_MS
    }

    fun shouldUploadPeriodic(
        lastRecordedAtMs: Long?,
        lastLat: Double?,
        lastLng: Double?,
        recordedAtMs: Long,
        lat: Double,
        lng: Double,
        accuracyM: Double?,
        mode: Mode,
    ): Boolean {
        if (!validCoordinate(lat, lng)) return false
        if (accuracyM != null && accuracyM > MAX_ACCURACY_M) return false
        if (lastRecordedAtMs == null || lastLat == null || lastLng == null) {
            return true
        }
        val elapsed = recordedAtMs - lastRecordedAtMs
        if (elapsed < 0L) return false
        if (elapsed >= intervalMs(mode)) return true
        // Leaving the 80m stay radius is worth a point even inside
        // the stop interval, but never faster than the car cadence.
        return elapsed >= CAR_INTERVAL_MS &&
            distanceM(lastLat, lastLng, lat, lng) > STAY_RADIUS_M
    }

    data class StaySegment(
        val startMs: Long,
        val endMs: Long,
        val sampleCount: Int,
        val lat: Double,
        val lng: Double,
    ) {
        val isPlace: Boolean
            get() = endMs - startMs >= MIN_PLACE_STAY_MS || sampleCount >= 2
    }

    /**
     * Group consecutive points inside the 80m stay radius into one
     * stay, regardless of the time gap (달토끼 체류 병합 기준).
     * Input must be time-sorted (lat, lng, recordedAtMs).
     */
    fun staySegments(
        points: List<Triple<Double, Double, Long>>,
    ): List<StaySegment> {
        val segments = mutableListOf<StaySegment>()
        var anchor: Triple<Double, Double, Long>? = null
        var startMs = 0L
        var endMs = 0L
        var count = 0
        fun flush() {
            val a = anchor ?: return
            segments += StaySegment(startMs, endMs, count, a.first, a.second)
        }
        for (point in points) {
            val a = anchor
            if (a == null ||
                distanceM(a.first, a.second, point.first, point.second) > STAY_RADIUS_M
            ) {
                flush()
                anchor = point
                startMs = point.third
                count = 0
            }
            endMs = point.third
            count += 1
        }
        flush()
        return segments
    }

    fun validCoordinate(lat: Double, lng: Double): Boolean =
        lat in -90.0..90.0 && lng in -180.0..180.0 &&
            !(lat == 0.0 && lng == 0.0)

    fun distanceM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val earthRadiusM = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2).pow(2)
        return 2 * earthRadiusM * asin(sqrt(a).coerceAtMost(1.0))
    }

    fun retentionCutoffMs(nowMs: Long): Long =
        nowMs - RETENTION_DAYS * 24 * 60 * 60 * 1000L
}
