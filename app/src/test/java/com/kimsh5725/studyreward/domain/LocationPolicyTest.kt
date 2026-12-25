package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertTrue(
            LocationPolicy.shouldUploadPeriodic(
                start, 37.5, 127.0,
                start + LocationPolicy.CAR_INTERVAL_MS, 37.5, 127.0, 20.0,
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
    fun retentionIsThirtyDays() {
        val now = 10_000_000_000L
        assertEquals(now - 30L * 24 * 60 * 60 * 1000, LocationPolicy.retentionCutoffMs(now))
    }
}
