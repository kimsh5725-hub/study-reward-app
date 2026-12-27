package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class AppUsageRewardDefaultsTest {
    @Test fun recordAccumulatesAndSkipsOwn() {
        var m = AppUsage.record(emptyMap(), "a.app", 60, "own")
        m = AppUsage.record(m, "a.app", 30, "own")
        m = AppUsage.record(m, "own", 999, "own")
        assertEquals(90L, m["a.app"])
        assertEquals(1, m.size)
    }
    @Test fun topAndLabel() {
        val top = AppUsage.top(mapOf("a" to 3600L, "b" to 600L), mapOf("a" to "A앱"))
        assertEquals("A앱", top[0].label)
        assertEquals("1시간", AppUsage.durationLabel(3600))
        assertEquals("12분", AppUsage.durationLabel(720))
    }
    @Test fun rewardDefaultsFillBlankOnly() {
        assertEquals("70", RewardDefaults.withDefault("threshold_score", ""))
        assertEquals("80", RewardDefaults.withDefault("threshold_score", "80"))
        assertEquals("", RewardDefaults.withDefault("unknown_key", ""))
    }
}
