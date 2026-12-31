package com.kimsh5725.studyreward.domain

import kotlin.math.abs

/**
 * Swipe-between-tabs policy (2026-12-29): the parent and child tab
 * bars are flattened into one left-to-right chain each, so a
 * horizontal drag always moves to the visually adjacent page:
 *
 * Parent: 홈 -> 기록(학습·풀이 -> 보너스·감점 -> 앱·사용 -> 위치)
 *         -> 위치(지도) -> 설정(시간 -> 문항 -> 보상 시간 -> 보상 용돈
 *         -> 위치 -> 공통)
 * Child:  홈 -> 공부하기 -> 문제풀기 -> 이력 -> 설정
 *
 * Pure logic only; the Android pager lives in SwipeTabs.kt. Keeping
 * the chain and the commit thresholds here makes them unit-testable
 * without a device.
 */
object SwipeTabsPolicy {

    const val PARENT_HOME = "parent-home"
    const val RECORD_QUIZ = "record-quiz"
    const val RECORD_BONUS = "record-bonus"
    const val RECORD_USAGE = "record-usage"
    const val RECORD_LOCATION = "record-location"
    const val PARENT_LOCATION = "parent-location"
    const val SETTINGS_TIME = "settings-time"
    const val SETTINGS_QUESTIONS = "settings-questions"
    const val SETTINGS_REWARD_TIME = "settings-reward-time"
    const val SETTINGS_REWARD_ALLOWANCE = "settings-reward-allowance"
    const val SETTINGS_LOCATION = "settings-location"
    const val SETTINGS_COMMON = "settings-common"

    const val CHILD_HOME = "child-home"
    const val CHILD_GUIDE = "child-guide"
    const val CHILD_LEARN = "child-learn"
    const val CHILD_HISTORY = "child-history"
    const val CHILD_SETTINGS = "child-settings"

    val parentChain: List<String> = listOf(
        PARENT_HOME,
        RECORD_QUIZ, RECORD_BONUS, RECORD_USAGE, RECORD_LOCATION,
        PARENT_LOCATION,
        SETTINGS_TIME, SETTINGS_QUESTIONS, SETTINGS_REWARD_TIME,
        SETTINGS_REWARD_ALLOWANCE, SETTINGS_LOCATION, SETTINGS_COMMON,
    )

    val childChain: List<String> = listOf(
        CHILD_HOME, CHILD_LEARN, CHILD_GUIDE, CHILD_HISTORY,
        CHILD_SETTINGS,
    )

    /**
     * 기록/설정 내부 탭 groups: moving inside one group keeps the
     * shared header (title, date row for 기록, underline tab bar)
     * fixed and slides only the body below it (2026-12-30 user
     * video: 내부 탭 이동인데 전체 페이지가 같이 이동). Crossing
     * between bottom tabs (홈/위치) still slides the whole page.
     */
    val recordGroup: Set<String> = setOf(
        RECORD_QUIZ, RECORD_BONUS, RECORD_USAGE, RECORD_LOCATION,
    )
    val settingsGroup: Set<String> = setOf(
        SETTINGS_TIME, SETTINGS_QUESTIONS, SETTINGS_REWARD_TIME,
        SETTINGS_REWARD_ALLOWANCE, SETTINGS_LOCATION,
        SETTINGS_COMMON,
    )

    /** True when [key] has a shared 기록/설정 header to fix. */
    fun hasFixedHeader(key: String): Boolean =
        key in recordGroup || key in settingsGroup

    /**
     * 보상 설정 has a second tab row (시간 보상 / 용돈 보상)
     * under the 설정 header. Moving between those two keeps
     * that row fixed too and slides only the reward body
     * below it (2026-12-30 user report: 시간보상 용돈보상 탭
     * 전체가 다시 그려져). Leaving 보상 for 문항/위치 slides
     * the row away with the body, and entering 보상 slides it
     * in with the preview body, so it never pops in or out
     * on commit.
     */
    val rewardGroup: Set<String> = setOf(
        SETTINGS_REWARD_TIME, SETTINGS_REWARD_ALLOWANCE,
    )

    fun isReward(key: String): Boolean = key in rewardGroup

    /** True when the 시간/용돈 tab row stays fixed. */
    fun keepSubHeader(fromKey: String, toKey: String): Boolean =
        fromKey in rewardGroup && toKey in rewardGroup

    /** True when the preview body must carry the tab row in. */
    fun previewIncludesSubHeader(
        fromKey: String,
        toKey: String,
    ): Boolean = toKey in rewardGroup && fromKey !in rewardGroup

    /** True when [fromKey] -> [toKey] stays inside one group. */
    fun sameInnerGroup(fromKey: String, toKey: String): Boolean =
        (fromKey in recordGroup && toKey in recordGroup) ||
            (fromKey in settingsGroup && toKey in settingsGroup)

    /**
     * Body-only sliding needs both sides to have split their
     * header out: if the current screen's header extraction
     * failed (no fixed header) or the neighbour preview could
     * only be built as a whole page, that transition falls back
     * to the old whole-page slide instead of sliding a
     * header-less body under (or past) a header
     * (2026-12-30 Gemini review).
     */
    fun bodyOnlyEffective(
        requested: Boolean,
        hasFixedHeader: Boolean,
        previewWholePage: Boolean,
    ): Boolean = requested && hasFixedHeader && !previewWholePage

