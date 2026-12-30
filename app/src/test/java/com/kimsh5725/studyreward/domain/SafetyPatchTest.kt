package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyPatchTest {

    @Test
    fun safetyPackagesStayAllowedWhileLocked() {
        for (pkg in listOf(
            "com.samsung.android.dialer",
            "com.samsung.android.messaging",
            "com.android.packageinstaller",
            "com.android.vending",
            "com.android.emergency",
        )) {
            val decision = GuardPolicy.onForeground(
                pkg = pkg,
                ownPkg = "com.kimsh5725.studyreward",
                locked = true,
                allowedPackages = emptySet(),
                expiredPackages = emptySet(),
                recentEscapeAtMs = emptyList(),
                nowMs = 1_000L,
            )
            assertEquals(pkg, GuardAction.ALLOW, decision.action)
        }
        assertFalse(GuardPolicy.isSafetyPackage("com.example.game"))
    }

    @Test
    fun uploadBackoffDoublesAndCaps() {
        assertEquals(0L, UploadBackoff.delayMs(0))
        assertEquals(30_000L, UploadBackoff.delayMs(1))
        assertEquals(60_000L, UploadBackoff.delayMs(2))
        assertEquals(120_000L, UploadBackoff.delayMs(3))
        assertEquals(UploadBackoff.MAX_MS, UploadBackoff.delayMs(20))
        assertTrue(UploadBackoff.nextAllowedAtMs(1_000L, 1) > 1_000L)
    }
}
