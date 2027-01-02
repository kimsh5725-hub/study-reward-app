package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class LocationPolicyTest {
    @Test
    fun familyPlaceAlertsEveryLinkedChild() {
        val linked = listOf("child-a", "child-b")
        // 가족 장소: saved with one child, still covers both (and a
        // child added later) while the direction is on.
        assertEquals(
            linked,
            LocationPolicy.placeAlertChildIds(
                familyPlace = true,
                alertChildIds = listOf("child-a"),
                linkedChildIds = linked,
            ),
        )
        // Direction turned off (empty list) alerts nobody.
        assertEquals(
            emptyList<String>(),
            LocationPolicy.placeAlertChildIds(
                familyPlace = true,
                alertChildIds = emptyList(),
                linkedChildIds = linked,
            ),
        )
        // Plain place: only the listed child.
        assertEquals(
            listOf("child-b"),
            LocationPolicy.placeAlertChildIds(
                familyPlace = false,
                alertChildIds = listOf("child-b"),
                linkedChildIds = linked,
            ),
        )
    }

    @Test
    fun modeThresholdsFollowDaltoRouteRules() {
        assertEquals(LocationPolicy.Mode.STOP, LocationPolicy.modeForSpeedKmh(null))
        assertEquals(LocationPolicy.Mode.STOP, LocationPolicy.modeForSpeedKmh(1.9))
        assertEquals(LocationPolicy.Mode.WALK, LocationPolicy.modeForSpeedKmh(5.0))
        assertEquals(LocationPolicy.Mode.CAR, LocationPolicy.modeForSpeedKmh(10.0))
        // RouteRules intervals: stop 15m, walk 2m, non-BT car 1m,
        // charging car 30s, unsettled stop 2m.
        assertEquals(15 * 60_000L, LocationPolicy.intervalMs(LocationPolicy.Mode.STOP))
        assertEquals(2 * 60_000L, LocationPolicy.intervalMs(LocationPolicy.Mode.WALK))
        assertEquals(60_000L, LocationPolicy.intervalMs(LocationPolicy.Mode.CAR))
        assertEquals(
            30_000L,
            LocationPolicy.intervalMs(LocationPolicy.Mode.CAR, charging = true),
        )
        assertEquals(
            2 * 60_000L,
            LocationPolicy.intervalMs(LocationPolicy.Mode.STOP, stopSamples = 2),
        )
        assertEquals(
            15 * 60_000L,
            LocationPolicy.intervalMs(LocationPolicy.Mode.STOP, stopSamples = 3),
        )
    }

    @Test
    fun accuracyOver100mIsDiscarded() {
        assertFalse(
            LocationPolicy.shouldUploadPeriodic(
                null, null, null, 1_000L, 37.5, 127.0, 101.0,
                LocationPolicy.Mode.WALK,
            ),
        )
        assertTrue(
            LocationPolicy.shouldUploadPeriodic(
                null, null, null, 1_000L, 37.5, 127.0, 100.0,
                LocationPolicy.Mode.WALK,
            ),
        )
    }

    @Test
    fun intervalAndStayRadiusGateUploads() {
        val start = 1_000_000L
        assertFalse(
            LocationPolicy.shouldUploadPeriodic(
                start, 37.5, 127.0, start + 60_000L, 37.5001, 127.0, 20.0,
                LocationPolicy.Mode.STOP,
            ),
        )
        assertTrue(
            LocationPolicy.shouldUploadPeriodic(
                start, 37.5, 127.0,
                start + LocationPolicy.STOP_INTERVAL_MS, 37.5, 127.0, 20.0,
                LocationPolicy.Mode.STOP,
            ),
        )
        // Leaving the 80m stay radius uploads after the car cadence.
        assertTrue(
            LocationPolicy.shouldUploadPeriodic(
                start, 37.5, 127.0, start + 60_000L, 37.502, 127.0, 20.0,
                LocationPolicy.Mode.STOP,
            ),
        )
        // 차량 간격이 됐어도 실이동이 없으면 실내 흔들림이라
        // 동선 점으로 남기지 않는다.
        assertFalse(
            LocationPolicy.shouldUploadPeriodic(
                start, 37.5, 127.0,
                start + LocationPolicy.CAR_INTERVAL_MS, 37.5, 127.0, 20.0,
                LocationPolicy.Mode.CAR,
            ),
        )
        assertTrue(
            LocationPolicy.shouldUploadPeriodic(
                start, 37.5, 127.0,
                start + LocationPolicy.CAR_INTERVAL_MS, 37.502, 127.0, 20.0,
                LocationPolicy.Mode.CAR,
            ),
        )
    }

    @Test
    fun staySegmentsMergeInside80m() {
        val segments = LocationPolicy.staySegments(
            listOf(
                Triple(37.5, 127.0, 0L),
                Triple(37.5001, 127.0, 15 * 60_000L),
                Triple(37.51, 127.0, 20 * 60_000L),
            ),
        )
        assertEquals(2, segments.size)
        assertEquals(2, segments[0].sampleCount)
        assertTrue(segments[0].isPlace)
        assertEquals(1, segments[1].sampleCount)
    }

    @Test
    fun staySegmentsMergeInsideSameRegisteredPlace() {
        // 집 반경 150m 안에서 실내 GPS가 80m 넘게 튀어도 같은
        // 체류로 이어져 체류 시간만 늘어난다 (새 세션 분리 없음).
        val home = LocationPolicy.StayPlace(37.5, 127.0, 150)
        val points = listOf(
            Triple(37.4995, 127.0, 0L),
            Triple(37.5009, 127.0, 40 * 60_000L),
            Triple(37.4996, 127.0, 80 * 60_000L),
        )
        val merged = LocationPolicy.staySegments(points, listOf(home))
        assertEquals(1, merged.size)
        assertEquals(3, merged[0].sampleCount)
        assertEquals(80 * 60_000L, merged[0].endMs - merged[0].startMs)
        // 장소 정보가 없으면 기존 80m 기준대로 쪼개진다.
        assertTrue(LocationPolicy.staySegments(points).size > 1)
        // 다른 등록 장소로 옮기면 80m를 넘는 순간 새 체류다.
        val school = LocationPolicy.StayPlace(37.5030, 127.0, 150)
        val moved = LocationPolicy.staySegments(
            listOf(
                Triple(37.5000, 127.0, 0L),
                Triple(37.5030, 127.0, 40 * 60_000L),
            ),
            listOf(home, school),
        )
        assertEquals(2, moved.size)
    }

    @Test
    fun placeFirstObservationSeedsWithoutAlert() {
        assertNull(
            LocationPolicy.placeTransition(null, 10.0, 150, 20.0, 0L, 1_000L),
        )
        assertTrue(LocationPolicy.placeInside(150.0, 150))
        assertFalse(LocationPolicy.placeInside(151.0, 150))
    }

    @Test
    fun placeEnterExitUseHysteresis() {
        val now = 10_000_000L
        assertEquals(
            LocationPolicy.PlaceTransition.ENTER,
            LocationPolicy.placeTransition(false, 150.0, 150, 20.0, 0L, now),
        )
        // Inside the exit margin (150+50) is still "inside": no exit.
        assertNull(
            LocationPolicy.placeTransition(true, 200.0, 150, 20.0, 0L, now),
        )
        assertEquals(
            LocationPolicy.PlaceTransition.EXIT,
            LocationPolicy.placeTransition(true, 201.0, 150, 20.0, 0L, now),
        )
        // A sloppy fix widens the exit margin instead of alerting.
        assertNull(
            LocationPolicy.placeTransition(true, 240.0, 150, 100.0, 0L, now),
        )
        assertNull(
            LocationPolicy.placeTransition(false, 10.0, 150, 101.0, 0L, now),
        )
    }

    @Test
    fun placeCooldownSuppressesBoundarySpam() {
        val enteredAt = 10_000_000L
        assertNull(
            LocationPolicy.placeTransition(
                true, 500.0, 150, 20.0, enteredAt,
                enteredAt + LocationPolicy.PLACE_EVENT_COOLDOWN_MS - 1,
            ),
        )
        assertEquals(
            LocationPolicy.PlaceTransition.EXIT,
            LocationPolicy.placeTransition(
                true, 500.0, 150, 20.0, enteredAt,
                enteredAt + LocationPolicy.PLACE_EVENT_COOLDOWN_MS,
            ),
        )
    }

    @Test
    fun retentionIsNinetyDaysLikeDalto() {
        val now = 10_000_000_000L
        assertEquals(now - 90L * 24 * 60 * 60 * 1000, LocationPolicy.retentionCutoffMs(now))
    }

    private fun rp(lat: Double, lng: Double, ms: Long, mode: String) =
        LocationPolicy.RoutePoint(lat, lng, ms, mode)

    @Test
    fun despikeRemovesLoneJumpButKeepsRoadPoints() {
        // B jumps ~500m off the A-C line and comes back: spike.
        val spiked = listOf(
            rp(37.5000, 127.0000, 0L, "car"),
            rp(37.5025, 127.0050, 60_000L, "car"),
            rp(37.5005, 127.0000, 120_000L, "car"),
        )
        assertEquals(2, LocationPolicy.despike(spiked).size)
        // Points along the road stay.
        val road = listOf(
            rp(37.5000, 127.0000, 0L, "car"),
            rp(37.5010, 127.0000, 60_000L, "car"),
            rp(37.5020, 127.0000, 120_000L, "car"),
        )
        assertEquals(3, LocationPolicy.despike(road).size)
        // Exact return to A's coordinates (ac == 0) is a spike too.
        val exactReturn = listOf(
            rp(37.5000, 127.0000, 0L, "stop"),
            rp(37.5025, 127.0050, 60_000L, "car"),
            rp(37.5000, 127.0000, 120_000L, "stop"),
        )
        assertEquals(2, LocationPolicy.despike(exactReturn).size)
        // Distance uses the same despiked list as the line,
        // so the jumped fix does not inflate the total.
        assertEquals(
            0.0, LocationPolicy.totalDistanceM(exactReturn), 0.001,
        )
        // A >250km/h leg is a cell jump and is dropped.
        val jump = listOf(
            rp(37.5000, 127.0000, 0L, "car"),
            rp(37.6000, 127.0000, 60_000L, "car"),
        )
        assertEquals(0.0, LocationPolicy.totalDistanceM(jump), 0.001)
    }

    @Test
    fun despikeRemovesSparseJumpButKeepsCornerAndDenseTurn() {
        val min = 60_000L
        // Home -> one fix jumped ~700m east -> school, sampled
        // sparsely: the old return ratio (next fix is the
        // school, not back near home) kept it and the line
        // detoured through a place never visited (2026-12-30).
        val sparseJump = listOf(
            rp(37.5000, 127.0000, 0L, "stop"),
            rp(37.5040, 127.0080, 15 * min, "walk"),
            rp(37.5080, 127.0000, 30 * min, "stop"),
        )
        assertEquals(2, LocationPolicy.despike(sparseJump).size)
        // A plain road corner at the same sparse cadence stays:
        // its detour ratio tops out near 1.41.
        val corner = listOf(
            rp(37.5000, 127.0000, 0L, "car"),
            rp(37.5050, 127.0000, 15 * min, "car"),
            rp(37.5050, 127.0056, 30 * min, "car"),
        )
        assertEquals(3, LocationPolicy.despike(corner).size)
        // The same corner with an explicitly poor accuracy
        // also stays: poor accuracy alone does not turn a
        // ~1.41 corner into a spike (CI #298).
        val poorCorner = listOf(
            rp(37.5000, 127.0000, 0L, "car"),
            LocationPolicy.RoutePoint(
                37.5050, 127.0000, 15 * min, "car",
                accuracyM = 82.0,
            ),
            rp(37.5050, 127.0056, 30 * min, "car"),
        )
        assertEquals(3, LocationPolicy.despike(poorCorner).size)
        // The same sharp bend recorded densely (vehicle cadence)
        // is a real turn, not a spike.
        val denseTurn = listOf(
            rp(37.5000, 127.0000, 0L, "car"),
            rp(37.5040, 127.0080, 1 * min, "car"),
            rp(37.5080, 127.0000, 2 * min, "car"),
        )
        assertEquals(3, LocationPolicy.despike(denseTurn).size)
        // But a dense point whose own accuracy is poor and
        // which bends the line is dropped.
        val poorAccuracy = listOf(
            rp(37.5000, 127.0000, 0L, "car"),
            LocationPolicy.RoutePoint(
                37.5040, 127.0080, 1 * min, "car", accuracyM = 120.0,
            ),
            rp(37.5080, 127.0000, 2 * min, "car"),
        )
        assertEquals(2, LocationPolicy.despike(poorAccuracy).size)
    }

    @Test
    fun despikeRemovesIndoorScatterButKeepsTravel() {
        val min = 60_000L
        fun scatter(lat: Double, lng: Double, ms: Long) =
            LocationPolicy.RoutePoint(
                lat, lng, ms, "car", accuracyM = 72.0,
            )
        // Staying at one place while the fix jumps ~300-400m in
        // a new direction every minute (2026-12-30 user report:
        // long spokes drawn out of the stay, mode reading car).
        // No point returns near its predecessor, so the A-B-C
        // rules alone kept every spoke.
        val staying = listOf(
            scatter(37.5000, 127.0000, 0L),
            scatter(37.5002, 127.0001, 1 * min),
            scatter(37.5030, 127.0030, 2 * min),
            scatter(37.4998, 126.9999, 3 * min),
            scatter(37.4970, 126.9970, 4 * min),
            scatter(37.5001, 127.0000, 5 * min),
            scatter(37.5000, 127.0040, 6 * min),
            scatter(37.4999, 127.0001, 7 * min),
            scatter(37.5000, 127.0000, 8 * min),
        )
        val kept = LocationPolicy.despike(staying)
        assertTrue(kept.all {
            LocationPolicy.distanceM(
                it.lat, it.lng, 37.5000, 127.0000,
            ) < 100.0
        })
        // Real car travel at the same poor accuracy: neighbours
        // spread along the road instead of clustering, so the
        // points stay.
        val driving = (0..8).map { i ->
            scatter(37.5000 + i * 0.0040, 127.0000, i * min)
        }
        assertEquals(
            driving.size,
            LocationPolicy.despike(driving).size,
        )
        // A walk away from a stay at poor accuracy also stays:
        // each point is near the median of its neighbours.
        val walking = (0..8).map { i ->
            scatter(37.5000 + i * 0.0007, 127.0000, i * min)
        }
        assertEquals(
            walking.size,
            LocationPolicy.despike(walking).size,
        )
    }

    @Test
    fun despikeRemovesFlatteringAccuracyScatterAndJumpedEnd() {
        val min = 60_000L
        fun stay(ms: Long) = LocationPolicy.RoutePoint(
            37.5000, 127.0000, ms, "stop", accuracyM = 20.0,
            provider = "gps",
        )
        // A jumped fix reporting a flattering 25m used to bypass
        // the scatter pass (accuracy gate was 40m).
        val flattering = listOf(
            stay(0L), stay(1 * min), stay(2 * min),
            LocationPolicy.RoutePoint(
                37.5030, 127.0030, 3 * min, "stop",
                accuracyM = 25.0, provider = "network",
            ),
            stay(4 * min), stay(5 * min), stay(6 * min),
        )
        assertEquals(
            6, LocationPolicy.despike(flattering).size,
        )
        // The newest point has no next fix: a lone weak jumped
        // end is trimmed so the red pin stays at the stay.
        val jumpedEnd = listOf(
            stay(0L), stay(1 * min), stay(2 * min),
            stay(3 * min), stay(4 * min),
            LocationPolicy.RoutePoint(
                37.5040, 127.0040, 5 * min, "stop",
                accuracyM = null, provider = "network",
            ),
        )
        assertEquals(
            5, LocationPolicy.despike(jumpedEnd).size,
        )
        // An accurate GPS arrival at the end is a real move.
        val gpsArrival = jumpedEnd.dropLast(1) +
            LocationPolicy.RoutePoint(
                37.5040, 127.0040, 5 * min, "walk",
                accuracyM = 10.0, provider = "gps",
            )
        assertEquals(
            6, LocationPolicy.despike(gpsArrival).size,
        )
        // Two weak points in a row at the new place continued
        // the move, so both stay.
        val continued = jumpedEnd +
            LocationPolicy.RoutePoint(
                37.5041, 127.0041, 6 * min, "stop",
                accuracyM = null, provider = "network",
            )
        assertEquals(
            7, LocationPolicy.despike(continued).size,
        )
    }

    @Test
    fun despikeRemovesSparseStayJumpAndNullAccuracyBend() {
        val min = 60_000L
        fun stay(ms: Long, acc: Double?) = LocationPolicy.RoutePoint(
            37.5000, 127.0000, ms, "stop", accuracyM = acc,
            provider = "gps",
        )
        // 15m cadence stay, one 82m fix ~550m away, then back:
        // fewer than 4 neighbours inside 15m used to keep it
        // in the line, the distance and a fake place exit
        // (2026-12-30 16:58).
        val sparse = listOf(
            stay(0L, 30.0), stay(15 * min, 30.0),
            stay(30 * min, 30.0),
            LocationPolicy.RoutePoint(
                37.4950, 127.0000, 44 * min, "stop",
                accuracyM = 82.0, provider = "gps",
            ),
            stay(57 * min, 100.0), stay(72 * min, 30.0),
        )
        val kept = LocationPolicy.despike(sparse)
        assertEquals(5, kept.size)
        assertTrue(kept.none { it.recordedAtMs == 44 * min })
        // Same jump as the newest point: red pin stays.
        val jumpedEnd = listOf(
            stay(0L, 30.0), stay(15 * min, 30.0),
            stay(30 * min, 30.0), stay(45 * min, 30.0),
            LocationPolicy.RoutePoint(
                37.4950, 127.0000, 59 * min, "stop",
                accuracyM = 82.0, provider = "gps",
            ),
        )
        assertEquals(4, LocationPolicy.despike(jumpedEnd).size)
        // An accurate sparse arrival that continues stays.
        val accurate = listOf(
            stay(0L, 30.0), stay(15 * min, 30.0),
            stay(30 * min, 30.0),
            LocationPolicy.RoutePoint(
                37.4950, 127.0000, 44 * min, "stop",
                accuracyM = 10.0, provider = "gps",
            ),
            LocationPolicy.RoutePoint(
                37.4951, 127.0000, 57 * min, "stop",
                accuracyM = 10.0, provider = "gps",
            ),
            LocationPolicy.RoutePoint(
                37.4951, 127.0000, 72 * min, "stop",
                accuracyM = 10.0, provider = "gps",
            ),
        )
        assertEquals(6, LocationPolicy.despike(accurate).size)
        // Null accuracy in a sparse stretch bends the line
        // like poor accuracy (a dense null turn stays, above).
        val nullBend = listOf(
            rp(37.5000, 127.0000, 0L, "car"),
            LocationPolicy.RoutePoint(
                37.5040, 127.0080, 15 * min, "car",
                accuracyM = null,
            ),
            rp(37.5080, 127.0000, 30 * min, "car"),
        )
        assertEquals(2, LocationPolicy.despike(nullBend).size)
    }

    @Test
    fun weakPlaceFixNeedsConsecutiveConfirmation() {
        val min = 60_000L
        val t0 = 10_000_000L
        fun decide(
            wasInside: Boolean,
            distance: Double,
            acc: Double?,
            provider: String?,
            at: Long,
            pending: LocationPolicy.PlaceTransition? = null,
            count: Int = 0,
            since: Long = 0L,
            lastEvent: Long = 0L,
        ) = LocationPolicy.placeDecision(
            wasInside, distance, 150, acc, provider,
            lastEvent, at, pending, count, since,
        )
        // One 82m jumped fix outside: pending only, no exit.
        val first = decide(true, 550.0, 82.0, "gps", t0)
        assertNull(first.transition)
        assertEquals(
            LocationPolicy.PlaceTransition.EXIT, first.pending,
        )
        // Back inside: pending cleared, still no event.
        val back = decide(
            true, 20.0, 100.0, "gps", t0 + 13 * min,
            first.pending, first.pendingCount, first.pendingSinceMs,
        )
        assertNull(back.transition)
        assertNull(back.pending)
        // A second consecutive weak fix outside confirms.
        val second = decide(
            true, 560.0, 82.0, "gps", t0 + 15 * min,
            first.pending, first.pendingCount, first.pendingSinceMs,
        )
        assertEquals(
            LocationPolicy.PlaceTransition.EXIT, second.transition,
        )
        // Strong GPS confirms at once; network never does alone.
        assertEquals(
            LocationPolicy.PlaceTransition.EXIT,
            decide(true, 550.0, 15.0, "gps", t0).transition,
        )
        assertNull(decide(true, 550.0, 15.0, "network", t0).transition)
        assertNull(decide(false, 10.0, null, null, t0).transition)
        // Stale pending restarts instead of confirming.
        val stale = decide(
            true, 550.0, 82.0, "gps",
            t0 + LocationPolicy.PLACE_CONFIRM_WINDOW_MS + 1,
            first.pending, first.pendingCount, first.pendingSinceMs,
        )
        assertNull(stale.transition)
        assertEquals(1, stale.pendingCount)
    }

    @Test
    fun falsePlaceEventPairsAreHiddenOnlyWhenBothWeak() {
        val min = 60_000L
        fun mark(
            id: String, type: String, at: Long, acc: Double?,
        ) = LocationPolicy.PlaceEventMark(
            id, "child1", "place1", type, at, acc,
        )
        val pair = listOf(
            mark("in", "enter", 0L, 30.0),
            mark("out", "exit", 44 * min, 82.0),
            mark("back", "enter", 57 * min, 100.0),
        )
        assertEquals(
            setOf("out", "back"),
            LocationPolicy.falsePlaceEventPairIds(pair),
        )
        // A strong return is a real quick trip: keep both.
        val real = listOf(
            mark("out", "exit", 44 * min, 82.0),
            mark("back", "enter", 57 * min, 15.0),
        )
        assertTrue(
            LocationPolicy.falsePlaceEventPairIds(real).isEmpty(),
        )
        // Long absence is real even when both fixes are weak.
        val long = listOf(
            mark("out", "exit", 0L, 82.0),
            mark("back", "enter", 60 * min, 100.0),
        )
        assertTrue(
            LocationPolicy.falsePlaceEventPairIds(long).isEmpty(),
        )
    }

    @Test
    fun representativeStaysSkipSingleSampleMiddleStay() {
        val min = 60_000L
        fun stay(start: Long, end: Long, count: Int) =
            LocationPolicy.StaySegment(start, end, count, 37.5, 127.0)
        // Home, one jumped fix 20 minutes later, school: the
        // spaced rule alone numbered the lone fix as stay 2
        // while 방문 거점 counted 2 (2026-12-30 user report).
        val stays = listOf(
            stay(0, 30 * min, 3),
            stay(50 * min, 50 * min, 1),
            stay(70 * min, 200 * min, 5),
        )
        val keep = LocationPolicy.representativeStays(stays)
        assertEquals(listOf(true, false, true), keep)
        assertEquals(2, LocationPolicy.representativeNumber(keep, 2))
        // A real middle place (2 samples) still earns a number.
        val withPlace = listOf(
            stay(0, 30 * min, 3),
            stay(50 * min, 52 * min, 2),
            stay(70 * min, 200 * min, 5),
        )
        assertEquals(
            listOf(true, true, true),
            LocationPolicy.representativeStays(withPlace),
        )
    }

    @Test
    fun drawSegmentsBreakWalkStopCar() {
        val min = 60_000L
        val points = listOf(
            rp(37.5000, 127.0000, 0L, "walk"),
            rp(37.5010, 127.0000, 2 * min, "walk"),
            rp(37.5020, 127.0000, 4 * min, "stop"),
            rp(37.5120, 127.0000, 6 * min, "car"),
            rp(37.5220, 127.0000, 8 * min, "car"),
        )
        val segments = LocationPolicy.drawSegments(points)
        assertEquals(2, segments.size)
        assertEquals("walk", segments[0].mode)
        assertEquals("car", segments[1].mode)
    }

    @Test
    fun drawSegmentsSplitSessionAfterLongStayAndGap() {
        val min = 60_000L
        val points = listOf(
            // 40-minute stay at home (session 0 ends here).
            rp(37.5000, 127.0000, 0L, "stop"),
            rp(37.5000, 127.0000, 20 * min, "stop"),
            rp(37.5000, 127.0000, 40 * min, "stop"),
            // Walk out.
            rp(37.5010, 127.0000, 42 * min, "walk"),
            rp(37.5020, 127.0000, 44 * min, "walk"),
            rp(37.5030, 127.0000, 46 * min, "walk"),
            // Recording gap over 45 minutes: never bridged.
            rp(37.5100, 127.0000, 120 * min, "car"),
            rp(37.5200, 127.0000, 122 * min, "car"),
        )
        val segments = LocationPolicy.drawSegments(points)
        assertEquals(2, segments.size)
        assertEquals("walk", segments[0].mode)
        // RoutePath.sessionByVisit: the day's first stay (overnight
        // at home) never splits, so the first move is session 0.
        assertEquals(0, segments[0].session)
        assertEquals("car", segments[1].mode)
        assertTrue(
            LocationPolicy.sessionColor(0) !=
                LocationPolicy.sessionColor(1),
        )
        assertEquals(
            LocationPolicy.sessionColor(0),
            LocationPolicy.sessionColor(5),
        )
    }

    @Test
    fun drawSegmentsDrawThroughShortStayCluster() {
        val min = 60_000L
        // Car, a 2-minute creeping cluster (traffic light / slow
        // traffic: three stop samples inside the 80m stay radius),
        // then car again. The cluster is far below the 15-minute
        // pin rule, so it must stay in the line; folding it out
        // left a pin-less gap mid-road (2026-12-26 user report).
        val points = listOf(
            rp(37.4980, 127.0000, 0L, "car"),
            rp(37.4990, 127.0000, 1 * min, "car"),
            rp(37.5000, 127.0000, 2 * min, "stop"),
            rp(37.5004, 127.0000, 3 * min, "stop"),
            rp(37.5008, 127.0000, 4 * min, "stop"),
            rp(37.5020, 127.0000, 5 * min, "car"),
            rp(37.5030, 127.0000, 6 * min, "car"),
        )
        val segments = LocationPolicy.drawSegments(points)
        assertEquals(1, segments.size)
        assertEquals("car", segments[0].mode)
        assertEquals(points, segments[0].points)
        // Briefly passing through a registered place merges the
        // samples into one stay, but under 15 minutes it still
        // draws through instead of collapsing to a pin.
        val place = LocationPolicy.StayPlace(37.5004, 127.0000, 500)
        val throughPlace =
            LocationPolicy.drawSegments(points, listOf(place))
        assertEquals(1, throughPlace.size)
        assertEquals(points, throughPlace[0].points)
    }

    @Test
    fun drawSegmentsMeetAtModeChangeBeyondBridgeMax() {
        val min = 60_000L
        // Walk, then a car point 400m past the last walk point:
        // consecutive recorded points, so the solid line starts
        // at the shared walk point instead of leaving a gap.
        val points = listOf(
            rp(37.5000, 127.0000, 0L, "walk"),
            rp(37.5010, 127.0000, 2 * min, "walk"),
            rp(37.5046, 127.0000, 4 * min, "car"),
            rp(37.5060, 127.0000, 5 * min, "car"),
        )
        val segments = LocationPolicy.drawSegments(points)
        assertEquals(2, segments.size)
        assertEquals("walk", segments[0].mode)
        assertEquals("car", segments[1].mode)
        assertEquals(points[1], segments[0].points.last())
        assertEquals(points[1], segments[1].points.first())
    }

    @Test
    fun drawSegmentsLongStayMeetsAtPinCentre() {
        val min = 60_000L
        // A 20-minute stay earns a pin: its interior collapses,
        // and both lines meet at the stay centre (the pin), not
        // at the first/last interior samples either side of it.
        val points = listOf(
            rp(37.4980, 127.0000, 0L, "car"),
            rp(37.4990, 127.0000, 1 * min, "car"),
            rp(37.5000, 127.0000, 2 * min, "stop"),
            rp(37.5002, 127.0000, 12 * min, "stop"),
            rp(37.5004, 127.0000, 22 * min, "stop"),
            rp(37.5020, 127.0000, 23 * min, "car"),
            rp(37.5030, 127.0000, 24 * min, "car"),
        )
        val segments = LocationPolicy.drawSegments(points)
        assertEquals(2, segments.size)
        assertEquals(37.5002, segments[0].points.last().lat, 1e-9)
        assertEquals(37.5002, segments[1].points.first().lat, 1e-9)
        assertTrue(
            segments.all { segment ->
                segment.points.none {
                    it.lat == 37.5000 || it.lat == 37.5004
                }
            },
        )
        // A recording gap before the stay is still not bridged:
        // the incoming line ends at its last recorded point.
        val gapped = listOf(
            rp(37.4980, 127.0000, 0L, "car"),
            rp(37.4990, 127.0000, 1 * min, "car"),
            rp(37.5000, 127.0000, 62 * min, "stop"),
            rp(37.5002, 127.0000, 72 * min, "stop"),
            rp(37.5004, 127.0000, 82 * min, "stop"),
            rp(37.5020, 127.0000, 83 * min, "car"),
            rp(37.5030, 127.0000, 84 * min, "car"),
        )
        val gappedSegments = LocationPolicy.drawSegments(gapped)
        assertEquals(2, gappedSegments.size)
        assertEquals(
            gapped[1], gappedSegments[0].points.last(),
        )
        assertEquals(
            37.5002, gappedSegments[1].points.first().lat, 1e-9,
        )
    }

    @Test
    fun drawSegmentsConnectsPinToPinWithoutIntermediatePoints() {
        val min = 60_000L
        // School -> academy on a 15-minute cycle: the last sample
        // at school is followed directly by the first sample at
        // the academy, with no recorded point in between. Both
        // stays earn pins, and the pins must still connect
        // centre to centre instead of floating unconnected
        // (2026-12-28 user report, pins 3 -> 4).
        val points = listOf(
            rp(37.5000, 127.0000, 0L, "stop"),
            rp(37.5000, 127.0000, 10 * min, "stop"),
            rp(37.5000, 127.0000, 20 * min, "stop"),
            rp(37.5050, 127.0000, 35 * min, "walk"),
            rp(37.5050, 127.0000, 45 * min, "stop"),
            rp(37.5050, 127.0000, 55 * min, "stop"),
        )
        val segments = LocationPolicy.drawSegments(points)
        assertEquals(1, segments.size)
        assertEquals("walk", segments[0].mode)
        assertEquals(2, segments[0].points.size)
        assertEquals(37.5000, segments[0].points.first().lat, 1e-9)
        assertEquals(37.5050, segments[0].points.last().lat, 1e-9)
        // A recording gap over 45 minutes between the pins is
        // still not bridged.
        val gapped = listOf(
            rp(37.5000, 127.0000, 0L, "stop"),
            rp(37.5000, 127.0000, 10 * min, "stop"),
            rp(37.5000, 127.0000, 20 * min, "stop"),
            rp(37.5050, 127.0000, 80 * min, "walk"),
            rp(37.5050, 127.0000, 90 * min, "stop"),
            rp(37.5050, 127.0000, 100 * min, "stop"),
        )
        assertTrue(LocationPolicy.drawSegments(gapped).isEmpty())
    }

    @Test
    fun resolveModeDerivesSpeedAndFarCar() {
        // No GPS speed: 500m in 2 minutes is a car.
        assertEquals(
            LocationPolicy.Mode.CAR,
            LocationPolicy.resolveMode(null, 500.0, 120_000L),
        )
        // 100m in 2 minutes is a walk.
        assertEquals(
            LocationPolicy.Mode.WALK,
            LocationPolicy.resolveMode(null, 100.0, 120_000L),
        )
        // Per-sample RouteRules has no far-car rule (that is
        // dominantMode's): 1.6km in 800s is 7.2km/h, so walk here.
        assertEquals(
            LocationPolicy.Mode.WALK,
            LocationPolicy.resolveMode(7.0, 1600.0, 800_000L),
        )
        // Moved past 80m at 9km/h+ is a car (WALK_MAX_SPEED_KMH),
        // and GPS speed alone never decides (동선 평균속도 기준).
        assertEquals(
            LocationPolicy.Mode.CAR,
            LocationPolicy.resolveMode(null, 320.0, 120_000L),
        )
        assertEquals(
            LocationPolicy.Mode.STOP,
            LocationPolicy.resolveMode(50.0, 0.0, 120_000L),
        )
        // Inside the 80m radius at walking speed is 체류, not 도보.
        assertEquals(
            LocationPolicy.Mode.STOP,
            LocationPolicy.resolveMode(null, 50.0, 60_000L),
        )
        assertEquals(
            LocationPolicy.Mode.STOP,
            LocationPolicy.resolveMode(null, 0.0, 0L),
        )
        // 실내 오차 흔들림: 120m 튀어도 정확도가 81m면 실이동이
        // 80m 반경 안이라 체류다 (2026-12-26 나은이 폰 차량 오판).
        assertEquals(
            LocationPolicy.Mode.STOP,
            LocationPolicy.resolveMode(
                null, 120.0, 60_000L,
                accuracyM = 81.0, lastAccuracyM = 58.0,
            ),
        )
        assertEquals(
            LocationPolicy.Mode.STOP,
            LocationPolicy.resolveMode(
                null, 60.0, 120_000L,
                accuracyM = 64.0, lastAccuracyM = 67.0,
            ),
        )
    }

    @Test
    fun displayTextFollowsDaltoRoute() {
        assertEquals("🚗 차량", LocationPolicy.modeText("car"))
        assertEquals("🚶 도보", LocationPolicy.modeText("walk"))
        assertEquals("📍 체류 중", LocationPolicy.modeText("stop"))
        assertEquals("주기 1분", LocationPolicy.intervalBadge("car"))
        assertEquals("주기 2분", LocationPolicy.intervalBadge("walk"))
        assertEquals("주기 15분", LocationPolicy.intervalBadge("stop"))
        assertEquals("500m", LocationPolicy.kmText(500.0))
        assertEquals("3.4km", LocationPolicy.kmText(3400.0))
        assertEquals("1분 미만", LocationPolicy.durationText(30))
        assertEquals("45분", LocationPolicy.durationText(45 * 60))
        assertEquals("9시간 30분", LocationPolicy.durationText(9 * 3600 + 30 * 60))
        assertEquals("세션 1", LocationPolicy.sessionLabel(0))
        assertEquals("세션 3", LocationPolicy.sessionLabel(2))
    }

    @Test
    fun sessionByStayAndRepresentativesFollowRoutePath() {
        val min = 60_000L
        fun stay(start: Long, end: Long) = LocationPolicy.StaySegment(
            start, end, 2, 37.5, 127.0,
        )
        val stays = listOf(
            stay(0, 40 * min),
            // first: never splits
            stay(50 * min, 55 * min),
            stay(70 * min, 110 * min),  // 40m: splits after it
            stay(130 * min, 135 * min),
        )
        assertEquals(listOf(0, 0, 0, 1), LocationPolicy.sessionByStay(stays))
        val keep = LocationPolicy.representativeStays(stays)
        assertTrue(keep[0])
        assertTrue(keep[3])
        assertEquals(1, LocationPolicy.representativeNumber(keep, 0))
    }

    @Test
    fun dominantModeAndSessionTextFollowRoutePath() {
        val min = 60_000L
        val from = LocationPolicy.StaySegment(0, 0, 1, 37.5000, 127.0)
        val far = LocationPolicy.StaySegment(
            20 * min, 20 * min, 1, 37.5200, 127.0,
        )
        // Walk samples but 2.2km in 20m (6.7km/h): really a car.
        assertEquals(
            "car",
            LocationPolicy.dominantMode(listOf("walk", "walk"), from, far),
        )
        assertEquals(
            "car",
            LocationPolicy.dominantMode(listOf("car", "walk"), from, far),
        )
        assertEquals(
            "",
            LocationPolicy.dominantMode(listOf("stop", "stop"), from, far),
        )
        val stat = LocationPolicy.SessionStat(
            0, 3400.0, 12 * min, 2900.0, 9 * min, 500.0, 3 * min,
        )
        assertEquals(
            "총 3.4km · 12분 · 🚗 2.9km · 9분 · 🚶 500m · 3분",
            LocationPolicy.sessionText(stat),
        )
    }

    @Test
    fun markerSizeMatchesDaltoRouteScreen() {
        // 동선 RouteScreen visit pins: 26x35dp, selected
        // 32x43dp, parking-style 28x38dp. The tall pin keeps
        // its aspect ratio instead of being squashed square.
        assertEquals(26, LocationPolicy.MARKER_WIDTH_DP)
        assertEquals(35, LocationPolicy.MARKER_HEIGHT_DP)
        assertEquals(32, LocationPolicy.MARKER_SELECTED_WIDTH_DP)
        assertEquals(43, LocationPolicy.MARKER_SELECTED_HEIGHT_DP)
        assertEquals(28, LocationPolicy.PLACE_MARKER_WIDTH_DP)
        assertEquals(38, LocationPolicy.PLACE_MARKER_HEIGHT_DP)
    }

    @Test
    fun baseIntervalAndBatterySaverFollowDaltoLadder() {
        // RouteLog.INTERVALS with the 15-minute default.
        assertEquals(
            listOf(10, 15, 20, 30, 60),
            LocationPolicy.INTERVAL_MINUTES,
        )
        assertEquals(15, LocationPolicy.normalizeIntervalMinutes(7))
        // Picked base interval drives the settled stop cadence;
        // walk stays min(base, 2m) and car keeps 동선 cadences.
        assertEquals(
            30 * 60_000L,
            LocationPolicy.intervalMs(
                LocationPolicy.Mode.STOP, baseIntervalMinutes = 30,
            ),
        )
        assertEquals(
            2 * 60_000L,
            LocationPolicy.intervalMs(
                LocationPolicy.Mode.WALK, baseIntervalMinutes = 30,
            ),
        )
        assertEquals(
            60_000L,
            LocationPolicy.intervalMs(
                LocationPolicy.Mode.CAR, baseIntervalMinutes = 60,
            ),
        )
        val settings = LocationPolicy.CollectionSettings(
            intervalMinutes = 15,
            batterySaverEnabled = true,
            lowBatteryThresholdPercent = 20,
            lowBatteryIntervalMinutes = 60,
        )
        assertEquals(15, settings.effectiveIntervalMinutes(21, false))
        assertEquals(60, settings.effectiveIntervalMinutes(20, false))
        // Charging or unknown battery never stretches.
        assertEquals(15, settings.effectiveIntervalMinutes(5, true))
        assertEquals(15, settings.effectiveIntervalMinutes(null, false))
        // The saver never shortens below the picked base.
        assertEquals(
            30,
            settings.copy(
                intervalMinutes = 30,
                lowBatteryIntervalMinutes = 10,
            ).effectiveIntervalMinutes(10, false),
        )
        assertEquals(
            "주기 30분",
            LocationPolicy.intervalBadge("stop", 30),
        )
        assertEquals(
            "주기 30초",
            LocationPolicy.intervalBadge("car", 30, charging = true),
        )
    }

    @Test
    fun outlierPointDoesNotSplitSamePlaceStay() {
        // 2026-12-27 report: one indoor point past 80m started
        // a second stay whose centre averaged back to the same
        // house, drawing two numbered pins for one place.
        val min = 60_000L
        val segments = LocationPolicy.staySegments(
            listOf(
                Triple(37.5000, 127.0, 0L),
                Triple(37.5001, 127.0, 15 * min),
                Triple(37.5000, 127.0, 30 * min),
                // Outlier ~85m north, then back home; the
                // second stay's centre averages back near home.
                Triple(37.5008, 127.0, 45 * min),
                Triple(37.5002, 127.0, 60 * min),
                Triple(37.5000, 127.0, 75 * min),
                Triple(37.5001, 127.0, 90 * min),
            ),
        )
        assertEquals(1, segments.size)
        assertEquals(7, segments[0].sampleCount)
        assertEquals(90 * min, segments[0].endMs - segments[0].startMs)
        // A genuinely different nearby stay (centres > 80m)
        // still splits.
        val moved = LocationPolicy.staySegments(
            listOf(
                Triple(37.5000, 127.0, 0L),
                Triple(37.5000, 127.0, 30 * min),
                Triple(37.5015, 127.0, 45 * min),
                Triple(37.5015, 127.0, 75 * min),
            ),
        )
        assertEquals(2, moved.size)
    }

    @Test
    fun spikeStayBetweenSamePlaceStaysMerges() {
        // 2026-12-28 report: 미술학원 stays 13m apart split by
        // one indoor GPS jump between them; neither half alone
        // reached the 15-minute pin rule.
        val min = 60_000L
        val segments = LocationPolicy.staySegments(
            listOf(
                Triple(37.5000, 127.0, 0L),
                Triple(37.5001, 127.0, 6 * min),
                // Spike ~222m north, one sample.
                Triple(37.5020, 127.0, 11 * min),
                Triple(37.5001, 127.0, 16 * min),
                Triple(37.5000, 127.0, 25 * min),
            ),
        )
        assertEquals(1, segments.size)
        assertEquals(0L, segments[0].startMs)
        assertEquals(25 * min, segments[0].endMs)
        // The spike sample is not counted into the merged stay.
        assertEquals(4, segments[0].sampleCount)
        // A genuine short visit elsewhere still separates the
        // stays around it (outer stays are different places).
        val visited = LocationPolicy.staySegments(
            listOf(
                Triple(37.5000, 127.0, 0L),
                Triple(37.5000, 127.0, 30 * min),
                Triple(37.5020, 127.0, 40 * min),
                Triple(37.5040, 127.0, 50 * min),
                Triple(37.5040, 127.0, 80 * min),
            ),
        )
        assertEquals(3, visited.size)
    }

    @Test
    fun carryStartMsJoinsOvernightStay() {
        // 달토끼 RouteLog.carryIn: 전날 마지막 거점과 오늘 첫
        // 거점이 같은 자리(80m 안)·공백 12시간 이하면 전날
        // 시작부터 체류 시간을 합산한다.
        val hour = 60 * 60_000L
        val prev = listOf(
            LocationPolicy.StaySegment(
                startMs = 22 * hour, endMs = 23 * hour + 40 * 60_000L,
                sampleCount = 3, lat = 37.5000, lng = 127.0,
            ),
        )
        val today = listOf(
            LocationPolicy.StaySegment(
                startMs = 24 * hour + 18 * 60_000L,
                endMs = 32 * hour, sampleCount = 5,
                lat = 37.5002, lng = 127.0,
            ),
        )
        assertEquals(
            22 * hour,
            LocationPolicy.carryStartMs(prev, today),
        )
        // Different place at midnight: no carry.
        val elsewhere = listOf(
            today[0].copy(lat = 37.5018),
        )
        assertNull(LocationPolicy.carryStartMs(prev, elsewhere))
        // 달토끼 v1.0.380 carryInDays is centre-distance only:
        // a registered place no longer widens the 80m rule.
        val home = LocationPolicy.StayPlace(37.5010, 127.0, 150)
        assertNull(
            LocationPolicy.carryStartMs(prev, elsewhere, listOf(home)),
        )
        // Abnormally large gap (device off): no carry.
        val late = listOf(
            today[0].copy(
                startMs = 23 * hour + 40 * 60_000L + 13 * hour,
                endMs = 40 * hour,
            ),
        )
        assertNull(LocationPolicy.carryStartMs(prev, late))
        // No previous day / empty today: no carry.
        assertNull(LocationPolicy.carryStartMs(emptyList(), today))
        assertNull(LocationPolicy.carryStartMs(prev, emptyList()))
    }

    @Test
    fun carryInDaysWalksBackSingleStayDays() {
        // 달토끼 v1.0.380 RouteLog.carryInDays: 거점 1개인 날만
        // 계속 거슬러 가고, 2개 이상인 날의 마지막 거점에서
        // 멈춘다. 최대 14일, 공백 12시간·거리 80m 조건 동일.
        val hour = 60 * 60_000L
        fun stay(startH: Long, endH: Long, lat: Double = 37.5000) =
            LocationPolicy.StaySegment(
                startMs = startH * hour, endMs = endH * hour,
                sampleCount = 3, lat = lat, lng = 127.0,
            )
        val today = listOf(stay(24 * 3 + 1, 24 * 3 + 8))
        val yesterday = listOf(stay(24 * 2 + 20, 24 * 3))
        val twoDaysAgo = listOf(
            stay(24 + 9, 24 + 12, 37.5100),
            stay(24 + 18, 24 * 2 + 19),
        )
        val threeDaysAgo = listOf(stay(20, 24 + 8))
        val carry = LocationPolicy.carryInDays(
            listOf(yesterday, twoDaysAgo, threeDaysAgo), today,
        )
        assertEquals((24 + 18) * hour, carry?.startMs)
        assertEquals(2, carry?.daysBack)
        // Empty day breaks the walk; yesterday still carries.
        val broken = LocationPolicy.carryInDays(
            listOf(yesterday, emptyList(), threeDaysAgo), today,
        )
        assertEquals((24 * 2 + 20) * hour, broken?.startMs)
        assertEquals(1, broken?.daysBack)
        // Gap over 12h on the first previous day: no carry.
        assertNull(
            LocationPolicy.carryInDays(
                listOf(listOf(stay(24 * 2, 24 * 2 + 10))), today,
            ),
        )
        // 14-day cap: 20 single-stay days still stop at 14.
        val many = (1..20).map { back ->
            listOf(
                stay(
                    24L * (30 - back) + 20,
                    24L * (31 - back),
                ),
            )
        }
        val capped = LocationPolicy.carryInDays(
            many, listOf(stay(24 * 30 + 1, 24 * 30 + 8)),
        )
        assertEquals(14, capped?.daysBack)
    }

    @Test
    fun stayCentreFollowsRunningAverage() {
        // Points creeping north: each within 80m of the moving
        // average centre merges, unlike a fixed first anchor.
        val segments = LocationPolicy.staySegments(
            listOf(
                Triple(37.5000, 127.0, 0L),
                Triple(37.5004, 127.0, 60_000L),
                Triple(37.5008, 127.0, 120_000L),
            ),
        )
        assertEquals(1, segments.size)
        assertEquals(3, segments[0].sampleCount)
    }
    @Test
    fun placeAlertScheduleWeekdayAfternoonOnly() {
        // 2026-12-28 사용자 요청: 학원은 평일 오후에만 알림.
        // 주말과 등교길 오전 통과는 알림 없이 기록만 남는다.
        val seoul = TimeZone.getTimeZone("Asia/Seoul")
        fun at(year: Int, month: Int, day: Int, hour: Int, min: Int) =
            Calendar.getInstance(seoul).apply {
                set(year, month - 1, day, hour, min, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        // 2026-12-28 is a Monday, 2026-12-26 a Saturday.
        val schedule = LocationPolicy.PlaceAlertSchedule(
            enabled = true,
            days = LocationPolicy.WEEKDAYS,
            startMinute = 12 * 60,
            endMinute = 22 * 60,
        )
        assertTrue(
            LocationPolicy.placeAlertAllowed(
                schedule, at(2026, 12, 28, 15, 0), seoul,
            ),
        )
        // 등교길 오전 통과.
        assertFalse(
            LocationPolicy.placeAlertAllowed(
                schedule, at(2026, 12, 28, 8, 30), seoul,
            ),
        )
        // 주말 오후.
        assertFalse(
            LocationPolicy.placeAlertAllowed(
                schedule, at(2026, 12, 26, 15, 0), seoul,
            ),
        )
        // 시작 시각은 포함, 종료 시각은 제외.
        assertTrue(
            LocationPolicy.placeAlertAllowed(
                schedule, at(2026, 12, 28, 12, 0), seoul,
            ),
        )
        assertFalse(
            LocationPolicy.placeAlertAllowed(
                schedule, at(2026, 12, 28, 22, 0), seoul,
            ),
        )
        // 고급설정 꺼짐(기본)은 매일 24시간.
        assertTrue(
            LocationPolicy.placeAlertAllowed(
                schedule.copy(enabled = false),
                at(2026, 12, 26, 3, 0), seoul,
            ),
        )
        // 요일이 비면 알림 없음.
        assertFalse(
            LocationPolicy.placeAlertAllowed(
                schedule.copy(days = emptySet()),
                at(2026, 12, 28, 15, 0), seoul,
            ),
        )
        assertEquals(
            "평일 12:00~22:00",
            LocationPolicy.placeAlertScheduleLabel(schedule),
        )
        assertEquals(
            "월수금 12:00~22:00",
            LocationPolicy.placeAlertScheduleLabel(
                schedule.copy(
                    days = setOf(
                        Calendar.MONDAY, Calendar.WEDNESDAY,
                        Calendar.FRIDAY,
                    ),
                ),
            ),
        )
        assertEquals(
            "주말 12:00~22:00",
            LocationPolicy.placeAlertScheduleLabel(
                schedule.copy(
                    days = setOf(
                        Calendar.SATURDAY, Calendar.SUNDAY,
                    ),
                ),
            ),
        )
        assertEquals(
            "매일 24시간",
            LocationPolicy.placeAlertScheduleLabel(
                schedule.copy(enabled = false),
            ),
        )
    }

    @Test
    fun placeAlertScheduleOvernightWrapsToNextDay() {
        val seoul = TimeZone.getTimeZone("Asia/Seoul")
        fun at(day: Int, hour: Int) =
            Calendar.getInstance(seoul).apply {
                set(2026, 11, day, hour, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        // 금요일 22:00~02:00: 토요일 새벽 1시는 금요일 일정.
        val schedule = LocationPolicy.PlaceAlertSchedule(
            enabled = true,
            days = setOf(Calendar.FRIDAY),
            startMinute = 22 * 60,
            endMinute = 2 * 60,
        )
        // 2026-12-25 Friday, 12-26 Saturday, 12-27 Sunday.
        assertTrue(
            LocationPolicy.placeAlertAllowed(
                schedule, at(25, 23), seoul,
            ),
        )
        assertTrue(
            LocationPolicy.placeAlertAllowed(
                schedule, at(26, 1), seoul,
            ),
        )
        assertFalse(
            LocationPolicy.placeAlertAllowed(
                schedule, at(26, 23), seoul,
            ),
        )
        assertFalse(
            LocationPolicy.placeAlertAllowed(
                schedule, at(27, 1), seoul,
            ),
        )
        // 시작=종료는 고른 요일 하루 종일.
        val allDay = schedule.copy(
            startMinute = 9 * 60, endMinute = 9 * 60,
        )
        assertTrue(
            LocationPolicy.placeAlertAllowed(
                allDay, at(25, 3), seoul,
            ),
        )
        assertFalse(
            LocationPolicy.placeAlertAllowed(
                allDay, at(26, 3), seoul,
            ),
        )
    }
}
