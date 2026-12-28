package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeTabsPolicyTest {

    @Test
    fun parentChainFlattensBottomAndSubTabs() {
        assertEquals(
            null to SwipeTabsPolicy.RECORD_QUIZ,
            SwipeTabsPolicy.neighbors(SwipeTabsPolicy.PARENT_HOME),
        )
        // Record sub-tabs chain into the location bottom tab.
        assertEquals(
            SwipeTabsPolicy.RECORD_USAGE to SwipeTabsPolicy.PARENT_LOCATION,
            SwipeTabsPolicy.neighbors(SwipeTabsPolicy.RECORD_LOCATION),
        )
        // The location map sits between 기록 and 설정(시간).
        assertEquals(
            SwipeTabsPolicy.RECORD_LOCATION to SwipeTabsPolicy.SETTINGS_TIME,
            SwipeTabsPolicy.neighbors(SwipeTabsPolicy.PARENT_LOCATION),
        )
        // Settings sub-tabs include the 위치 category in tab order.
        assertEquals(
            SwipeTabsPolicy.SETTINGS_REWARD to SwipeTabsPolicy.SETTINGS_COMMON,
            SwipeTabsPolicy.neighbors(SwipeTabsPolicy.SETTINGS_LOCATION),
        )
        assertEquals(
            SwipeTabsPolicy.SETTINGS_LOCATION to null,
            SwipeTabsPolicy.neighbors(SwipeTabsPolicy.SETTINGS_COMMON),
        )
    }

    @Test
    fun childChainMatchesBottomTabs() {
        assertEquals(
            null to SwipeTabsPolicy.CHILD_GUIDE,
            SwipeTabsPolicy.neighbors(SwipeTabsPolicy.CHILD_HOME),
        )
        assertEquals(
            SwipeTabsPolicy.CHILD_HISTORY to null,
            SwipeTabsPolicy.neighbors(SwipeTabsPolicy.CHILD_SETTINGS),
        )
        assertEquals(
            null to null,
            SwipeTabsPolicy.neighbors("no-such-tab"),
        )
    }

    @Test
    fun horizontalDragNeedsSlopAndDominance() {
        assertFalse(SwipeTabsPolicy.isHorizontalDrag(8f, 0f, 12))
        assertFalse(SwipeTabsPolicy.isHorizontalDrag(30f, 25f, 12))
        assertTrue(SwipeTabsPolicy.isHorizontalDrag(-40f, 10f, 12))
        assertTrue(SwipeTabsPolicy.isHorizontalDrag(40f, -10f, 12))
    }

    @Test
    fun commitByDistanceOrFling() {
        // 32% of a 1000px page.
        assertTrue(
            SwipeTabsPolicy.shouldCommit(-320f, 1000, 0f, 100f, 900f),
        )
        assertFalse(
            SwipeTabsPolicy.shouldCommit(-200f, 1000, 0f, 100f, 900f),
        )
        // Fast fling with enough travel commits early...
        assertTrue(
            SwipeTabsPolicy.shouldCommit(-120f, 1000, -1500f, 100f, 900f),
        )
        // ...but a fling back towards the current page does not.
        assertFalse(
            SwipeTabsPolicy.shouldCommit(-120f, 1000, 1500f, 100f, 900f),
        )
        // Wide screens cap the distance threshold.
        assertTrue(
            SwipeTabsPolicy.shouldCommit(
                -700f, 3000, 0f, 100f, 900f, maxCommitDxPx = 660f,
            ),
        )
        // Tiny travel never commits, however fast the release.
        assertFalse(
            SwipeTabsPolicy.shouldCommit(-40f, 1000, -3000f, 100f, 900f),
        )
    }

    @Test
    fun rubberBandIsReducedAndCapped() {
        assertEquals(35f, SwipeTabsPolicy.rubberBand(100f, 72f), 0.001f)
        assertEquals(72f, SwipeTabsPolicy.rubberBand(1000f, 72f), 0.001f)
        assertEquals(-72f, SwipeTabsPolicy.rubberBand(-1000f, 72f), 0.001f)
        assertNull(SwipeTabsPolicy.neighbors("quiz").first)
    }
}
