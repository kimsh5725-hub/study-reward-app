package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardPolicyTest {

    private val own = "com.kimsh5725.studyreward"

    @Test
    fun notificationArrivalNeverLocks() {
        assertEquals(GuardAction.IGNORE, GuardPolicy.onNotificationReceived().action)
    }

    @Test
    fun lockedAllowedAppStaysOpen() {
        val d = GuardPolicy.onForeground(
            pkg = "com.android.dialer", ownPkg = own, locked = true,
            allowedPackages = setOf("com.android.dialer"),
            expiredPackages = emptySet(), recentEscapeAtMs = emptyList(), nowMs = 1_000,
        )
        assertEquals(GuardAction.ALLOW, d.action)
        assertFalse(d.logEscaped)
    }

    @Test
    fun lockedDisallowedAppRelocksImmediatelyAndLogs() {
        val d = GuardPolicy.onForeground(
            pkg = "com.game", ownPkg = own, locked = true,
            allowedPackages = setOf("com.android.dialer"),
            expiredPackages = emptySet(), recentEscapeAtMs = emptyList(), nowMs = 1_000,
            trigger = GuardTrigger.NOTIFICATION_CLICK,
        )
        assertEquals(GuardAction.RELOCK_NOW, d.action)
        assertTrue(d.logEscaped)
        assertEquals(GuardTrigger.NOTIFICATION_CLICK, d.trigger)
    }

    @Test
    fun expiredAppGetsGraceAndIsNotLoggedYet() {
        val d = GuardPolicy.onForeground(
            pkg = "com.game", ownPkg = own, locked = false,
            allowedPackages = emptySet(), expiredPackages = setOf("com.game"),
            recentEscapeAtMs = emptyList(), nowMs = 10_000,
        )
        assertEquals(GuardAction.GRACE_THEN_RECOVER, d.action)
        assertEquals(GuardPolicy.GRACE_MS, d.graceMs)
        assertFalse(d.logEscaped)
    }

    @Test
    fun leavingWithinGraceIsNormalCancel() {
        val d = GuardPolicy.onGraceExpired(stillForeground = false, GuardTrigger.OTHER)
        assertEquals(GuardAction.IGNORE, d.action)
        assertFalse(d.logEscaped)
    }

    @Test
    fun stayingPastGraceRecoversAndLogs() {
        val d = GuardPolicy.onGraceExpired(stillForeground = true, GuardTrigger.AUTO_LAUNCH)
        assertEquals(GuardAction.RECOVER_NOW, d.action)
        assertTrue(d.logEscaped)
    }

    @Test
    fun thirdReentryWithinMinuteSkipsGrace() {
        val now = 100_000L
        val d = GuardPolicy.onForeground(
            pkg = "com.game", ownPkg = own, locked = false,
            allowedPackages = emptySet(), expiredPackages = setOf("com.game"),
            recentEscapeAtMs = listOf(now - 30_000, now - 10_000), nowMs = now,
        )
        assertEquals(GuardAction.RECOVER_NOW, d.action)
        assertEquals(0L, d.graceMs)
        assertTrue(d.logEscaped)
    }

    @Test
    fun oldEscapesOutsideWindowDoNotCount() {
        val now = 1_000_000L
        val d = GuardPolicy.onForeground(
            pkg = "com.game", ownPkg = own, locked = false,
            allowedPackages = emptySet(), expiredPackages = setOf("com.game"),
            recentEscapeAtMs = listOf(now - 120_000, now - 90_000), nowMs = now,
        )
        assertEquals(GuardAction.GRACE_THEN_RECOVER, d.action)
    }

    @Test
    fun triggerEstimationUsesRecentClickOnly() {
        assertEquals(
            GuardTrigger.NOTIFICATION_CLICK,
            GuardPolicy.estimateTrigger("com.game", "com.game", 1_000, 3_500),
        )
        assertEquals(
            GuardTrigger.OTHER,
            GuardPolicy.estimateTrigger("com.game", "com.game", 1_000, 9_000),
        )
        assertEquals(
            GuardTrigger.OTHER,
            GuardPolicy.estimateTrigger("com.game", "com.other", 1_000, 1_500),
        )
        assertEquals(
            GuardTrigger.AUTO_LAUNCH,
            GuardPolicy.estimateTrigger("com.game", null, 0, 1_500, autoLaunchHint = true),
        )
    }

    @Test
    fun ownAppAlwaysAllowed() {
        val d = GuardPolicy.onForeground(
            pkg = own, ownPkg = own, locked = true,
            allowedPackages = emptySet(), expiredPackages = setOf(own),
            recentEscapeAtMs = emptyList(), nowMs = 0,
        )
        assertEquals(GuardAction.ALLOW, d.action)
    }
}