    /**
     * Where to clip a whole-page snapshot preview so only its
     * body shows under the fixed header, or null to not clip
     * at all (whole-page fallback). The snapshot was captured
     * in another window (설정-위치 in ParentLocationActivity,
     * its neighbours in MainActivity), so its header height is
     * recorded at capture time and scaled by the width ratio;
     * clipping by the current header height alone would cut
     * the body or leave a header sliver whenever the two
     * windows' header heights differ (font scale, padding).
     * Unknown snapshot header height (captured before it was
     * recorded) also returns null.
     */
    fun snapshotClipTop(
        snapshotHeaderPx: Int,
        snapshotWidthPx: Int,
        pagerWidthPx: Int,
        currentHeaderPx: Int,
        tolerancePx: Int,
    ): Int? {
        if (snapshotHeaderPx <= 0 || snapshotWidthPx <= 0 ||
            pagerWidthPx <= 0 || currentHeaderPx <= 0
        ) {
            return null
        }
        val scaled = (snapshotHeaderPx.toLong() * pagerWidthPx /
            snapshotWidthPx).toInt()
        return if (abs(scaled - currentHeaderPx) <= tolerancePx) {
            scaled
        } else {
            null
        }
    }

    /**
     * Pages next to a location page across the Activity
     * boundary: 기록-위치 and 설정-시간 neighbour the map tab,
     * 설정-보상(용돈) and 설정-공통 neighbour 설정-위치. These are
     * the MainActivity pages whose last-seen snapshot the
     * location Activity slides in (see SwipeSnapshots), because
     * neither side can render the other inside its window.
     */
    val locationNeighborKeys: Set<String> = setOf(
        RECORD_LOCATION, SETTINGS_TIME,
        SETTINGS_REWARD_ALLOWANCE, SETTINGS_COMMON,
    )

    fun isLocationNeighbor(key: String): Boolean =
        key in locationNeighborKeys

    /**
     * Pages whose last-seen snapshot is captured for swipe
     * previews: the location neighbours above, plus 시간 보상.
     * Entering 보상 from 문항 cannot preview-render the real
     * 보상 tree (it crashed on device, v0.10.176~177), so it
     * slid in a skeleton and then redrew from blank for ~1s
     * every time (2026-12-31 user report); its snapshot slides
     * in instead, like the location crossings. 용돈 보상 is
     * already a location neighbour.
     */
    val snapshotPageKeys: Set<String> =
        locationNeighborKeys + SETTINGS_REWARD_TIME

    fun isSnapshotPage(key: String): Boolean =
        key in snapshotPageKeys

    /**
     * A stored snapshot may stand in for the page only when it
     * was taken for the same child: showing another child's
     * location or records, even for the length of a swipe,
     * would leak across children. An untagged snapshot is a
     * child-independent page (설정-공통) and fits anyone; a
     * child-tagged snapshot never fits an unknown child.
     */
    fun snapshotUsable(
        storedTag: String?,
        requestedTag: String?,
    ): Boolean = storedTag == null ||
        (requestedTag != null && storedTag == requestedTag)

    /**
     * Only the location page and its map-only snapshot
     * ("<page>#map") are persisted to disk, one JPEG per
     * child, so a cold start still has a cover. Every other
     * page's snapshot stays in memory only.
     */
    fun isPersistedSnapshotKey(key: String): Boolean =
        key.removeSuffix("#map") in
            setOf(PARENT_LOCATION, SETTINGS_LOCATION)

    /** (previous, next) keys in the chain [key] belongs to. */
    fun neighbors(key: String): Pair<String?, String?> {
        val chain = when {
            key in parentChain -> parentChain
            key in childChain -> childChain
            else -> return null to null
        }
        val index = chain.indexOf(key)
        return chain.getOrNull(index - 1) to chain.getOrNull(index + 1)
    }

    /**
     * A drag becomes a page swipe only when it is clearly
     * horizontal: past the touch slop and at least 1.5x more
     * horizontal than vertical. Anything else stays with the
     * vertical ScrollView (or the touched control).
     */
    fun isHorizontalDrag(dx: Float, dy: Float, touchSlopPx: Int): Boolean =
        abs(dx) > touchSlopPx && abs(dx) > abs(dy) * 1.5f

    /**
     * Release decision: commit to the neighbour when the drag
     * covered at least 32% of the page width (capped at
     * [maxCommitDxPx] so wide/foldable screens do not demand a
     * very long drag), or when it was a
     * deliberate fling (fast, same direction, at least [minFlingDxPx]
     * of travel so a tap-release jitter never flips a page).
     */
    fun shouldCommit(
        dx: Float,
        pageWidthPx: Int,
        velocityXPxPerSec: Float,
        minFlingDxPx: Float,
        minFlingVelocityPxPerSec: Float,
        maxCommitDxPx: Float = Float.MAX_VALUE,
    ): Boolean {
        if (pageWidthPx <= 0) return false
        if (abs(dx) >= minOf(pageWidthPx * 0.32f, maxCommitDxPx)) {
            return true
        }
        return abs(dx) >= minFlingDxPx &&
            abs(velocityXPxPerSec) >= minFlingVelocityPxPerSec &&
            (dx > 0f) == (velocityXPxPerSec > 0f)
    }

    /**
     * Boundary feedback when there is no neighbour on that side:
     * the page follows the finger at reduced travel, capped, and
     * springs back on release (same feel as the parent-home child
     * card swipe).
     */
    fun rubberBand(dx: Float, maxPx: Float): Float =
        (dx * 0.35f).coerceIn(-maxPx, maxPx)
}