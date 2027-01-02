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

    private fun spend(
        createdAtMs: Long,
        minutes: Int = 1,
        childId: String = "child-1",
        dayKey: String = "2026-12-27",
        kind: RewardEntryKind = RewardEntryKind.SPEND,
    ) = RewardEntry(
        sessionId = "spend-$createdAtMs-$childId-$dayKey",
        childId = childId,
        creditedMinutes = minutes,
        computedMinutes = minutes,
        score = 0, totalQuestions = 0, firstCorrect = 0,
        retryCorrect = 0, practice = false,
        createdAtMs = createdAtMs, dayKey = dayKey, kind = kind,
    )

    @Test
    fun consecutiveSpendMinutesFormOneRangeCard() {
        val t0 = 1_000_000L
        // Five 1-minute rows, one 10-minute break, two more rows;
        // a CREDIT row in between never joins a range.
        val entries = (1..5).map { spend(t0 + it * 60_000L) } +
            spend(t0 + 6 * 60_000L, kind = RewardEntryKind.CREDIT) +
            listOf(
                spend(t0 + 16 * 60_000L),
                spend(t0 + 17 * 60_000L),
            )
        val ranges = UsageSessions.spendRanges(entries)
        assertEquals(2, ranges.size)
        // Newest first, with 시간 범위·합계.
        assertEquals(2, ranges[0].totalMinutes)
        assertEquals(t0 + 15 * 60_000L, ranges[0].startMs)
        assertEquals(t0 + 17 * 60_000L, ranges[0].endMs)
        assertEquals(5, ranges[1].totalMinutes)
        assertEquals(5, ranges[1].rowCount)
        assertEquals(t0, ranges[1].startMs)
        assertEquals(t0 + 5 * 60_000L, ranges[1].endMs)
    }

    @Test
    fun spendRangesNeverCrossChildOrDay() {
        val t0 = 1_000_000L
        val ranges = UsageSessions.spendRanges(
            listOf(
                spend(t0 + 60_000L),
                spend(t0 + 120_000L, childId = "child-2"),
                spend(t0 + 180_000L, dayKey = "2026-12-28"),
                // One missed minute still continues the range.
                spend(t0 + 240_000L),
            ),
        )
        assertEquals(3, ranges.size)
        assertEquals(
            2,
            ranges.single { it.childId == "child-1" &&
                it.dayKey == "2026-12-27" }.totalMinutes,
        )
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

    @Test
    fun summaryFallbackMergesSameDayDevicesOnly() {
        val policies = listOf(
            DeviceAppPolicy(
                appUsageDayKey = "2027-01-02",
                appUsageSec = mapOf(
                    "com.example.video" to 600L,
                    "com.example.game" to 120L,
                    "com.example.zero" to 0L,
                ),
            ),
            DeviceAppPolicy(
                appUsageDayKey = "2027-01-02",
                appUsageSec = mapOf("com.example.video" to 60L),
            ),
            // Yesterday's summary must not leak into today.
            DeviceAppPolicy(
                appUsageDayKey = "2027-01-01",
                appUsageSec = mapOf("com.example.old" to 999L),
            ),
        )
        assertEquals(
            listOf(
                UsageSessions.AppUse("com.example.video", 660L),
                UsageSessions.AppUse("com.example.game", 120L),
            ),
            UsageSessions.summaryFallback(policies, "2027-01-02"),
        )
        assertEquals(
            emptyList<UsageSessions.AppUse>(),
            UsageSessions.summaryFallback(policies, "2027-01-03"),
        )
    }
}
