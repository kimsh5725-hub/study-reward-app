package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class HeartbeatConfigTest {

    @Test
    fun unverifiableThresholdIsIntervalTimesTwoPlus15() {
        assertEquals(255, HeartbeatConfig(120).unverifiableAfterMinutes)
        assertEquals(25, HeartbeatConfig(5).unverifiableAfterMinutes)
        assertEquals(375, HeartbeatConfig(180).unverifiableAfterMinutes)
    }

    @Test
    fun statusBands() {
        val config = HeartbeatConfig(120)
        val now = 10_000_000_000L
        fun ago(minutes: Long) = now - minutes * 60_000L
        assertEquals(
            HeartbeatStatus.NORMAL,
            Heartbeat.status(config, ago(119), now),
        )
        assertEquals(
            HeartbeatStatus.DELAYED,
            Heartbeat.status(config, ago(200), now),
        )
        assertEquals(
            HeartbeatStatus.UNVERIFIABLE,
            Heartbeat.status(config, ago(256), now),
        )
        assertEquals(
            HeartbeatStatus.UNVERIFIABLE,
            Heartbeat.status(config, null, now),
        )
    }

    @Test
    fun remoteHeartbeatThrottleCountsFromSuccessNotAttempt() {
        val now = 10_000_000_000L
        // Never sent: send.
        assertEquals(true, RemoteHeartbeatThrottle.shouldSend(now, 0, 0, false))
        // Recent success: wait out the 15-minute interval.
        assertEquals(false, RemoteHeartbeatThrottle.shouldSend(
            now, now - 14 * 60_000L, 0, false))
        assertEquals(true, RemoteHeartbeatThrottle.shouldSend(
            now, now - 15 * 60_000L, 0, false))
        // Recent failure retries after 2 minutes, not 15.
        assertEquals(false, RemoteHeartbeatThrottle.shouldSend(
            now, 0, now - 60_000L, false))
        assertEquals(true, RemoteHeartbeatThrottle.shouldSend(
            now, 0, now - 2 * 60_000L, false))
        // In-flight blocks even a forced send; force bypasses waits.
        assertEquals(false, RemoteHeartbeatThrottle.shouldSend(
            now, 0, 0, true, force = true))
        assertEquals(true, RemoteHeartbeatThrottle.shouldSend(
            now, now, now, false, force = true))
    }

    @Test
    fun graceMinutesStillNormal() {
        val config = HeartbeatConfig(120)
        val now = 10_000_000_000L
        fun ago(minutes: Long) = now - minutes * 60_000L
        assertEquals(HeartbeatStatus.NORMAL, Heartbeat.status(config, ago(125), now))
        assertEquals(HeartbeatStatus.DELAYED, Heartbeat.status(config, ago(126), now))
    }
}
