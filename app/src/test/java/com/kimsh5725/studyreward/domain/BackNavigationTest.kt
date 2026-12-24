package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class BackNavigationTest {

    @Test
    fun childHomeBackNeverJumpsToParentOrRoleSelect() {
        assertEquals(
            BackAction.EXIT_APP,
            BackNavigation.actionFor(Screen.CHILD_HOME),
        )
        assertEquals(
            BackAction.TO_PROFILE_SELECT,
            BackNavigation.actionFor(Screen.CHILD_HOME, sharedDevice = true),
        )
        assertEquals(
            BackAction.TO_PARENT_HOME,
            BackNavigation.actionFor(Screen.CHILD_HOME, previewingChild = true),
        )
    }

    @Test
    fun parentHomeBackExitsInsteadOfChildHome() {
        assertEquals(
            BackAction.EXIT_APP,
            BackNavigation.actionFor(Screen.PARENT_HOME),
        )
        assertEquals(
            BackAction.TO_PARENT_HOME_KEEP_CHILD,
            BackNavigation.actionFor(Screen.PARENT_SUB),
        )
    }

    @Test
    fun nestedDetailBackReturnsToPreviousPageNotHome() {
        // 자녀 보상설정 -> 보상방식·값 설정 -> 뒤로가기: 보상설정으로.
        assertEquals(
            BackAction.TO_PREVIOUS_PAGE,
            BackNavigation.actionFor(Screen.PARENT_SUB, hasPreviousPage = true),
        )
        assertEquals(
            BackAction.TO_PREVIOUS_PAGE,
            BackNavigation.actionFor(Screen.CHILD_PAIRING, hasPreviousPage = true),
        )
        // First-level detail pages still return home.
        assertEquals(
            BackAction.TO_PARENT_HOME_KEEP_CHILD,
            BackNavigation.actionFor(Screen.PARENT_SUB, hasPreviousPage = false),
        )
    }

    @Test
    fun childTabsBackToChildHome() {
        // 자녀 이력/설정 탭에서 뒤로가면 자녀 홈으로, 틀린 문제
        // 상세처럼 한 단계 들어간 화면에서는 이전 페이지로.
        assertEquals(
            BackAction.TO_CHILD_HOME,
            BackNavigation.actionFor(Screen.CHILD_HISTORY),
        )
        assertEquals(
            BackAction.TO_CHILD_HOME,
            BackNavigation.actionFor(Screen.CHILD_SETTINGS),
        )
        assertEquals(
            BackAction.TO_PREVIOUS_PAGE,
            BackNavigation.actionFor(Screen.CHILD_HISTORY, hasPreviousPage = true),
        )
    }

    @Test
    fun quizAndResultBack() {
        assertEquals(
            BackAction.CONFIRM_ABANDON_QUIZ,
            BackNavigation.actionFor(Screen.QUIZ),
        )
        assertEquals(
            BackAction.TO_CHILD_HOME,
            BackNavigation.actionFor(Screen.RESULT),
        )
        // 보상 안내에서 뒤로가면 자녀 홈으로 (역할 전환 없음).
        assertEquals(
            BackAction.TO_CHILD_HOME,
            BackNavigation.actionFor(Screen.REWARD_GUIDE),
        )
        assertEquals(
            BackAction.TO_ROLE_SELECT,
            BackNavigation.actionFor(Screen.CHILD_PAIRING),
        )
        assertEquals(
            BackAction.EXIT_APP,
            BackNavigation.actionFor(Screen.ROLE_SELECT),
        )
        assertEquals(
            BackAction.EXIT_APP,
            BackNavigation.actionFor(Screen.PROFILE_SELECT),
        )
    }
}
