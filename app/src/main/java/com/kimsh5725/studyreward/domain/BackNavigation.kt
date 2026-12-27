package com.kimsh5725.studyreward.domain

/**
 * Back-stack isolation (SCREEN_PLAN §0.2-16, §3.6): role switches
 * happen only through explicit buttons (child -> parent always via
 * the D00 parent PIN gate; parent -> child via preview / test-mode
 * bar). The Back key/gesture must never jump between roles: from the
 * child home it exits the app (or returns to profile select on a
 * shared tablet), and from the parent home it exits instead of
 * falling through to the child home.
 *
 * This is the pure decision table; MainActivity maps its current
 * screen onto [Screen] and executes the returned [BackAction].
 */
enum class Screen {
    ROLE_SELECT,      // S01
    PROFILE_SELECT,   // C00
    CHILD_HOME,       // C01
    PARENT_HOME,      // P02
    CHILD_PAIRING,    // C02 pairing step
    CHILD_HISTORY,    // C05 child study history tab
    CHILD_SETTINGS,   // C06 child settings tab
    CHILD_STUDY,      // 공부하기 tab (lesson list, 2026-12-27)
    CHILD_LESSON,     // lesson player (WebView); leaving = no reward
    REWARD_GUIDE,     // C03-0 보상 안내 (문제 풀기 전)
    QUIZ,             // C03
    RESULT,           // C04
    PARENT_SUB,       // P03/P04/P05/P06/P07/P08 detail pages
}

enum class BackAction {
    /** Leave the app to the launcher; never another role's screen. */
    EXIT_APP,

    /** Shared tablet: back to profile select (C00). */
    TO_PROFILE_SELECT,

    /** Parent preview of the child home: back to the parent home. */
    TO_PARENT_HOME,

    /** Parent detail page: back to the parent home, childId kept. */
    TO_PARENT_HOME_KEEP_CHILD,

    /** Pairing step back to role select (C02 -> S01). */
    TO_ROLE_SELECT,

    /** Quiz: confirm abandoning before returning to the child home. */
    CONFIRM_ABANDON_QUIZ,

    /** Result is already settled: straight back to the child home. */
    TO_CHILD_HOME,

    /** Lesson player: confirm leaving (no completion, no reward). */
    CONFIRM_LEAVE_LESSON,

    /** Nested detail page: back to the previous page, not home. */
    TO_PREVIOUS_PAGE,
}

object BackNavigation {

    fun actionFor(
        screen: Screen,
        /** True while a parent is previewing the child home (§3.5). */
        previewingChild: Boolean = false,
        /** True on a shared device with 2+ children (C00 exists). */
        sharedDevice: Boolean = false,
        /**
         * True when this detail page was opened from another detail
         * page (e.g. child reward settings -> reward mode/values):
         * Back returns one step instead of jumping home
         * (user report 2026-12-24).
         */
        hasPreviousPage: Boolean = false,
    ): BackAction = when (screen) {
        Screen.ROLE_SELECT -> BackAction.EXIT_APP
        Screen.PROFILE_SELECT -> BackAction.EXIT_APP
        Screen.CHILD_HOME -> when {
            previewingChild -> BackAction.TO_PARENT_HOME
            sharedDevice -> BackAction.TO_PROFILE_SELECT
            else -> BackAction.EXIT_APP
        }
        Screen.PARENT_HOME -> BackAction.EXIT_APP
        Screen.CHILD_PAIRING ->
            if (hasPreviousPage) BackAction.TO_PREVIOUS_PAGE
            else BackAction.TO_ROLE_SELECT
        Screen.REWARD_GUIDE -> BackAction.TO_CHILD_HOME
        Screen.QUIZ -> BackAction.CONFIRM_ABANDON_QUIZ
        Screen.RESULT -> BackAction.TO_CHILD_HOME
        // Child tabs return to the child home; a nested page opened
        // from a tab (wrong-question detail) returns one step.
        Screen.CHILD_HISTORY, Screen.CHILD_SETTINGS, Screen.CHILD_STUDY ->
            if (hasPreviousPage) BackAction.TO_PREVIOUS_PAGE
            else BackAction.TO_CHILD_HOME
        // Leaving a lesson mid-way records nothing and pays nothing;
        // the player confirms first so a stray Back cannot lose it.
        Screen.CHILD_LESSON -> BackAction.CONFIRM_LEAVE_LESSON
        Screen.PARENT_SUB ->
            if (hasPreviousPage) BackAction.TO_PREVIOUS_PAGE
            else BackAction.TO_PARENT_HOME_KEEP_CHILD
    }
}
