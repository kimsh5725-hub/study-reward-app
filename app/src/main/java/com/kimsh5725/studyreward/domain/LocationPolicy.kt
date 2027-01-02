package com.kimsh5725.studyreward.domain

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Location sampling transplanted from 달토끼 동선 (RouteRules /
 * RoutePath / RouteLog / RouteStatus / RouteListOrder, #213 and
 * the 2026-12-26 "모두 동선과 동일하게" pass): stop 15m (2m until
 * 3 consecutive still samples settle it), walk 2m, non-BT car 1m,
 * car while charging 30s, accuracy over 100m discarded, stay
 * radius 80m around the running-average centre, representative
 * stays numbered like RoutePath, move sessions split after a
 * 30m stay (the day's first stay never splits), walk drawn
 * dashed, GPS spikes removed from the drawn line, camera moves
 * only on explicit request, list newest first.
 * Registered car Bluetooth / home Wi-Fi / step counts do not exist
 * in 다풀고 yet, so those branches take RouteRules' unknown-steps
 * path: average speed since the last recorded point (동선 does
 * not use GPS speed) and whether it moved past the 80m radius
 * decide the mode. The one deliberate deviation is shrinking the
 * displacement by the average accuracy radius first, so indoor
 * jitter that 동선's step sensor would veto cannot fake a move.
 */
object LocationPolicy {
    const val STOP_INTERVAL_MS = 15 * 60 * 1000L
    const val WALK_INTERVAL_MS = 2 * 60 * 1000L
    const val CAR_INTERVAL_MS = 60 * 1000L
    const val CAR_CHARGING_INTERVAL_MS = 30 * 1000L
    /** RouteRules.STOP_SAMPLES: still samples before stop settles. */
    const val STOP_SAMPLES = 3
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
    // Map pin size, exactly as 달토끼 동선 RouteScreen draws its
    // visit pins (2026-12-27 user: 동선 로직 그대로): a normal
    // numbered pin is 26x35dp and the selected one 32x43dp.
    // Forcing the tall default pin into a square (the previous
    // zoom-scaled size) is what made it look wide and squashed.
    // The parking-style pin (장소·고른 위치) is 28x38dp there.
    const val MARKER_WIDTH_DP = 26
    const val MARKER_HEIGHT_DP = 35
    const val MARKER_SELECTED_WIDTH_DP = 32
    const val MARKER_SELECTED_HEIGHT_DP = 43
    const val PLACE_MARKER_WIDTH_DP = 28
    const val PLACE_MARKER_HEIGHT_DP = 38

    // RouteLog.INTERVALS / DEFAULT_INTERVAL: the base (stop)
    // collection interval the parent picks, in minutes.
    val INTERVAL_MINUTES = listOf(10, 15, 20, 30, 60)
    const val DEFAULT_INTERVAL_MINUTES = 15
    /** Battery thresholds the parent can pick for the saver. */
    val LOW_BATTERY_THRESHOLDS = listOf(10, 20, 30, 50)
    const val DEFAULT_LOW_BATTERY_THRESHOLD = 20
    const val DEFAULT_LOW_BATTERY_INTERVAL_MINUTES = 30

    fun normalizeIntervalMinutes(minutes: Int): Int =
        if (minutes in INTERVAL_MINUTES) {
            minutes
        } else {
            DEFAULT_INTERVAL_MINUTES
        }

    fun normalizeLowBatteryThreshold(percent: Int): Int =
        if (percent in LOW_BATTERY_THRESHOLDS) {
            percent
        } else {
            DEFAULT_LOW_BATTERY_THRESHOLD
        }

    /**
     * Per-device collection settings (위치 설정, 2026-12-27):
     * the 동선 base interval plus a battery-based stretch of
     * that same base interval. 동선 has no battery setting of
     * its own, so the saver only moves the base interval up
     * the 동선 ladder (10/15/20/30/60) while the child battery
     * is at or below the threshold and not charging; the
     * walk/car intervals keep following RouteRules.
     */
    data class CollectionSettings(
        val intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
        val batterySaverEnabled: Boolean = false,
        val lowBatteryThresholdPercent: Int =
            DEFAULT_LOW_BATTERY_THRESHOLD,
        val lowBatteryIntervalMinutes: Int =
            DEFAULT_LOW_BATTERY_INTERVAL_MINUTES,
    ) {
        fun normalized(): CollectionSettings = copy(
            intervalMinutes = normalizeIntervalMinutes(intervalMinutes),
            lowBatteryThresholdPercent =
                normalizeLowBatteryThreshold(lowBatteryThresholdPercent),
            lowBatteryIntervalMinutes =
                normalizeIntervalMinutes(lowBatteryIntervalMinutes),
        )

        /** Base interval in force for this battery state. */
        fun effectiveIntervalMinutes(
            batteryLevelPercent: Int?,
            charging: Boolean,
        ): Int {
            val base = normalizeIntervalMinutes(intervalMinutes)
            if (!batterySaverEnabled || charging ||
                batteryLevelPercent == null
            ) {
                return base
            }
            return if (batteryLevelPercent <=
                normalizeLowBatteryThreshold(lowBatteryThresholdPercent)
            ) {
                maxOf(
                    base,
                    normalizeIntervalMinutes(lowBatteryIntervalMinutes),
                )
            } else {
                base
            }
        }
    }
    const val STAY_SPLIT_MS = 30 * 60 * 1000L
    const val JITTER_STEP_M = 8.0
    const val TRAIL_MIN_M = 25.0
    // RoutePath.BRIDGE_MAX_M, kept for parity with 동선: it caps
    // bridging two already-drawn segments there. Here consecutive
    // recorded points always meet at a mode change (see
    // drawSegments), so this no longer caps that join.
    const val BRIDGE_MAX_M = 250.0
    const val MAX_GAP_MS = 45 * 60 * 1000L
    const val SPIKE_MIN_LEG_M = 40.0
    const val SPIKE_OFF_LINE_M = 35.0
    const val SPIKE_RETURN_RATIO = 2.6
    // Sparse sampling (both legs at least this far apart in
    // time): a lone point far off the A-C line whose detour
    // ratio clears a plain road corner (a right-angle corner
    // tops out near 1.41) is a jumped fix, not a turn
    // (2026-12-30 user report: one eastward fix between home
    // and school drew the route through a place never visited,
    // and the old 2.6 return ratio never caught it because
    // the next fix was the school, not back near home).
    const val SPIKE_SPARSE_GAP_MS = 5 * 60 * 1000L
    const val SPIKE_SPARSE_OFF_LINE_M = 80.0
    const val SPIKE_SPARSE_DETOUR_RATIO = 1.6
    // A fix this unsure of itself, sitting off the A-C line,
    // is not evidence the route really bent through it. The
    // ratio must still clear a plain right-angle road corner
    // (~1.41): at 1.35 a corner whose fix had no accuracy
    // (now counted as poor) was dropped as a spike, which
    // CI #298 caught. 1.5 keeps the corner and still drops
    // a real jumped fix, whose detour runs far higher.
    const val SPIKE_POOR_ACCURACY_M = 80.0
    const val SPIKE_POOR_ACCURACY_DETOUR_RATIO = 1.5
    // Faster than any leg a child actually travels: the point
    // teleported out and back.
    const val SPIKE_MAX_LEG_SPEED_KMH = 150.0
    // Indoor scatter (2026-12-30 user report): at a stay the
    // fix jumps a few hundred metres in a new direction every
    // minute at ~70m accuracy, so no point returns near its
    // predecessor and the A-B-C rules keep them all; the map
    // drew long spokes out of the stay. A poorly-accurate point
    // far from the median of its time neighbours, while those
    // neighbours cluster around that median, is scatter rather
    // than travel. Real travel spreads its neighbours along
    // the road, so the cluster test keeps it.
    const val SCATTER_WINDOW_MS = 15 * 60 * 1000L
    const val SCATTER_MIN_NEIGHBORS = 4
    const val SCATTER_CLUSTER_RADIUS_M = 120.0
    const val SCATTER_CLUSTER_MIN = 3
    const val SCATTER_CLUSTER_RATIO = 0.4
    const val SCATTER_MIN_DISTANCE_M = 100.0
    const val SCATTER_MIN_ACCURACY_M = 40.0
    // Sparse stays sample every 15m, so a jumped fix can have
    // fewer than SCATTER_MIN_NEIGHBORS neighbours inside the
    // 15m window and slip through (2026-12-30 16:58, 82m: the
    // line, the distance and a fake place exit all kept it).
    // The sparse fallback widens the neighbour window and
    // lowers the count, but only for a fix that is itself
    // untrustworthy, so an accurate sparse arrival survives.
    const val SCATTER_SPARSE_WINDOW_MS = 60 * 60 * 1000L
    const val SCATTER_SPARSE_MIN_NEIGHBORS = 3
    // A place enter/exit is never confirmed by one weak fix
    // (no accuracy, >=60m, or network): it needs a second
    // consecutive fix agreeing, within this window.
    const val PLACE_WEAK_ACCURACY_M = 60.0
    const val PLACE_CONFIRM_WINDOW_MS = 30 * 60 * 1000L
    // A weak exit followed by a weak re-enter of the same
    // place inside this window is a jumped-fix pair already
    // recorded by an older build; the list hides the pair.
    const val PLACE_FALSE_PAIR_WINDOW_MS = 20 * 60 * 1000L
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

    fun intervalMs(
        mode: Mode,
        charging: Boolean = false,
        stopSamples: Int = STOP_SAMPLES,
        baseIntervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
    ): Long {
        // RouteRules.nextIntervalSeconds without car Bluetooth /
        // home Wi-Fi: charging car 30s, non-BT car 1m, walk
        // min(base, 2m), stop min(base, 2m) until settled
        // (3 still samples), then the picked base interval.
        val baseMs = normalizeIntervalMinutes(baseIntervalMinutes) *
            60_000L
        return when (mode) {
            Mode.CAR ->
                if (charging) {
                    CAR_CHARGING_INTERVAL_MS
                } else {
                    CAR_INTERVAL_MS
                }
            Mode.WALK -> minOf(baseMs, WALK_INTERVAL_MS)
            Mode.STOP ->
                if (stopSamples >= STOP_SAMPLES) {
                    baseMs
                } else {
                    minOf(baseMs, WALK_INTERVAL_MS)
                }
        }
    }

    /** RouteRules.modeText: stop reads as staying, not halted. */
    fun modeText(mode: String): String = when (mode) {
        "car" -> "🚗 차량"
        "walk" -> "🚶 도보"
        "stop" -> "📍 체류 중"
        else -> "📍 확인 중"
    }

    /** RouteRules.intervalText + RouteStatus badge: `주기 2분`. */
    fun intervalBadge(
        mode: String,
        baseIntervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
        charging: Boolean = false,
    ): String {
        val base = normalizeIntervalMinutes(baseIntervalMinutes)
        val seconds = when (mode) {
            "car" -> if (charging) {
                (CAR_CHARGING_INTERVAL_MS / 1000L).toInt()
            } else {
                (CAR_INTERVAL_MS / 1000L).toInt()
            }
            "walk" -> minOf(base * 60, (WALK_INTERVAL_MS / 1000L).toInt())
            else -> base * 60
        }
        val text = if (seconds < 60) "${seconds}초" else "${seconds / 60}분"
        return "주기 $text"
    }

    /** RouteLog.kmText: under 1km in metres, else one decimal. */
    fun kmText(meters: Double): String =
        if (meters < 1000.0) {
            "${Math.round(meters)}m"
        } else {
            String.format(Locale.KOREAN, "%.1fkm", meters / 1000.0)
        }

    /** RouteLog.durationText: `9시간 30분` / `45분` / `1분 미만`. */
    fun durationText(seconds: Long): String {
        if (seconds < 60L) return "1분 미만"
        val min = seconds / 60L
        val h = min / 60L
        val m = min % 60L
        return if (h > 0L) {
            "$h" + "시간" + if (m > 0L) " $m" + "분" else ""
        } else {
            "$m" + "분"
        }
    }

    /** RoutePath.sessionLabel: `세션 N`, 1-based. */
    fun sessionLabel(session: Int): String =
        "세션 ${Math.max(0, session) + 1}"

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
        charging: Boolean = false,
        stopSamples: Int = STOP_SAMPLES,
        baseIntervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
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
        val baseMs = normalizeIntervalMinutes(baseIntervalMinutes) *
            60_000L
        if (elapsed >=
            intervalMs(mode, charging, stopSamples, baseIntervalMinutes)
        ) {
            // 이동 모드인데 실이동이 거의 없으면 흔들림이다.
            // 정지 간격까지 기다려 체류 점 하나로 남긴다.
            if (mode != Mode.STOP && elapsed < baseMs &&
                effectiveM < MIN_ROUTE_STEP_M
            ) {
                return false
            }
            return true
        }
        // Leaving the 80m stay radius is worth a point even inside
        // the stop interval, but never faster than the non-BT car
        // cadence (1m).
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

    /** A registered place (집·학교·학원) for stay merging. */
    data class StayPlace(
        val lat: Double,
        val lng: Double,
        val radiusM: Int,
    )

    /**
     * Group consecutive points into stays the RouteLog way: a
     * point merges into the current stay while it is within the
     * 80m radius of the stay centre, and the centre follows the
     * running average of merged points, regardless of the time
     * gap. Input must be time-sorted (lat, lng, recordedAtMs).
     *
     * Registered places override the fixed radius (2026-12-26
     * user: 같은 집이면 새로운 세션으로 안 잡히고 체류 시간만
     * 늘려줘): while the current stay and the new point are both
     * inside the same registered place, indoor GPS jumping past
     * 80m still extends the same stay instead of splitting it
     * (and, after 30 minutes, splitting the session). The place
     * identity is kept for the whole stay, so a centre that
     * drifts toward the edge cannot lose it; a point inside a
     * different place, or outside every place and past 80m,
     * starts a new stay as before.
     */
    fun staySegments(
        points: List<Triple<Double, Double, Long>>,
        places: List<StayPlace> = emptyList(),
    ): List<StaySegment> {
        fun placeIndexFor(lat: Double, lng: Double): Int =
            places.indices
                .filter {
                    distanceM(places[it].lat, places[it].lng, lat, lng) <=
                        places[it].radiusM
                }
                .minByOrNull {
                    distanceM(places[it].lat, places[it].lng, lat, lng)
                } ?: -1
        val segments = mutableListOf<StaySegment>()
        var centreLat = 0.0
        var centreLng = 0.0
        var startMs = 0L
        var endMs = 0L
        var count = 0
        var startIndex = -1
        var endIndex = -1
        var placeIndex = -1
        fun flush() {
            if (count == 0) return
            segments += StaySegment(
                startMs, endMs, count, centreLat, centreLng,
                startIndex, endIndex,
            )
        }
        points.forEachIndexed { index, point ->
            val pointPlace = placeIndexFor(point.first, point.second)
            val samePlace = count > 0 && pointPlace >= 0 &&
                (pointPlace == placeIndex ||
                    (placeIndex < 0 &&
                        distanceM(
                            places[pointPlace].lat,
                            places[pointPlace].lng,
                            centreLat, centreLng,
                        ) <= places[pointPlace].radiusM))
            if (count == 0 ||
                (!samePlace &&
                    distanceM(
                        centreLat, centreLng, point.first, point.second,
                    ) > STAY_RADIUS_M)
            ) {
                flush()
                centreLat = point.first
                centreLng = point.second
                startMs = point.third
                startIndex = index
                count = 0
                placeIndex = pointPlace
            } else {
                centreLat = (centreLat * count + point.first) / (count + 1)
                centreLng = (centreLng * count + point.second) / (count + 1)
                if (placeIndex < 0) placeIndex = pointPlace
            }
            endMs = point.third
            endIndex = index
            count += 1
        }
        flush()
        return mergeNeighbourStays(segments, places)
    }

    /** Both stay centres inside one registered place. */
    private fun sameRegisteredPlace(
        a: StaySegment,
        b: StaySegment,
        places: List<StayPlace>,
    ): Boolean = places.any { place ->
        distanceM(place.lat, place.lng, a.lat, a.lng) <= place.radiusM &&
            distanceM(place.lat, place.lng, b.lat, b.lng) <= place.radiusM
    }

    /** Same stay: centres within [STAY_RADIUS_M] or one place. */
    private fun sameStay(
        a: StaySegment,
        b: StaySegment,
        places: List<StayPlace>,
    ): Boolean =
        distanceM(a.lat, a.lng, b.lat, b.lng) <= STAY_RADIUS_M ||
            sameRegisteredPlace(a, b, places)

    private fun mergedStay(a: StaySegment, b: StaySegment): StaySegment {
        val count = a.sampleCount + b.sampleCount
        return a.copy(
            endMs = b.endMs,
            sampleCount = count,
            lat = (a.lat * a.sampleCount + b.lat * b.sampleCount) / count,
            lng = (a.lng * a.sampleCount + b.lng * b.sampleCount) / count,
            endIndex = b.endIndex,
        )
    }

    /**
     * One indoor outlier point past the 80m radius starts a new
     * stay, and the points after it average back to the same
     * house, leaving two stay centres a few tens of metres
     * apart — the same place drawn as two numbered pins
     * (2026-12-27 user report; 동선 merges a point into the
     * last visit while it is within [STAY_RADIUS_M] of its
     * centre). Apply that same radius between consecutive
     * stay centres: centres within it are one stay, merged
     * with the sample-weighted centre RouteLog keeps.
     *
     * A short spike stay between two stays at the same place
     * is skipped and the outer stays merged (2026-12-28 user
     * report: 미술학원 14:48~14:54 and 14:59~15:07, centres
     * 13m apart, split by one indoor GPS jump in between, so
     * neither half reached the 15-minute pin rule and the map
     * pin stayed at school). The spike's own centre is left
     * out of the merged centre. A genuine short visit
     * elsewhere still separates the stays around it: the
     * outer stays must be the same stay by the rule above,
     * and returning home later still earns its own number.
     */
    private fun mergeNeighbourStays(
        segments: List<StaySegment>,
        places: List<StayPlace> = emptyList(),
    ): List<StaySegment> {
        val merged = mutableListOf<StaySegment>()
        segments.forEach { segment ->
            val last = merged.lastOrNull()
            val beforeLast = merged.getOrNull(merged.lastIndex - 1)
            when {
                last != null && sameStay(last, segment, places) -> {
                    merged[merged.lastIndex] = mergedStay(last, segment)
                }
                last != null && beforeLast != null &&
                    last.sampleCount <= 2 &&
                    last.endMs - last.startMs < PIN_MIN_STAY_MS &&
                    // Short indoor jump only: a lone point 40m
                    // apart either side is a real move, not a
                    // spike (staySegmentsMergeInsideSameRegisteredPlace).
                    segment.startMs - beforeLast.endMs <=
                    2 * PIN_MIN_STAY_MS &&
                    sameStay(beforeLast, segment, places) -> {
                    // A-[튐]-B: drop the spike, merge A and B.
                    merged.removeAt(merged.lastIndex)
                    merged[merged.lastIndex] =
                        mergedStay(beforeLast, segment)
                }
                else -> merged += segment
            }
        }
        return merged
    }

    /** RouteLog.CARRY_MAX_GAP_MS: longest overnight gap carried. */
    const val CARRY_MAX_GAP_MS = 12 * 60 * 60 * 1000L

    /** RouteLog.MAX_CARRY_DAYS: carry-back search limit. */
    const val MAX_CARRY_DAYS = 14

    /** A carried first stay: its real start and how many days back. */
    data class CarryIn(val startMs: Long, val daysBack: Int)

    /**
     * RouteLog carry link: the previous day's last stay joins
     * [curFirst] when it ends no later than [curFirst] starts,
     * the gap is at most [CARRY_MAX_GAP_MS], and the centres
     * are within [STAY_RADIUS_M] (달토끼 v1.0.380 기준).
     */
    fun carryLinks(last: StaySegment, curFirst: StaySegment): Boolean =
        last.endMs <= curFirst.startMs &&
            curFirst.startMs - last.endMs <= CARRY_MAX_GAP_MS &&
            distanceM(last.lat, last.lng, curFirst.lat, curFirst.lng) <=
            STAY_RADIUS_M

    /**
     * RouteLog.carryInDays (달토끼 v1.0.380): walk back day by
     * day (yesterday first in [prevDays]) while each day holds
     * a single stay that links to the stay after it; a day with
     * 2+ stays ends the walk at its last stay. At most
     * [MAX_CARRY_DAYS] days are considered. Null when the first
     * previous day does not link (empty, gap over 12h, over
     * 80m, or overlapping times).
     */
    fun carryInDays(
        prevDays: List<List<StaySegment>>,
        stays: List<StaySegment>,
    ): CarryIn? {
        var curFirst = stays.firstOrNull() ?: return null
        var carry: CarryIn? = null
        for ((index, prev) in prevDays.take(MAX_CARRY_DAYS)
            .withIndex()) {
            val last = prev.lastOrNull() ?: break
            if (!carryLinks(last, curFirst)) break
            carry = CarryIn(last.startMs, index + 1)
            if (prev.size != 1) break
            curFirst = last
        }
        return carry
    }

    /**
     * One-day carry (kept for existing callers/tests): the
     * previous day's last stay start when it links to this
     * day's first stay under [carryLinks]. [places] no longer
     * widens the 80m rule — 달토끼 v1.0.380 carryInDays uses
     * centre distance only, and 다풀고 matches it exactly
     * (2027-01-02 user request); registered places still shape
     * the stays themselves via [staySegments].
     */
    fun carryStartMs(
        prevStays: List<StaySegment>,
        stays: List<StaySegment>,
        places: List<StayPlace> = emptyList(),
    ): Long? = carryInDays(listOf(prevStays), stays)?.startMs

    /**
     * RoutePath.sessionByVisit: the session a stay was arrived
     * in. The day's first stay never splits; a later stay of
     * 30m+ ends its session, so the next move takes the next
     * colour.
     */
    fun sessionByStay(stays: List<StaySegment>): List<Int> {
        val out = mutableListOf<Int>()
        var session = 0
        stays.forEachIndexed { index, stay ->
            out += session
            if (index > 0 && stay.endMs - stay.startMs >= STAY_SPLIT_MS) {
                session += 1
            }
        }
        return out
    }

    /**
     * RoutePath.representatives: stays the list numbers — the
     * first, the last, ones stayed at for the base interval
     * (15m), and ones at least that far after the last kept stay.
     *
     * A middle stay must also be a 방문 거점 ([StaySegment.isPlace]:
     * 1 minute or 2 samples). The spaced rule alone numbered a
     * single jumped fix between home and school as stay 2 while
     * the 방문 거점 count said 2 places (2026-12-30 user report);
     * one sample is a point on the way, never a numbered stay.
     * First and last stay numbered regardless: they are where
     * the day started and where the child is now.
     */
    fun representativeStays(
        stays: List<StaySegment>,
        periodMinutes: Int = DEFAULT_INTERVAL_MINUTES,
    ): List<Boolean> {
        // RoutePath.representatives(visits, intervalMinutes):
        // the period is the picked base interval, not a fixed
        // 15 minutes.
        val periodMs = normalizeIntervalMinutes(periodMinutes) * 60_000L
        val keep = MutableList(stays.size) { false }
        if (stays.isEmpty()) return keep
        keep[0] = true
        keep[stays.lastIndex] = true
        var lastKeptStart = stays[0].startMs
        for (i in 1 until stays.lastIndex) {
            val stay = stays[i]
            val stayed = stay.endMs - stay.startMs >= periodMs
            val spaced = stay.startMs - lastKeptStart >= periodMs
            if (stay.isPlace && (stayed || spaced)) {
                keep[i] = true
                lastKeptStart = stay.startMs
                }
        }
        return keep
    }

    /** RoutePath.representativeNumber: 1-based, 0 if not kept. */
    fun representativeNumber(keep: List<Boolean>, index: Int): Int {
        if (index !in keep.indices || !keep[index]) return 0
        return keep.subList(0, index + 1).count { it }
    }

    /**
     * RoutePath.dominantMode for the move between two stays:
     * the majority recorded mode wins, a walk that covers 1.5km+
     * at 6km/h+ is really a car, and an unconfirmed span is
     * classified by speed/distance instead of assumed walk.
     * Returns "car", "walk", or "" (unclassified).
     */
    fun dominantMode(
        modes: List<String>,
        from: StaySegment?,
        to: StaySegment?,
    ): String {
        val car = modes.count { it == "car" }
        val walk = modes.count { it == "walk" }
        val stop = modes.count { it == "stop" }
        if (car > walk && car >= stop) return "car"
        if (walk > car && walk >= stop) return plausibleWalk(from, to)
        if (stop > car && stop > walk) return ""
        if (from != null && to != null && to.startMs > from.endMs) {
            val meters = distanceM(from.lat, from.lng, to.lat, to.lng)
            val kmh = meters / ((to.startMs - from.endMs) / 1000.0) * 3.6
            if (kmh >= CAR_SPEED_KMH) return "car"
            if (meters >= CAR_FAR_DISTANCE_M && kmh >= CAR_FAR_SPEED_KMH) {
                return "car"
            }
        }
        return ""
    }

    private fun plausibleWalk(
        from: StaySegment?,
        to: StaySegment?,
    ): String {
        if (from == null || to == null || to.startMs <= from.endMs) {
            return "walk"
        }
        val meters = distanceM(from.lat, from.lng, to.lat, to.lng)
        if (meters < CAR_FAR_DISTANCE_M) return "walk"
        val dt = to.startMs - from.endMs
        if (dt < 1000L) return ""
        val kmh = meters / (dt / 1000.0) * 3.6
        return if (kmh >= CAR_FAR_SPEED_KMH) "car" else "walk"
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
        val accuracyM: Double? = null,
        val provider: String? = null,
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
     *
     * The return rule alone misses a jumped fix whose next point
     * is the destination rather than back near A (home -> jumped
     * fix -> school, 2026-12-30), so three narrower rules join
     * it, each still requiring B to sit off the A-C line: sparse
     * sampling with a detour no road corner makes, a fix whose
     * own accuracy radius covers the bend, and a leg faster
     * than real travel. Dense vehicle points keep the old rule
     * only, so a real sharp turn recorded every minute or two
     * is never straightened away.
     */
    fun despike(points: List<RoutePoint>): List<RoutePoint> {
        if (points.size < 3) return points
        val clustered = trimJumpedEnds(removeScatter(points))
        if (clustered.size < 3) return clustered
        val out = mutableListOf(clustered.first())
        for (i in 1 until clustered.size - 1) {
            val a = out.last()
            val b = clustered[i]
            val c = clustered[i + 1]
            val ab = distanceM(a.lat, a.lng, b.lat, b.lng)
            val bc = distanceM(b.lat, b.lng, c.lat, c.lng)
            val ac = distanceM(a.lat, a.lng, c.lat, c.lng)
            val offLine = offLineM(a, b, c)
            // ac == 0: B jumped away and the next fix landed back
            // on exactly A's coordinates; the return ratio is
            // unbounded, so it is a spike too (Gemini review).
            val detourRatio = if (ac <= 0.0) {
                Double.POSITIVE_INFINITY
            } else {
                (ab + bc) / ac
            }
            val gapAbMs = b.recordedAtMs - a.recordedAtMs
            val gapBcMs = c.recordedAtMs - b.recordedAtMs
            fun legSpeedKmh(meters: Double, gapMs: Long): Double =
                if (gapMs <= 0L) {
                    if (meters > 0.0) Double.POSITIVE_INFINITY else 0.0
                } else {
                    meters / (gapMs / 1000.0) * 3.6
                }
            val sparseDetour =
                gapAbMs >= SPIKE_SPARSE_GAP_MS &&
                    gapBcMs >= SPIKE_SPARSE_GAP_MS &&
                    offLine > SPIKE_SPARSE_OFF_LINE_M &&
                    detourRatio >= SPIKE_SPARSE_DETOUR_RATIO
            val poorAccuracyDetour =
                // No accuracy is poor accuracy, not perfect:
                // null used to bypass this guard entirely. It
                // keeps the higher sparse ratio and sparse
                // gaps, though: a plain road corner tops out
                // near 1.41, above the 1.35 poor-accuracy
                // ratio, and a dense turn without accuracy is
                // a real turn, not a spike.
                offLine > SPIKE_OFF_LINE_M &&
                    ((b.accuracyM != null &&
                        b.accuracyM >= SPIKE_POOR_ACCURACY_M &&
                        detourRatio >=
                        SPIKE_POOR_ACCURACY_DETOUR_RATIO) ||
                        (b.accuracyM == null &&
                            gapAbMs >= SPIKE_SPARSE_GAP_MS &&
                            gapBcMs >= SPIKE_SPARSE_GAP_MS &&
                            detourRatio >=
                            SPIKE_SPARSE_DETOUR_RATIO))
            val teleportDetour =
                maxOf(
                    legSpeedKmh(ab, gapAbMs),
                    legSpeedKmh(bc, gapBcMs),
                ) > SPIKE_MAX_LEG_SPEED_KMH &&
                    offLine > SPIKE_OFF_LINE_M &&
                    detourRatio >= SPIKE_POOR_ACCURACY_DETOUR_RATIO
            val spike = ab >= SPIKE_MIN_LEG_M && bc >= SPIKE_MIN_LEG_M &&
                offLine > SPIKE_OFF_LINE_M &&
                (detourRatio >= SPIKE_RETURN_RATIO ||
                    sparseDetour || poorAccuracyDetour ||
                    teleportDetour)
            if (!spike) out += b
        }
        out += clustered.last()
        return out
    }

    /**
     * Drop indoor scatter points before the A-B-C spike pass:
     * see the SCATTER_* constants. Display only, like [despike];
     * stored points and stay detection keep every fix.
     */
    /**
     * The newest fix has no next point for the A-B-C pass, so a
     * single jumped fix at the end used to be drawn (and pinned
     * red) unconditionally. Drop an end point only when it sits
     * far from a tight cluster of its recent neighbours AND the
     * fix itself is untrustworthy (no accuracy, poor accuracy,
     * or a network fix worse than 25m): an accurate GPS arrival
     * moves the pin at once, and two points in a row at the new
     * place are a real move, never trimmed.
     */
    private fun trimJumpedEnds(
        points: List<RoutePoint>,
    ): List<RoutePoint> {
        if (points.size < 5) return points
        fun untrustworthy(point: RoutePoint): Boolean {
            val accuracy = point.accuracyM
            return accuracy == null ||
                accuracy >= SCATTER_MIN_ACCURACY_M ||
                (point.provider == "network" && accuracy > 25.0)
        }
        fun farFromCluster(
            point: RoutePoint,
            neighbours: List<RoutePoint>,
        ): Boolean {
            if (neighbours.size < SCATTER_SPARSE_MIN_NEIGHBORS) {
                return false
            }
            val medianLat = neighbours.map { it.lat }.sorted()
                .let { it[it.size / 2] }
            val medianLng = neighbours.map { it.lng }.sorted()
                .let { it[it.size / 2] }
            if (distanceM(
                    point.lat, point.lng, medianLat, medianLng,
                ) < SCATTER_MIN_DISTANCE_M
            ) {
                return false
            }
            val clusteredCount = neighbours.count { neighbour ->
                distanceM(
                    neighbour.lat, neighbour.lng,
                    medianLat, medianLng,
                ) <= SCATTER_CLUSTER_RADIUS_M
            }
            return clusteredCount >= SCATTER_CLUSTER_MIN &&
                clusteredCount >=
                neighbours.size * SCATTER_CLUSTER_RATIO
        }
        var result = points
        val last = result.last()
        // Sparse cadence: widen past the 15m window when it
        // holds too few neighbours to judge the cluster.
        var beforeLast = result.dropLast(1).filter {
            last.recordedAtMs - it.recordedAtMs in
                0..SCATTER_WINDOW_MS
        }
        if (beforeLast.size < SCATTER_MIN_NEIGHBORS) {
            beforeLast = result.dropLast(1).filter {
                last.recordedAtMs - it.recordedAtMs in
                    0..SCATTER_SPARSE_WINDOW_MS
            }.takeLast(8)
        }
        // A neighbour already near the end point means the move
        // continued; keep it.
        val continued = beforeLast.any {
            distanceM(it.lat, it.lng, last.lat, last.lng) <=
                SCATTER_CLUSTER_RADIUS_M
        }
        if (!continued && untrustworthy(last) &&
            farFromCluster(last, beforeLast)
        ) {
            result = result.dropLast(1)
        }
        if (result.size < 5) return result
        val first = result.first()
        var afterFirst = result.drop(1).filter {
            it.recordedAtMs - first.recordedAtMs in
                0..SCATTER_WINDOW_MS
        }
        if (afterFirst.size < SCATTER_MIN_NEIGHBORS) {
            afterFirst = result.drop(1).filter {
                it.recordedAtMs - first.recordedAtMs in
                    0..SCATTER_SPARSE_WINDOW_MS
            }.take(8)
        }
        val continuedFirst = afterFirst.any {
            distanceM(it.lat, it.lng, first.lat, first.lng) <=
                SCATTER_CLUSTER_RADIUS_M
        }
        if (!continuedFirst && untrustworthy(first) &&
            farFromCluster(first, afterFirst)
        ) {
            result = result.drop(1)
        }
        return result
    }

    private fun removeScatter(
        points: List<RoutePoint>,
    ): List<RoutePoint> {
        if (points.size <= SCATTER_MIN_NEIGHBORS) return points
        return points.filterIndexed { index, point ->
            // No accuracy gate: a jumped indoor fix often reports
            // a flattering 15-39m (or no accuracy at all), which
            // used to bypass this pass entirely (2026-12-30).
            // The cluster shape below is the guard instead, plus
            // the continuation check: a point with a neighbour
            // already near it is a real move, not scatter.
            var neighbors = points.filterIndexed { otherIndex, other ->
                otherIndex != index &&
                    Math.abs(
                        other.recordedAtMs - point.recordedAtMs,
                    ) <= SCATTER_WINDOW_MS
            }
            if (neighbors.size < SCATTER_MIN_NEIGHBORS) {
                // Sparse stay (15m cadence): too few neighbours
                // in 15m to judge, which is exactly how the
                // 16:58 jumped fix survived. Widen to an hour,
                // but only drop a fix that is itself
                // untrustworthy; an accurate sparse point (a
                // real brief stop) always stays.
                val accuracy = point.accuracyM
                val untrustworthy = accuracy == null ||
                    accuracy >= SCATTER_MIN_ACCURACY_M ||
                    (point.provider == "network" && accuracy > 25.0)
                if (!untrustworthy) return@filterIndexed true
                neighbors = points.filterIndexed { otherIndex, other ->
                    otherIndex != index &&
                        Math.abs(
                            other.recordedAtMs - point.recordedAtMs,
                        ) <= SCATTER_SPARSE_WINDOW_MS
                }.sortedBy {
                    Math.abs(it.recordedAtMs - point.recordedAtMs)
                }.take(8)
                if (neighbors.size < SCATTER_SPARSE_MIN_NEIGHBORS) {
                    return@filterIndexed true
                }
            }
            val hasBefore = neighbors.any {
                it.recordedAtMs < point.recordedAtMs
            }
            val hasAfter = neighbors.any {
                it.recordedAtMs > point.recordedAtMs
            }
            if (!hasBefore || !hasAfter) {
                return@filterIndexed true
            }
            val continued = neighbors.any { neighbor ->
                distanceM(
                    neighbor.lat, neighbor.lng,
                    point.lat, point.lng,
                ) <= SCATTER_CLUSTER_RADIUS_M
            }
            if (continued) return@filterIndexed true
            val medianLat = neighbors.map { it.lat }.sorted()
                .let { it[it.size / 2] }
            val medianLng = neighbors.map { it.lng }.sorted()
                .let { it[it.size / 2] }
            if (distanceM(
                    point.lat, point.lng, medianLat, medianLng,
                ) < SCATTER_MIN_DISTANCE_M
            ) {
                return@filterIndexed true
            }
            val clusteredCount = neighbors.count { neighbor ->
                distanceM(
                    neighbor.lat, neighbor.lng,
                    medianLat, medianLng,
                ) <= SCATTER_CLUSTER_RADIUS_M
            }
            clusteredCount < SCATTER_CLUSTER_MIN ||
                clusteredCount <
                neighbors.size * SCATTER_CLUSTER_RATIO
        }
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
     * RoutePath drawn segments over the day's points: only a stay
     * long enough to earn a pin ([PIN_MIN_STAY_MS]) collapses, and
     * the lines on both sides meet at the pin centre like
     * RoutePath's visit-centre segments; a shorter cluster (a
     * traffic light, slow traffic, briefly passing through a
     * registered place) is drawn through, because collapsing it
     * left a pin-less gap in the middle of the road
     * (2026-12-26 user report). Sessions split after a 30-minute
     * stay, walk and non-walk never share a segment (walk is
     * dashed) but consecutive points still meet at the mode
     * change however far apart they are — a same-mode leg of that
     * length is drawn, so refusing only the mode-change leg was
     * the other half of the gap. Two pin stays back to back with
     * no recorded point between them (the last sample at one
     * place, the next sample already at the next place, as with
     * school -> academy on a 15-minute cycle) still connect
     * pin centre to pin centre; without that leg the two pins
     * floated unconnected (2026-12-28 user report). Recording
     * gaps over [MAX_GAP_MS] are not bridged, and
     * sub-[JITTER_STEP_M] jitter
     * and sub-[TRAIL_MIN_M] stubs are dropped.
     */
    fun drawSegments(
        points: List<RoutePoint>,
        places: List<StayPlace> = emptyList(),
    ): List<DrawSegment> {
        val pts = despike(points.sortedBy { it.recordedAtMs })
        if (pts.size < 2) return emptyList()
        val stays = staySegments(
            pts.map { Triple(it.lat, it.lng, it.recordedAtMs) },
            places,
        )
        // Only pin-length stays collapse. StaySegment.isPlace
        // (1 minute or 2 samples) is the 방문 거점 count, not the
        // pin rule; using it here folded every brief slow cluster
        // out of the line and left the gap the user reported.
        val collapsedStayByIndex = mutableMapOf<Int, StaySegment>()
        stays.filter {
            it.endMs - it.startMs >= PIN_MIN_STAY_MS
        }.forEach { stay ->
            for (i in stay.startIndex..stay.endIndex) {
                collapsedStayByIndex[i] = stay
            }
        }
        // RoutePath.sessionByVisit: the first stay never splits,
        // a later 30m+ stay ends its session.
        fun sessionAt(index: Int): Int = stays.withIndex().count {
            (stayIndex, stay) ->
            stayIndex > 0 &&
                stay.endMs - stay.startMs >= STAY_SPLIT_MS &&
                stay.endIndex < index
        }
        val raw = mutableListOf<DrawSegment>()
        var current = mutableListOf<RoutePoint>()
        var currentStart = -1
        var anchor: RoutePoint? = null
        fun flush() {
            if (current.size >= 2) {
                // Last move mode: a mode-change segment starts
                // with the shared point of the previous mode, so
                // the first move mode would mislabel it.
                val mode = current.lastOrNull {
                    it.mode == "walk" || it.mode == "car"
                }?.mode ?: "car"
                raw += DrawSegment(sessionAt(currentStart), mode, current)
            }
            current = mutableListOf()
            currentStart = -1
        }
        pts.forEachIndexed { index, point ->
            val collapsed = collapsedStayByIndex[index]
            if (collapsed != null) {
                if (index == collapsed.startIndex) {
                    if (current.isNotEmpty()) {
                        // Meet the pin centre, unless the stay
                        // itself starts after a recording gap:
                        // that gap stays unbridged like any other.
                        val prev = current.last()
                        if (point.recordedAtMs -
                            prev.recordedAtMs <= MAX_GAP_MS
                        ) {
                            current += RoutePoint(
                                collapsed.lat, collapsed.lng,
                                collapsed.startMs, "stop",
                            )
                        }
                        flush()
                    } else {
                        // Pin-to-pin with no recorded point in
                        // between: the previous collapsed stay's
                        // centre (anchor) connects straight to
                        // this pin centre, or the two pins float
                        // unconnected. A recording gap over
                        // MAX_GAP_MS stays unbridged, as elsewhere.
                        anchor?.let { prevStay ->
                            val gapMs = point.recordedAtMs -
                                prevStay.recordedAtMs
                            if (gapMs <= MAX_GAP_MS) {
                                val legM = distanceM(
                                    prevStay.lat, prevStay.lng,
                                    collapsed.lat, collapsed.lng,
                                )
                                val speedKmh = if (gapMs > 0L) {
                                    (legM / 1000.0) /
                                        (gapMs / 3_600_000.0)
                                } else {
                                    0.0
                                }
                                // The destination's first sample
                                // was judged against the previous
                                // place, so its mode names the leg;
                                // a stop sample falls back to the
                                // leg's average speed.
                                val legMode = when {
                                    point.mode == "walk" ||
                                        point.mode == "car" ->
                                        point.mode
                                    speedKmh >=
                                        WALK_MAX_SPEED_KMH -> "car"
                                    else -> "walk"
                                }
                                current += prevStay
                                current += RoutePoint(
                                    collapsed.lat, collapsed.lng,
                                    collapsed.startMs, legMode,
                                )
                                currentStart = index
                                flush()
                            }
                        }
                    }
                }
                anchor = RoutePoint(
                    collapsed.lat, collapsed.lng,
                    collapsed.endMs, "stop",
                )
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
                    // the two lines meet, however far the leg is:
                    // these are consecutive recorded points, and a
                    // same-mode leg this long is drawn as-is.
                    // Never bridge a long recording gap.
                    if (gap <= MAX_GAP_MS) {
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

    /**
     * Sum of consecutive point distances over the same
     * despiked list the line, pins and stays draw from, so a
     * jumped fix cannot inflate 오늘 이동 약 Xkm while the
     * line skips it (2026-12-30: 6.0km -> 7.1km from one
     * 82m fix). Legs faster than 250km/h still drop, and
     * recording gaps still count their straight-line leg.
     */
    fun totalDistanceM(points: List<RoutePoint>): Double {
        val pts = despike(points.sortedBy { it.recordedAtMs })
        var total = 0.0
        for (i in 1 until pts.size) {
            val dtMs = pts[i].recordedAtMs - pts[i - 1].recordedAtMs
            if (dtMs <= 0L) continue
            val legM = distanceM(
                pts[i - 1].lat, pts[i - 1].lng, pts[i].lat, pts[i].lng,
            )
            if (legM / (dtMs / 1000.0) <= 250.0 / 3.6) total += legM
        }
        return total
    }

    /** RoutePath.SessionStat, minus step counts 다풀고 lacks. */
    data class SessionStat(
        val session: Int,
        val meters: Double,
        val ms: Long,
        val carMeters: Double,
        val carMs: Long,
        val walkMeters: Double,
        val walkMs: Long,
    ) {
        val has: Boolean get() = meters > 0.0 || ms > 0L
    }

    /**
     * Per-session distance/time over the drawn segments, split
     * by mode, the RoutePath.sessionStat way. Segment time is
     * its first-to-last point span.
     */
    fun sessionStats(
        points: List<RoutePoint>,
        places: List<StayPlace> = emptyList(),
    ): List<SessionStat> {
        val bySession = sortedMapOf<Int, SessionStat>()
        drawSegments(points, places).forEach { segment ->
            var meters = 0.0
            for (i in 1 until segment.points.size) {
                meters += distanceM(
                    segment.points[i - 1].lat, segment.points[i - 1].lng,
                    segment.points[i].lat, segment.points[i].lng,
                )
            }
            val ms = (segment.points.last().recordedAtMs -
                segment.points.first().recordedAtMs).coerceAtLeast(0L)
            val prev = bySession[segment.session] ?: SessionStat(
                segment.session, 0.0, 0L, 0.0, 0L, 0.0, 0L,
            )
            bySession[segment.session] = prev.copy(
                meters = prev.meters + meters,
                ms = prev.ms + ms,
                carMeters = prev.carMeters +
                    if (segment.mode == "car") meters else 0.0,
                carMs = prev.carMs + if (segment.mode == "car") ms else 0L,
                walkMeters = prev.walkMeters +
                    if (segment.mode == "walk") meters else 0.0,
                walkMs = prev.walkMs +
                    if (segment.mode == "walk") ms else 0L,
            )
        }
        return bySession.values.filter { it.has }
    }

    /** RoutePath.sessionText: `총 3.4km · 12분 · 🚗 2.9km · 9분`. */
    fun sessionText(stat: SessionStat): String {
        if (!stat.has) return ""
        val sb = StringBuilder("총 ").append(kmText(stat.meters))
        if (stat.ms >= 60_000L) {
            sb.append(" · ").append(durationText(stat.ms / 1000L))
        }
        if (stat.carMeters > 0.0) {
            sb.append(" · 🚗 ").append(kmText(stat.carMeters))
            if (stat.carMs >= 60_000L) {
                sb.append(" · ").append(durationText(stat.carMs / 1000L))
            }
        }
        if (stat.walkMeters > 0.0) {
            sb.append(" · 🚶 ").append(kmText(stat.walkMeters))
            if (stat.walkMs >= 60_000L) {
                sb.append(" · ").append(durationText(stat.walkMs / 1000L))
            }
        }
        return sb.toString()
    }

    /**
     * RouteRules.mode on its unknown-steps path (다풀고 has no
     * step sensor, car Bluetooth, or parking state yet), judged
     * like RouteTracker: average speed since the last recorded
     * point, not GPS speed. [gpsSpeedKmh] is accepted for the
     * caller's convenience and deliberately unused, as in 동선.
     *
     *  - not moved past the 80m stay radius and slower than
     *
     2km/h: stop (체류 중)
     *  - moved and at least 9km/h (WALK_MAX_SPEED_KMH): car
     *  - at least 10km/h even inside the radius: car
     *  - moved at any slower speed: walk; otherwise stop
     *
     * Displacement is shrunk by the average accuracy radius
     * first (the one deviation from 동선, whose step sensor
     * vetoes indoor jitter): a 120m jump at 81m accuracy is
     * not a move, so it cannot read as 차량 indoors.
     */
    fun resolveMode(
        gpsSpeedKmh: Double?,
        displacementM: Double,
        elapsedMs: Long,
        accuracyM: Double? = null,
        lastAccuracyM: Double? = null,
    ): Mode {
        val avgAccuracyM = ((accuracyM ?: 0.0) +
            (lastAccuracyM ?: accuracyM ?: 0.0)) / 2.0
        val effectiveM = (displacementM - avgAccuracyM)
            .coerceAtLeast(0.0)
        val speedKmh = if (elapsedMs > 0L) {
            (effectiveM / 1000.0) / (elapsedMs / 3_600_000.0)
        } else {
            0.0
        }
        val moved = effectiveM > STAY_RADIUS_M
        if (!moved && speedKmh < STOP_SPEED_KMH) return Mode.STOP
        if (moved && speedKmh >= WALK_MAX_SPEED_KMH) return Mode.CAR
        if (speedKmh >= CAR_SPEED_KMH) return Mode.CAR
        return if (moved) Mode.WALK else Mode.STOP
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

    /** A fix too weak to confirm a place crossing alone. */
    fun weakPlaceFix(accuracyM: Double?, provider: String?): Boolean =
        accuracyM == null || accuracyM >= PLACE_WEAK_ACCURACY_M ||
            provider == "network"

    /**
     * Outcome of one place observation: [transition] is set
     * only when confirmed; [pending] is the unconfirmed
     * direction still waiting for a second agreeing fix
     * (null when nothing is pending), with its count and the
     * first pending fix time for the caller to persist.
     */
    data class PlaceDecision(
        val transition: PlaceTransition?,
        val pending: PlaceTransition?,
        val pendingCount: Int,
        val pendingSinceMs: Long,
    )

    /**
     * [placeTransition] plus consecutive confirmation: one
     * weak fix (see [weakPlaceFix]) never flips a place by
     * itself — the 2026-12-30 16:58 82m jumped fix recorded
     * a fake 학원 출발 and the 17:11 100m fix a fake 재도착.
     * A weak crossing only arms [PlaceDecision.pending]; a
     * second consecutive fix agreeing within
     * [PLACE_CONFIRM_WINDOW_MS] confirms it (the event keeps
     * the confirming fix's time). A strong fix confirms at
     * once, a fix back on the old side clears the pending,
     * and a pending older than the window restarts at one.
     * Cooldown still gates the confirmed event, but the
     * pending is kept so the next fix after the cooldown
     * confirms without starting over.
     */
    fun placeDecision(
        wasInside: Boolean?,
        distanceToPlaceM: Double,
        radiusM: Int,
        accuracyM: Double?,
        provider: String?,
        lastEventAtMs: Long,
        recordedAtMs: Long,
        pending: PlaceTransition?,
        pendingCount: Int,
        pendingSinceMs: Long,
    ): PlaceDecision {
        val none = PlaceDecision(null, null, 0, 0L)
        if (accuracyM != null && accuracyM > MAX_ACCURACY_M) {
            return PlaceDecision(null, pending, pendingCount, pendingSinceMs)
        }
        if (wasInside == null) return none
        val radius = radiusM.coerceIn(
            PLACE_RADIUS_MIN_M, PLACE_RADIUS_MAX_M,
        )
        val candidate = when {
            !wasInside && distanceToPlaceM <= radius ->
                PlaceTransition.ENTER
            wasInside && distanceToPlaceM >
                radius + maxOf(
                    PLACE_EXIT_MARGIN_M, accuracyM ?: 0.0,
                ) -> PlaceTransition.EXIT
            else -> return none
        }
        val weak = weakPlaceFix(accuracyM, provider)
        val freshPending = pending == candidate &&
            pendingSinceMs > 0L &&
            recordedAtMs - pendingSinceMs <= PLACE_CONFIRM_WINDOW_MS
        val count = if (freshPending) pendingCount + 1 else 1
        val since = if (freshPending) pendingSinceMs else recordedAtMs
        if (weak && count < 2) {
            return PlaceDecision(null, candidate, count, since)
        }
        if (lastEventAtMs > 0L &&
            recordedAtMs - lastEventAtMs < PLACE_EVENT_COOLDOWN_MS
        ) {
            return PlaceDecision(null, candidate, count, since)
        }
        return PlaceDecision(candidate, null, 0, 0L)
    }

    /** Minimal place-event shape for false-pair hiding. */
    data class PlaceEventMark(
        val id: String,
        val childId: String,
        val placeId: String,
        val type: String,
        val recordedAtMs: Long,
        val accuracyM: Double?,
    )

    /**
     * Ids of already-recorded jumped-fix pairs to hide from
     * the 입출입 list: a weak exit followed by a weak
     * re-enter of the same place for the same child within
     * [PLACE_FALSE_PAIR_WINDOW_MS]. Server records are not
     * deleted; a strong fix on either side keeps the pair
     * (a real quick trip out and back).
     */
    fun falsePlaceEventPairIds(
        events: List<PlaceEventMark>,
    ): Set<String> {
        val sorted = events.sortedBy { it.recordedAtMs }
        val hidden = mutableSetOf<String>()
        for (i in sorted.indices) {
            val exit = sorted[i]
            if (exit.type != "exit" || exit.id in hidden) continue
            if (!weakPlaceFix(exit.accuracyM, null)) continue
            val enter = sorted.drop(i + 1).firstOrNull {
                it.childId == exit.childId &&
                    it.placeId == exit.placeId &&
                    it.recordedAtMs - exit.recordedAtMs in
                    0..PLACE_FALSE_PAIR_WINDOW_MS
            } ?: continue
            if (enter.type == "enter" &&
                weakPlaceFix(enter.accuracyM, null)
            ) {
                hidden += exit.id
                hidden += enter.id
            }
        }
        return hidden
    }

    /**
     * Which linked children a place direction alerts (2026-12-26
     * 가족 장소): a family place applies to every child linked to
     * the device — including a child added after the place was
     * saved — as long as that direction is on at all (non-empty
     * [alertChildIds]); turning the direction off in the list
     * empties the list, so nobody alerts. A plain place alerts
     * only its listed children.
     */
    fun placeAlertChildIds(
        familyPlace: Boolean,
        alertChildIds: List<String>,
        linkedChildIds: List<String>,
    ): List<String> = if (familyPlace) {
        if (alertChildIds.isEmpty()) emptyList()
        else linkedChildIds.distinct()
    } else {
        linkedChildIds.filter { it in alertChildIds }
    }

    /** Seeded inside/outside for a first observation (no alert). */
    fun placeInside(distanceToPlaceM: Double, radiusM: Int): Boolean =
        distanceToPlaceM <=
            radiusM.coerceIn(PLACE_RADIUS_MIN_M, PLACE_RADIUS_MAX_M)

    /**
     * 장소별 알림 요일·시간 고급설정 (2026-12-28 사용자 요청):
     * 기본은 매일 24시간이고, 고급설정을 켜면 고른 요일의
     * 시작~종료 시간에만 입출입 알림을 받는다. 집 근처
     * 학교·학원은 주말이나 등교길 오전에 지나가기만 해도
     * 알림이 떠서, 학원은 평일 오후처럼 좁혀 받고 싶다는
     * 요청이다. [days]는 Calendar 요일(1=일요일 … 7=토요일),
     * 시간은 자정부터의 분이다. 종료가 시작보다 이르면
     * 자정을 넘는 구간으로 본다(예: 금 22:00~02:00은
     * 토요일 새벽 1시까지 금요일 일정으로 친다). 시작과
     * 종료가 같으면 고른 요일 하루 종일이다. 시간대 밖
     * 출입도 기록은 남고 알림만 막는다.
     */
    data class PlaceAlertSchedule(
        val enabled: Boolean = false,
        val days: Set<Int> = WEEKDAYS,
        val startMinute: Int = 12 * 60,
        val endMinute: Int = 22 * 60,
    ) {
        fun normalized(): PlaceAlertSchedule = copy(
            days = days.filter { it in 1..7 }.toSet(),
            startMinute = startMinute.coerceIn(0, 1439),
            endMinute = endMinute.coerceIn(0, 1439),
        )
    }

    /** 월~금 (Calendar 요일 번호). */
    val WEEKDAYS: Set<Int> = setOf(
        Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
        Calendar.THURSDAY, Calendar.FRIDAY,
    )

    /** 이 시각의 출입이 장소 알림 시간대 안인지. */
    fun placeAlertAllowed(
        schedule: PlaceAlertSchedule,
        recordedAtMs: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Boolean {
        if (!schedule.enabled) return true
        val s = schedule.normalized()
        if (s.days.isEmpty()) return false
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = recordedAtMs
        }
        val day = cal.get(Calendar.DAY_OF_WEEK)
        val minute = cal.get(Calendar.HOUR_OF_DAY) * 60 +
            cal.get(Calendar.MINUTE)
        return when {
            s.startMinute == s.endMinute -> day in s.days
            s.startMinute < s.endMinute ->
                day in s.days &&
                    minute >= s.startMinute && minute < s.endMinute
            else -> {
                // 자정을 넘는 구간: 종료 쪽은 전날 요일 일정이다.
                val prevDay = if (day == Calendar.SUNDAY) {
                    Calendar.SATURDAY
                } else {
                    day - 1
                }
                (day in s.days && minute >= s.startMinute) ||
                    (prevDay in s.days && minute < s.endMinute)
            }
        }
    }

    /** 장소 목록·팝업에 보여줄 알림 시간대 한 줄 설명. */
    fun placeAlertScheduleLabel(
        schedule: PlaceAlertSchedule,
    ): String {
        if (!schedule.enabled) return "매일 24시간"
        val s = schedule.normalized()
        val dayLabel = when {
            s.days.size == 7 -> "매일"
            s.days == WEEKDAYS -> "평일"
            s.days == setOf(Calendar.SATURDAY, Calendar.SUNDAY) ->
                "주말"
            else -> listOf(
                Calendar.MONDAY to "월", Calendar.TUESDAY to "화",
                Calendar.WEDNESDAY to "수",
                Calendar.THURSDAY to "목",
                Calendar.FRIDAY to "금",
                Calendar.SATURDAY to "토",
                Calendar.SUNDAY to "일",
            ).filter { it.first in s.days }
                .joinToString("") { it.second }
                .ifBlank { "요일 없음" }
        }
        if (s.startMinute == s.endMinute) return "$dayLabel 24시간"
        fun hhmm(minute: Int) =
            "%02d:%02d".format(minute / 60, minute % 60)
        return "$dayLabel ${hhmm(s.startMinute)}~${hhmm(s.endMinute)}"
    }
}
