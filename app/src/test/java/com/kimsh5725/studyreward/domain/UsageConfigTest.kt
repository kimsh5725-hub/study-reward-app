package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class UsageConfigTest {

    @Test
    fun catchUpWindowIsLongerThanOnePollButBounded() {
        val c = UsageConfig()
        assertEquals(60, c.deltaSec)
        assertEquals(120, c.maxCatchUpSec)
    }

    @Test(expected = IllegalArgumentException::class)
    fun catchUpCannotBeShorterThanOneDelta() {
        UsageConfig(deltaSec = 60, maxCatchUpSec = 30)
    }
}
