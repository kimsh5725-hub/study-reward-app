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
 * Location sampling transplanted from 달토끼 동선 (RouteRules /
 * RoutePath / RouteLog / RouteCamera / RouteListOrder, #213):
 * stop 15m, walk 1m, non-BT car 30s (동선처럼 촘촘하게,
 * 2026-12-26), accuracy over 100m discarded,
 * stay radius 80m, stay pins from 15m, move sessions split after a
 * 30m stay, walk drawn dashed, GPS spikes removed from the drawn
 * line, camera moves only on explicit request, list newest first.
 * Registered car Bluetooth / home Wi-Fi / step counts do not exist
 * in 다풀고 yet, so those branches are skipped and speed (GPS, or
 * derived from the previous fix) decides the mode.
 */
object LocationPolicy {
    const val STOP_INTERVAL_MS = 15 * 60 * 1000L
    const val WALK_INTERVAL_MS = 60 * 1000L
    const val CAR_INTERVAL_MS = 30 * 1000L
    /** 실내 GPS 흔들림으로 찍히는 가짜 동선 최소 이동 거리. */
    const val MIN_ROUTE_STEP_M = 25.0
    const val MAX_ACCURACY_M = 100.0
    const val STAY_RADIUS_M = 80.0
    const val MIN_PLACE_STAY_MS = 60 * 1000L
    const val CAR_SPEED_KMH = 10.0
    const val WALK_MAX_SPEED_KMH = 9.0
    const val STOP_SPEED_KMH = 2.0
    const val RETENTION_DAYS = 90L
    const val REQUEST_STALE_MS = 2 * 60 * 1000L

    // Stage 2 places (집·학교·학원): parent picks a point and a
    // radius; enter/exit alerts use hysteresis + cooldown so a
    // child standing on the boundary does not spam notifications.
    const val PLACE_RADIUS_MIN_M = 50
    const val PLACE_RADIUS_MAX_M = 1000
    const val PLACE_RADIUS_DEFAULT_M = 150
    const val PLACE_EXIT_MARGIN_M = 50.0
    const val PLACE_EVENT_COOLDOWN_MS = 10 * 60 * 1000L
    const val PLACE_FIX_MAX_AGE_MS = 10 * 60 * 1000L

    // RoutePath / RouteScreen transplant (#213): a stay earns a
    // numbered map pin only from 15 minutes; a 30-minute stay ends
    // one move session and the next session takes the next colour;
    // drawn points closer than 8m are jitter; a drawn segment
    // shorter than 25m is not a move; samples further apart than
    // RouteLog.maxGapMs(15) are a recording gap, never bridged.
    const val PIN_MIN_STAY_MS = 15 * 60 * 1000L
    const val STAY_SPLIT_MS = 30 * 60 * 1000L
    const val JITTER_STEP_M = 8.0
    const val TRAIL_MIN_M = 25.0
    const val BRIDGE_MAX_M = 250.0
    const val MAX_GAP_MS = 45 * 60 * 1000L
    const val SPIKE_MIN_LEG_M = 40.0
    const val SPIKE_OFF_LINE_M = 35.0
    const val SPIKE_RETURN_RATIO = 2.6
    const val CAR_FAR_DISTANCE_M = 1500.0
    const val CAR_FAR_SPEED_KMH = 6.0

    /** RoutePath session palette: blue, green, orange, purple, teal. */
    private val SESSION_COLORS = intArrayOf(
        0xFF2F6FED.toInt(), 0xFF2FA36B.toInt(), 0xFFE8871E.toInt(),
        0xFF8B5CF6.toInt(), 0xFF0E9AA7.toInt(),
    )

    fun sessionColor(session: Int): Int =
        SESSION_COLORS[Math.abs(session) % SESSION_COLORS.size]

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
        lastAccuracyM: Double? = null,
    ): Boolean {
        if (!validCoordinate(lat, lng)) return false
        if (accuracyM != null && accuracyM > MAX_ACCURACY_M) return false
        if (lastRecordedAtMs == null || lastLat == null || lastLng == null) {
            return true
        }
        val elapsed = recordedAtMs - lastRecordedAtMs
        if (elapsed < 0L) return false
        // 정확도 반경 안의 흔들림은 실제 이동이 아니다. 실내에서
        // 58~100m 오차로 점이 튀어 도보·차량 동선처럼 찍히던
        // 원인이라, 평균 오차를 뺀 실이동으로 판정한다.
        val avgAccuracyM = ((accuracyM ?: 0.0) +
            (lastAccuracyM ?: accuracyM ?: 0.0)) / 2.0
        val effectiveM = (distanceM(lastLat, lastLng, lat, lng) -
            avgAccuracyM).coerceAtLeast(0.0)
        if (elapsed >= intervalMs(mode)) {
            // 이동 모드인데 실이동이 거의 없으면 흔들림이다.
            // 정지 간격까지 기다려 체류 점 하나로 남긴다.
            if (mode != Mode.STOP && elapsed < STOP_INTERVAL_MS &&
                effectiveM < MIN_ROUTE_STEP_M
            ) {
                return false
            }
            return true
        }
        // Leaving the 80m stay radius is worth a point even inside
        // the stop interval, but never faster than the car cadence.
        return elapsed >= CAR_INTERVAL_MS && effectiveM > STAY_RADIUS_M
    }

    data class StaySegment(
        val startMs: Long,
        val endMs: Long,
        val sampleCount: Int,
        val lat: Double,
        val lng: Double,
        val startIndex: Int = -1,
        val endIndex: Int = -1,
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
        var startIndex = -1
        var endIndex = -1
        fun flush() {
            val a = anchor ?: return
            segments += StaySegment(
                startMs, endMs, count, a.first, a.second,
                startIndex, endIndex,
            )
        }
        points.forEachIndexed { index, point ->
            val a = anchor
            if (a == null ||
                distanceM(a.first, a.second, point.first, point.second) > STAY_RADIUS_M
            ) {
                flush()
                anchor = point
                startMs = point.third
                startIndex = index
                count = 0
            }
            endMs = point.third
            endIndex = index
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

    data class RoutePoint(
        val lat: Double,
        val lng: Double,
        val recordedAtMs: Long,
        val mode: String,
    )

    /** One drawn line: move session + mode decide colour and dash. */
    data class DrawSegment(
        val session: Int,
        val mode: String,
        val points: List<RoutePoint>,
    )

    /**
     * RoutePath spike removal: B alone jumps off the A-C line and
     * comes back ((A-B+B-C)/A-C large, legs and off-line distance
     * over the thresholds). Real U-turns stay on the road line or
     * keep A-C long, so they survive. Display only; stored points
     * are never deleted.
     */
    fun despike(points: List<RoutePoint>): List<RoutePoint> {
        if (points.size < 3) return points
        val out = mutableListOf(points.first())
        for (i in 1 until points.size - 1) {
            val a = out.last()
            val b = points[i]
            val c = points[i + 1]
            val ab = distanceM(a.lat, a.lng, b.lat, b.lng)
            val bc = distanceM(b.lat, b.lng, c.lat, c.lng)
            val ac = distanceM(a.lat, a.lng, c.lat, c.lng)
            // ac == 0: B jumped away and the next fix landed back
            // on exactly A's coordinates; the return ratio is
            // unbounded, so it is a spike too (Gemini review).
            val spike = ab >= SPIKE_MIN_LEG_M && bc >= SPIKE_MIN_LEG_M &&
                offLineM(a, b, c) > SPIKE_OFF_LINE_M &&
                (ac <= 0.0 || (ab + bc) / ac >= SPIKE_RETURN_RATIO)
            if (!spike) out += b
        }
        out += points.last()
        return out
    }

    private fun offLineM(
        a: RoutePoint,
        b: RoutePoint,
        c: RoutePoint,
    ): Double {
        // Local equirectangular projection around A, in metres.
        val kx = 111_320.0 * cos(Math.toRadians(a.lat))
        val ky = 110_540.0
        val cx = (c.lng - a.lng) * kx
        val cy = (c.lat - a.lat) * ky
        val bx = (b.lng - a.lng) * kx
        val by = (b.lat - a.lat) * ky
        val len = sqrt(cx * cx + cy * cy)
        if (len <= 0.0) return sqrt(bx * bx + by * by)
        return Math.abs(cx * by - cy * bx) / len
    }

    /**
     * RoutePath drawn segments over the day's points: stay interiors
     * collapse to their pin (the line only touches the stay edge),
     * sessions split after a 30-minute stay, walk and non-walk never
     * share a segment (walk is dashed), recording gaps over
     * [MAX_GAP_MS] are not bridged, and sub-[JITTER_STEP_M] jitter
     * and sub-[TRAIL_MIN_M] stubs are dropped.
     */
    fun drawSegments(points: List<RoutePoint>): List<DrawSegment> {
        val pts = despike(points.sortedBy { it.recordedAtMs })
        if (pts.size < 2) return emptyList()
        val stays = staySegments(
            pts.map { Triple(it.lat, it.lng, it.recordedAtMs) },
        )
        val inStay = BooleanArray(pts.size)
        stays.filter { it.isPlace }.forEach { stay ->
            for (i in stay.startIndex..stay.endIndex) inStay[i] = true
        }
        fun sessionAt(index: Int): Int = stays.count { stay ->
            stay.isPlace && stay.endMs - stay.startMs >= STAY_SPLIT_MS &&
                stay.endIndex < index
        }
        val raw = mutableListOf<DrawSegment>()
        var current = mutableListOf<RoutePoint>()
        var currentStart = -1
        var anchor: RoutePoint? = null
        fun flush() {
            if (current.size >= 2) {
                val mode = current.firstOrNull {
                    it.mode == "walk" || it.mode == "car"
                }?.mode ?: "car"
                raw += DrawSegment(sessionAt(currentStart), mode, current)
            }
            current = mutableListOf()
            currentStart = -1
        }
        pts.forEachIndexed { index, point ->
            if (inStay[index]) {
                if (current.isNotEmpty()) {
                    current += point
                    flush()
                }
                anchor = point
                return@forEachIndexed
            }
            val prev = current.lastOrNull()
            if (prev != null) {
                val gap = point.recordedAtMs - prev.recordedAtMs
                // Compare against the last non-stop mode in the
                // segment: walk -> stop -> car must still break,
                // or the car leg is drawn dashed as walk.
                val lastMoveMode = current.lastOrNull {
                    it.mode == "walk" || it.mode == "car"
                }?.mode
                val modeBreak = lastMoveMode != null &&
                    point.mode != "stop" &&
                    (lastMoveMode == "walk") != (point.mode == "walk")
                if (gap > MAX_GAP_MS || modeBreak) {
                    flush()
                    // Bridge a mode change from the shared point so
                    // the two lines meet; never bridge a long gap.
                    if (gap <= MAX_GAP_MS &&
                        distanceM(
                            prev.lat, prev.lng, point.lat, point.lng,
                        ) <= BRIDGE_MAX_M
                    ) {
                        current += prev
                        currentStart = index - 1
                    }
                }
            }
            if (current.isEmpty()) {
                anchor?.let {
                    if (point.recordedAtMs - it.recordedAtMs <=
                        MAX_GAP_MS
                    ) {
                        current += it
                    }
                }
                currentStart = index
            }
            current += point
            anchor = null
        }
        flush()
        return raw.mapNotNull { segment ->
            val kept = mutableListOf<RoutePoint>()
            segment.points.forEach { point ->
                val last = kept.lastOrNull()
                if (last == null ||
                    distanceM(last.lat, last.lng, point.lat, point.lng) >=
                    JITTER_STEP_M
                ) {
                    kept += point
                }
            }
            val tail = segment.points.last()
            if (kept.last() != tail) kept += tail
            var lengthM = 0.0
            for (i in 1 until kept.size) {
                lengthM += distanceM(
                    kept[i - 1].lat, kept[i - 1].lng,
                    kept[i].lat, kept[i].lng,
                )
            }
            if (kept.size >= 2 && lengthM >= TRAIL_MIN_M) {
                segment.copy(points = kept)
            } else {
                null
            }
        }
    }

    /** Day distance over despiked points; gaps are not counted. */
    fun totalDistanceM(points: List<RoutePoint>): Double {
        val pts = despike(points.sortedBy { it.recordedAtMs })
        var total = 0.0
        for (i in 1 until pts.size) {
            if (pts[i].recordedAtMs - pts[i - 1].recordedAtMs in
                0..MAX_GAP_MS
            ) {
                total += distanceM(
                    pts[i - 1].lat, pts[i - 1].lng,
                    pts[i].lat, pts[i].lng,
                )
            }
        }
        return total
    }

    /**
     * Mode when GPS speed is missing (network fixes often have
     * none): derive it from displacement since the previous fix,
     * with RoutePath's far-car rule (1.5km+ at 6km/h+ is a car even
     * below the 10km/h threshold).
     */
    fun resolveMode(
        gpsSpeedKmh: Double?,
        displacementM: Double,
        elapsedMs: Long,
        accuracyM: Double? = null,
        lastAccuracyM: Double? = null,
    ): Mode {
        // 오차 반경 안의 이동은 속도로 치지 않는다. 실내 오차
        // (58~81m)가 1~2분 간격으로 튀면 평균 속도가 차량
        // 기준을 넘어 '차량'으로 찍혔다 (2026-12-26).
        val avgAccuracyM = ((accuracyM ?: 0.0) +
            (lastAccuracyM ?: accuracyM ?: 0.0)) / 2.0
        val effectiveM = (displacementM - avgAccuracyM)
            .coerceAtLeast(0.0)
        val derivedKmh = if (elapsedMs > 0L) {
            (effectiveM / 1000.0) / (elapsedMs / 3_600_000.0)
        } else {
            null
        }
        if (effectiveM >= CAR_FAR_DISTANCE_M &&
            (derivedKmh ?: 0.0) >= CAR_FAR_SPEED_KMH
        ) {
            return Mode.CAR
        }
        // 정확도가 나쁠 때의 GPS 속도는 믿지 않고 실이동으로
        // 판정한다. 또 오차가 클 때 짧은 이동만으로 차량이라
        // 하지 않는다 (실제 차량은 1분에도 수백 m를 간다).
        val poorAccuracy = (accuracyM ?: 0.0) > 50.0
        val speedKmh = if (poorAccuracy) {
            derivedKmh
        } else {
            gpsSpeedKmh ?: derivedKmh
        }
        val mode = modeForSpeedKmh(speedKmh)
        return if (mode == Mode.CAR && poorAccuracy &&
            displacementM < 250.0
        ) {
            Mode.WALK
        } else {
            mode
        }
    }

    fun retentionCutoffMs(nowMs: Long): Long =
        nowMs - RETENTION_DAYS * 24 * 60 * 60 * 1000L

    enum class PlaceTransition { ENTER, EXIT }

    /**
     * Decide an enter/exit event for one place.
     *
     * [wasInside] is null on the first observation after the place
     * was created (or app data was cleared): that only seeds the
     * state and never alerts, so registering 집 while the child is
     * already home does not fire a fake "도착". Entry needs the fix
     * inside [radiusM]; exit needs it beyond radius + margin (or
     * radius + accuracy, whichever is larger) so GPS jitter on the
     * boundary cannot flip-flop. Fixes worse than [MAX_ACCURACY_M]
     * and transitions inside the cooldown return null and the
     * caller keeps the old state, so a real crossing still alerts
     * once the cooldown passes.
     */
    fun placeTransition(
        wasInside: Boolean?,
        distanceToPlaceM: Double,
        radiusM: Int,
        accuracyM: Double?,
        lastEventAtMs: Long,
        recordedAtMs: Long,
    ): PlaceTransition? {
        if (accuracyM != null && accuracyM > MAX_ACCURACY_M) return null
        if (wasInside == null) return null
        val radius = radiusM.coerceIn(PLACE_RADIUS_MIN_M, PLACE_RADIUS_MAX_M)
        val transition = when {
            !wasInside && distanceToPlaceM <= radius ->
                PlaceTransition.ENTER
            wasInside && distanceToPlaceM >
                radius + maxOf(PLACE_EXIT_MARGIN_M, accuracyM ?: 0.0) ->
                PlaceTransition.EXIT
            else -> return null
        }
        if (lastEventAtMs > 0L &&
            recordedAtMs - lastEventAtMs < PLACE_EVENT_COOLDOWN_MS
        ) {
            return null
        }
        return transition
    }

    /** Seeded inside/outside for a first observation (no alert). */
    fun placeInside(distanceToPlaceM: Double, radiusM: Int): Boolean =
        distanceToPlaceM <=
            radiusM.coerceIn(PLACE_RADIUS_MIN_M, PLACE_RADIUS_MAX_M)
}