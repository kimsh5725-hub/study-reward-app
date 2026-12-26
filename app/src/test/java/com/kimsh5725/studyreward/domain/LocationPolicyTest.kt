package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationPolicyTest {
    @Test
    fun modeThresholdsFollowDaltoRouteRules() {
        assertEquals(LocationPolicy.Mode.STOP, LocationPolicy.modeForSpeedKmh(null))
        assertEquals(LocationPolicy.Mode.STOP, LocationPolicy.modeForSpeedKmh(1.9))
        assertEquals(LocationPolicy.Mode.WALK, LocationPolicy.modeForSpeedKmh(5.0))
        assertEquals(LocationPolicy.Mode.CAR, LocationPolicy.modeForSpeedKmh(10.0))
        assertEquals(LocationPolicy.STOP_INTERVAL_MS, LocationPolicy.intervalMs(LocationPolicy.Mode.STOP))
        assertEquals(LocationPolicy.WALK_INTERVAL_MS, LocationPolicy.intervalMs(LocationPolicy.Mode.WALK))
        assertEquals(LocationPolicy.CAR_INTERVAL_MS, LocationPolicy.intervalMs(LocationPolicy.Mode.CAR))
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
        assertEquals(
            0.0,
            LocationPolicy.totalDistanceM(exactReturn),
            0.001,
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
        assertEquals(1, segments[0].session)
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
        // RoutePath far-car: 1.5km+ at 6km/h+ is a car below 10km/h.
        assertEquals(
            LocationPolicy.Mode.CAR,
            LocationPolicy.resolveMode(7.0, 1600.0, 800_000L),
        )
        assertEquals(
            LocationPolicy.Mode.STOP,
            LocationPolicy.resolveMode(null, 0.0, 0L),
        )
        // 실내 오차 흔들림: 120m 튀어도 정확도가 81m면 차량이
        // 아니다 (2026-12-26 나은이 폰 10:41 차량 오판).
        assertEquals(
            LocationPolicy.Mode.WALK,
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
}
