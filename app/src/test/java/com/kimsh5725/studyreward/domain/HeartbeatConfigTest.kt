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
    fun graceMinutesStillNormal() {
        val config = HeartbeatConfig(120)
        val now = 10_000_000_000L
        fun ago(minutes: Long) = now - minutes * 60_000L
        assertEquals(HeartbeatStatus.NORMAL, Heartbeat.status(config, ago(125), now))
        assertEquals(HeartbeatStatus.DELAYED, Heartbeat.status(config, ago(126), now))
    }
}
