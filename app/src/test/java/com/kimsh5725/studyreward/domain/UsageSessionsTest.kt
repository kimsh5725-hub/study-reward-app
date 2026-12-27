package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class UsageSessionsTest {

    private var seq = 0L

    private fun delta(
        startMs: Long,
        pkg: String = "com.example.video",
        deviceId: String = "device-1",
        dayKey: String = "2026-12-27",
        baseSec: Int = 60,
        deviceCommonSec: Int = 0,
    ): UsageDelta {
        seq += 1
        return UsageDelta(
            id = "usage-$deviceId-$seq",
            childId = "child-1",
            deviceId = deviceId,
            dayKey = dayKey,
            seq = seq,
            pkg = pkg,
            windowStartMs = startMs,
            windowEndMs = startMs + 60_000L,
            requestedSec = 60,
            baseSec = baseSec,
            childDeviceSec = 0,
            deviceCommonSec = deviceCommonSec,
            childWideSec = 0,
        )
    }

    @Test
    fun consecutiveMinutesFormOneSessionWithAppSplit() {
        val t0 = 1_000_000L
        val deltas = listOf(
            delta(t0, pkg = "com.example.video"),
            delta(t0 + 60_000L, pkg = "com.example.video"),
            delta(t0 + 120_000L, pkg = "com.example.game"),
        )
        val sessions = UsageSessions.sessions(deltas)
        assertEquals(1, sessions.size)
        assertEquals(t0, sessions[0].startMs)
        assertEquals(t0 + 180_000L, sessions[0].endMs)
        assertEquals(180L, sessions[0].totalSec)
        assertEquals(
            listOf(
                UsageSessions.AppUse("com.example.video", 120L),
                UsageSessions.AppUse("com.example.game", 60L),
            ),
            sessions[0].apps,
        )
        assertEquals(180L, UsageSessions.totalSec(deltas))
    }

    @Test
    fun idleGapAndDayChangeSplitSessions() {
        val t0 = 1_000_000L
        val deltas = listOf(
            delta(t0),
            // 10 idle minutes: a new session.
            delta(t0 + 11 * 60_000L),
            delta(t0 + 12 * 60_000L),
            // Next reward day never merges with the previous one.
            delta(t0 + 13 * 60_000L, dayKey = "2026-12-28"),
        )
        val sessions = UsageSessions.sessions(deltas)
        assertEquals(3, sessions.size)
        // Newest first.
        assertEquals("2026-12-28", sessions[0].dayKey)
        assertEquals(120L, sessions[1].totalSec)
        assertEquals(60L, sessions[2].totalSec)
    }

    @Test
    fun deviceOpenSecondsAndOtherDevicesDoNotMerge() {
        val t0 = 1_000_000L
        val deltas = listOf(
            // Entirely device-open time: not the child's usage.
            delta(t0, baseSec = 0, deviceCommonSec = 60),
            delta(t0 + 60_000L, baseSec = 30, deviceCommonSec = 30),
            // Same minutes on another device stay a separate session.
            delta(t0 + 60_000L, deviceId = "device-2"),
        )
        val sessions = UsageSessions.sessions(deltas)
        assertEquals(2, sessions.size)
        assertEquals(90L, UsageSessions.totalSec(deltas))
        assertEquals(
            listOf(60L, 30L),
            sessions.map { it.totalSec }.sortedDescending(),
        )
    }
}
