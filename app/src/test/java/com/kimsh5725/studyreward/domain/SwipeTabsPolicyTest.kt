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
        // Settings sub-tabs include the 위치 category in tab order,
        // and 보상 splits into 시간 -> 용돈 swipe pages.
        assertEquals(
            SwipeTabsPolicy.SETTINGS_QUESTIONS to
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE,
            SwipeTabsPolicy.neighbors(SwipeTabsPolicy.SETTINGS_REWARD_TIME),
        )
        assertEquals(
            SwipeTabsPolicy.SETTINGS_REWARD_TIME to
                SwipeTabsPolicy.SETTINGS_LOCATION,
            SwipeTabsPolicy.neighbors(
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE,
            ),
        )
        assertEquals(
            SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE to
                SwipeTabsPolicy.SETTINGS_COMMON,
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
            null to SwipeTabsPolicy.CHILD_LEARN,
            SwipeTabsPolicy.neighbors(SwipeTabsPolicy.CHILD_HOME),
        )
        assertEquals(
            SwipeTabsPolicy.CHILD_HOME to
                SwipeTabsPolicy.CHILD_GUIDE,
            SwipeTabsPolicy.neighbors(SwipeTabsPolicy.CHILD_LEARN),
        )
        assertEquals(
            SwipeTabsPolicy.CHILD_LEARN to
                SwipeTabsPolicy.CHILD_HISTORY,
            SwipeTabsPolicy.neighbors(SwipeTabsPolicy.CHILD_GUIDE),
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
    fun locationNeighborSnapshotsStayWithTheirChild() {
        assertTrue(
            SwipeTabsPolicy.isLocationNeighbor(
                SwipeTabsPolicy.RECORD_LOCATION,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.isLocationNeighbor(
                SwipeTabsPolicy.SETTINGS_TIME,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.isLocationNeighbor(
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.isLocationNeighbor(
                SwipeTabsPolicy.SETTINGS_COMMON,
            ),
        )
        // 시간 보상 is not a location neighbour, but its
        // snapshot is captured so entering 보상 from 문항
        // slides content in instead of a skeleton + blank
        // redraw (2026-12-31).
        assertFalse(
            SwipeTabsPolicy.isLocationNeighbor(
                SwipeTabsPolicy.SETTINGS_REWARD_TIME,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.isSnapshotPage(
                SwipeTabsPolicy.SETTINGS_REWARD_TIME,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.isSnapshotPage(
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.isSnapshotPage(
                SwipeTabsPolicy.SETTINGS_QUESTIONS,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.isLocationNeighbor(
                SwipeTabsPolicy.PARENT_LOCATION,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.isLocationNeighbor(
                SwipeTabsPolicy.RECORD_QUIZ,
            ),
        )
        // Same child: usable. Another child or unknown child:
        // never show that child's page, even mid-swipe.
        assertTrue(SwipeTabsPolicy.snapshotUsable("child-a", "child-a"))
        assertFalse(SwipeTabsPolicy.snapshotUsable("child-a", "child-b"))
        assertFalse(SwipeTabsPolicy.snapshotUsable("child-a", null))
        // Untagged = child-independent page (설정-공통).
        assertTrue(SwipeTabsPolicy.snapshotUsable(null, "child-a"))
        assertTrue(SwipeTabsPolicy.snapshotUsable(null, null))
        // Only the location page and its map-only snapshot
        // are persisted per child for the cold-start cover.
        assertTrue(
            SwipeTabsPolicy.isPersistedSnapshotKey(
                SwipeTabsPolicy.PARENT_LOCATION,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.isPersistedSnapshotKey(
                SwipeTabsPolicy.PARENT_LOCATION + "#map",
            ),
        )
        assertTrue(
            SwipeTabsPolicy.isPersistedSnapshotKey(
                SwipeTabsPolicy.SETTINGS_LOCATION + "#map",
            ),
        )
        assertFalse(
            SwipeTabsPolicy.isPersistedSnapshotKey(
                SwipeTabsPolicy.RECORD_LOCATION,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.isPersistedSnapshotKey(
                SwipeTabsPolicy.RECORD_LOCATION + "#map",
            ),
        )
    }

    @Test
    fun innerTabMovesKeepTheSharedHeaderFixed() {
        // 기록 내부 탭 and 설정 내부 탭 (incl. 설정-위치) slide
        // only the body under the fixed header/tab bar.
        assertTrue(
            SwipeTabsPolicy.sameInnerGroup(
                SwipeTabsPolicy.RECORD_QUIZ,
                SwipeTabsPolicy.RECORD_BONUS,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.sameInnerGroup(
                SwipeTabsPolicy.RECORD_USAGE,
                SwipeTabsPolicy.RECORD_LOCATION,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.sameInnerGroup(
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE,
                SwipeTabsPolicy.SETTINGS_LOCATION,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.sameInnerGroup(
                SwipeTabsPolicy.SETTINGS_LOCATION,
                SwipeTabsPolicy.SETTINGS_COMMON,
            ),
        )
        // Bottom-tab crossings slide the whole page, header too.
        assertFalse(
            SwipeTabsPolicy.sameInnerGroup(
                SwipeTabsPolicy.PARENT_HOME,
                SwipeTabsPolicy.RECORD_QUIZ,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.sameInnerGroup(
                SwipeTabsPolicy.RECORD_LOCATION,
                SwipeTabsPolicy.PARENT_LOCATION,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.sameInnerGroup(
                SwipeTabsPolicy.PARENT_LOCATION,
                SwipeTabsPolicy.SETTINGS_TIME,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.sameInnerGroup(
                SwipeTabsPolicy.RECORD_LOCATION,
                SwipeTabsPolicy.SETTINGS_TIME,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.hasFixedHeader(
                SwipeTabsPolicy.RECORD_QUIZ,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.hasFixedHeader(
                SwipeTabsPolicy.SETTINGS_COMMON,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.hasFixedHeader(
                SwipeTabsPolicy.PARENT_HOME,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.hasFixedHeader(
                SwipeTabsPolicy.PARENT_LOCATION,
            ),
        )
    }

    @Test
    fun rewardSubTabsKeepTheirTabRowFixed() {
        // 시간 보상 <-> 용돈 보상: the second tab row stays
        // fixed with the 설정 header, body below slides.
        assertTrue(
            SwipeTabsPolicy.keepSubHeader(
                SwipeTabsPolicy.SETTINGS_REWARD_TIME,
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.keepSubHeader(
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE,
                SwipeTabsPolicy.SETTINGS_REWARD_TIME,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.previewIncludesSubHeader(
                SwipeTabsPolicy.SETTINGS_REWARD_TIME,
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE,
            ),
        )
        // Entering 보상 from 문항/위치: the tab row slides in
        // with the preview body instead of popping in.
        assertTrue(
            SwipeTabsPolicy.previewIncludesSubHeader(
                SwipeTabsPolicy.SETTINGS_QUESTIONS,
                SwipeTabsPolicy.SETTINGS_REWARD_TIME,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.previewIncludesSubHeader(
                SwipeTabsPolicy.SETTINGS_LOCATION,
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.keepSubHeader(
                SwipeTabsPolicy.SETTINGS_QUESTIONS,
                SwipeTabsPolicy.SETTINGS_REWARD_TIME,
            ),
        )
        // Leaving 보상: the row slides away with the body;
        // the neighbour preview carries no row of its own.
        assertFalse(
            SwipeTabsPolicy.keepSubHeader(
                SwipeTabsPolicy.SETTINGS_REWARD_TIME,
                SwipeTabsPolicy.SETTINGS_QUESTIONS,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.previewIncludesSubHeader(
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE,
                SwipeTabsPolicy.SETTINGS_LOCATION,
            ),
        )
        assertTrue(
            SwipeTabsPolicy.isReward(
                SwipeTabsPolicy.SETTINGS_REWARD_TIME,
            ),
        )
        assertFalse(
            SwipeTabsPolicy.isReward(
                SwipeTabsPolicy.SETTINGS_QUESTIONS,
            ),
        )
    }

    @Test
    fun bodyOnlyFallsBackWhenEitherHeaderSplitFailed() {
        // Both sides split: body-only slide under fixed header.
        assertTrue(
            SwipeTabsPolicy.bodyOnlyEffective(
                requested = true,
                hasFixedHeader = true,
                previewWholePage = false,
            ),
        )
        // Current screen could not split its header out.
        assertFalse(
            SwipeTabsPolicy.bodyOnlyEffective(
                requested = true,
                hasFixedHeader = false,
                previewWholePage = false,
            ),
        )
        // Neighbour preview is a whole page (its header rows
        // are still inside the body column).
        assertFalse(
            SwipeTabsPolicy.bodyOnlyEffective(
                requested = true,
                hasFixedHeader = true,
                previewWholePage = true,
            ),
        )
        // Bottom-tab crossings never slide body-only.
        assertFalse(
            SwipeTabsPolicy.bodyOnlyEffective(
                requested = false,
                hasFixedHeader = true,
                previewWholePage = false,
            ),
        )
    }

    @Test
    fun snapshotClipUsesRecordedHeaderHeight() {
        // Same width, same header height: clip at the header.
        assertEquals(
            240,
            SwipeTabsPolicy.snapshotClipTop(
                snapshotHeaderPx = 240,
                snapshotWidthPx = 1080,
                pagerWidthPx = 1080,
                currentHeaderPx = 240,
                tolerancePx = 6,
            ),
        )
        // Snapshot taken at half width scales back up.
        assertEquals(
            240,
            SwipeTabsPolicy.snapshotClipTop(
                snapshotHeaderPx = 120,
                snapshotWidthPx = 540,
                pagerWidthPx = 1080,
                currentHeaderPx = 242,
                tolerancePx = 6,
            ),
        )
        // Header heights disagree beyond tolerance (font
        // scale/padding): do not clip, slide whole instead.
        assertNull(
            SwipeTabsPolicy.snapshotClipTop(
                snapshotHeaderPx = 280,
                snapshotWidthPx = 1080,
                pagerWidthPx = 1080,
                currentHeaderPx = 240,
                tolerancePx = 6,
            ),
        )
        // Header height not recorded at capture time.
        assertNull(
            SwipeTabsPolicy.snapshotClipTop(
                snapshotHeaderPx = 0,
                snapshotWidthPx = 1080,
                pagerWidthPx = 1080,
                currentHeaderPx = 240,
                tolerancePx = 6,
            ),
        )
        // Current header not laid out yet.
        assertNull(
            SwipeTabsPolicy.snapshotClipTop(
                snapshotHeaderPx = 240,
                snapshotWidthPx = 1080,
                pagerWidthPx = 1080,
                currentHeaderPx = 0,
                tolerancePx = 6,
            ),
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