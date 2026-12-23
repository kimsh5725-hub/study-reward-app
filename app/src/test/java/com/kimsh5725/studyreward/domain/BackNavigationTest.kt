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
    fun quizAndResultBack() {
        assertEquals(
            BackAction.CONFIRM_ABANDON_QUIZ,
            BackNavigation.actionFor(Screen.QUIZ),
        )
        assertEquals(
            BackAction.TO_CHILD_HOME,
            BackNavigation.actionFor(Screen.RESULT),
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
