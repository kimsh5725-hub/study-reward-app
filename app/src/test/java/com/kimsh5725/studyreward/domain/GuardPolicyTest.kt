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
    fun samsungPayAlwaysAllowedWhileLocked() {
        // 2026-12-31 user choice: 삼성페이는 잠금 중에도 항상
        // 허용 (전화·메시지처럼). 부모가 허용 앱에 추가하지
        // 않았고 만료 목록에 있어도 잠금이 덮으면 안 된다.
        for (pkg in listOf(
            "com.samsung.android.spay",
            "com.samsung.android.spayfw",
            "com.samsung.android.samsungpass",
        )) {
            val d = GuardPolicy.onForeground(
                pkg = pkg, ownPkg = own, locked = true,
                allowedPackages = emptySet(),
                expiredPackages = setOf(pkg),
                recentEscapeAtMs = emptyList(), nowMs = 1_000,
            )
            assertEquals(pkg, GuardAction.ALLOW, d.action)
            assertFalse(pkg, d.logEscaped)
        }
    }

    @Test
    fun lockedPictureInPictureFromDisallowedAppMustPause() {
        // 2026-12-31: lock screen up, PiP video kept playing over it.
        val pause = GuardPolicy.pictureInPicturePackagesToPause(
            locked = true,
            pipPackages = listOf("com.google.android.youtube"),
            ownPkg = own,
            allowedPackages = setOf("com.android.dialer"),
        )
        assertEquals(setOf("com.google.android.youtube"), pause)
    }

    @Test
    fun pictureInPictureLeftAloneWhileUnlockedOrAllowed() {
        assertTrue(
            GuardPolicy.pictureInPicturePackagesToPause(
                locked = false,
                pipPackages = listOf("com.google.android.youtube"),
                ownPkg = own,
                allowedPackages = emptySet(),
            ).isEmpty(),
        )
        assertTrue(
            GuardPolicy.pictureInPicturePackagesToPause(
                locked = true,
                pipPackages = listOf(
                    own,
                    "com.android.dialer",
                    "com.samsung.android.spay",
                ),
                ownPkg = own,
                allowedPackages = setOf("com.android.dialer"),
            ).isEmpty(),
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

    @Test
    fun pipMeterPackageChargesVideoOverAllowedForeground() {
        val pip = listOf("com.google.android.youtube")
        assertEquals(
            "com.google.android.youtube",
            GuardPolicy.pictureInPictureMeterPackage(
                foregroundPkg = own, pipPackages = pip, ownPkg = own,
                allowedPackages = emptySet(),
            ),
        )
        assertEquals(
            "com.google.android.youtube",
            GuardPolicy.pictureInPictureMeterPackage(
                foregroundPkg = "com.android.dialer", pipPackages = pip,
                ownPkg = own,
                allowedPackages = setOf("com.android.dialer"),
            ),
        )
        // A real restricted foreground already drains: keep it.
        assertEquals(
            "com.example.game",
            GuardPolicy.pictureInPictureMeterPackage(
                foregroundPkg = "com.example.game", pipPackages = pip,
                ownPkg = own, allowedPackages = emptySet(),
            ),
        )
        // No PiP: foreground unchanged. Safety PiP never charged.
        assertEquals(
            own,
            GuardPolicy.pictureInPictureMeterPackage(
                foregroundPkg = own, pipPackages = emptyList(),
                ownPkg = own, allowedPackages = emptySet(),
            ),
        )
        assertEquals(
            own,
            GuardPolicy.pictureInPictureMeterPackage(
                foregroundPkg = own,
                pipPackages = listOf("com.samsung.android.spay"),
                ownPkg = own, allowedPackages = emptySet(),
            ),
        )
    }

    @Test
    fun allowedAndSafetyAppsAreChargeExempt() {
        // 2027-01-01: an allowed class app drained the pool while
        // time remained. Allowed means free in every state.
        val allowed = setOf("com.example.class5")
        assertEquals(true, GuardPolicy.isChargeExempt("com.example.class5", allowed))
        assertEquals(true, GuardPolicy.isChargeExempt("com.android.dialer", emptySet()))
        assertEquals(true, GuardPolicy.isChargeExempt("com.samsung.android.spay", emptySet()))
        assertEquals(false, GuardPolicy.isChargeExempt("com.example.game", allowed))
    }

    @Test
    fun allowedAppInPipIsNeverCharged() {
        // An allowed app playing in PiP over this app stays free:
        // metering keeps the (exempt) foreground, not the PiP pkg.
        assertEquals(
            own,
            GuardPolicy.pictureInPictureMeterPackage(
                foregroundPkg = own,
                pipPackages = listOf("com.example.class5"),
                ownPkg = own,
                allowedPackages = setOf("com.example.class5"),
            ),
        )
        // A restricted PiP over a safety foreground (call) still drains.
        assertEquals(
            "com.google.android.youtube",
            GuardPolicy.pictureInPictureMeterPackage(
                foregroundPkg = "com.android.dialer",
                pipPackages = listOf("com.google.android.youtube"),
                ownPkg = own, allowedPackages = emptySet(),
            ),
        )
    }

    @Test
    fun phoneCompanionScreensAllowedWhileLocked() {
        // 2027-01-02: 전화·문자 본체는 열리는데 연락처·통화 설정
        // 보조 화면으로 넘어가면 재잠금됐다.
        for (pkg in listOf(
            "com.samsung.android.app.telephonyui",
            "com.samsung.android.app.contacts",
            "com.android.contacts",
            "com.google.android.contacts",
        )) {
            val d = GuardPolicy.onForeground(
                pkg = pkg, ownPkg = own, locked = true,
                allowedPackages = emptySet(),
                expiredPackages = emptySet(),
                recentEscapeAtMs = emptyList(), nowMs = 1_000L,
            )
            assertEquals(pkg, GuardAction.ALLOW, d.action)
            assertEquals(true, GuardPolicy.isChargeExempt(pkg, emptySet()))
        }
    }

    @Test
    fun transientSurfacesAreChargeExemptButNotSafety() {
        // Shade/chooser/picker: never charged, but not blanket
        // safety packages (deferral is LockGuardService's job).
        assertEquals(true, GuardPolicy.isTransientPackage("com.android.systemui"))
        assertEquals(
            true,
            GuardPolicy.isChargeExempt("com.android.systemui", emptySet()),
        )
        assertEquals(false, GuardPolicy.isSafetyPackage("com.android.systemui"))
        assertEquals(false, GuardPolicy.isTransientPackage("com.example.game"))
    }
}
