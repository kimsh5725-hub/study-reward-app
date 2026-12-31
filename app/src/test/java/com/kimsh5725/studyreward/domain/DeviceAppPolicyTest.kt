package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceAppPolicyTest {

    @Test
    fun `allowed list is pruned to apps installed on that device`() {
        val policy = DeviceAppPolicy(
            installedApps = listOf(
                InstalledApp("카메라", "com.example.camera"),
                InstalledApp("전화", "com.example.phone"),
            ),
            allowedPackages = setOf("com.example.camera", "com.example.removed"),
        )
        assertEquals(setOf("com.example.camera"), policy.prunedToInstalled().allowedPackages)
    }

    @Test
    fun `empty installed list keeps policy until device publishes`() {
        val policy = DeviceAppPolicy(allowedPackages = setOf("com.example.camera"))
        assertEquals(policy, policy.prunedToInstalled())
    }

    @Test
    fun `toggling allowed stamps policy time`() {
        val policy = DeviceAppPolicy().withAllowed("com.example.camera", true, nowMs = 123L)
        assertEquals(setOf("com.example.camera"), policy.allowedPackages)
        assertEquals(123L, policy.policyUpdatedAtMs)
        val off = policy.withAllowed("com.example.camera", false, nowMs = 456L)
        assertTrue(off.allowedPackages.isEmpty())
        assertEquals(456L, off.policyUpdatedAtMs)
    }

    @Test
    fun `installed list excludes own app and duplicates`() {
        val apps = DeviceAppPolicy.normalizeInstalled(
            listOf(
                InstalledApp("다풀고", "com.kimsh5725.studyreward"),
                InstalledApp("카메라", "com.example.camera"),
                InstalledApp("카메라2", "com.example.camera"),
                InstalledApp("", "com.example.phone"),
            ),
            ownPackage = "com.kimsh5725.studyreward",
        )
        assertEquals(
            listOf("com.example.phone", "com.example.camera"),
            apps.map { it.packageName },
        )
    }

    @Test
    fun `default app packages cover phone messages and samsung pay`() {
        // 2026-12-30: launcher-only list hid these from allowed-app
        // search; the child merges installed ones from this list.
        val pkgs = DeviceAppPolicy.DEFAULT_APP_PACKAGES
        assertTrue("com.samsung.android.dialer" in pkgs)
        assertTrue("com.samsung.android.messaging" in pkgs)
        assertTrue("com.samsung.android.spay" in pkgs)
        assertEquals(pkgs.size, pkgs.distinct().size)
    }

    private val searchApps = listOf(
        InstalledApp("카카오톡", "com.kakao.talk"),
        InstalledApp("카카오맵", "net.daum.android.map"),
        InstalledApp("YouTube Kids", "com.google.android.apps.youtube.kids"),
        InstalledApp("카메라", "com.example.camera"),
    )

    @Test
    fun `default apps in list keep default order and skip missing`() {
        val apps = listOf(
            InstalledApp("Samsung Wallet", "com.samsung.android.spay"),
            InstalledApp("카카오톡", "com.kakao.talk"),
            InstalledApp("전화", "com.samsung.android.dialer"),
        )
        assertEquals(
            listOf(
                "com.samsung.android.dialer",
                "com.samsung.android.spay",
            ),
            DeviceAppPolicy.defaultAppsIn(apps).map { it.packageName },
        )
    }

    @Test
    fun `search finds samsung pay by korean alias`() {
        // 2026-12-31: an English "Samsung Wallet" label did not
        // match a 삼성페이 search, so the parent could not allow it.
        val apps = listOf(
            InstalledApp("Samsung Wallet", "com.samsung.android.spay"),
            InstalledApp("Phone", "com.samsung.android.dialer"),
        )
        assertEquals(
            listOf("com.samsung.android.spay"),
            DeviceAppPolicy.searchInstalled(apps, emptySet(), "삼성페이")
                .matches.map { it.packageName },
        )
        assertEquals(
            listOf("com.samsung.android.spay"),
            DeviceAppPolicy.searchInstalled(apps, emptySet(), "삼성월렛")
                .matches.map { it.packageName },
        )
        assertEquals(
            listOf("com.samsung.android.dialer"),
            DeviceAppPolicy.searchInstalled(apps, emptySet(), "전화")
                .matches.map { it.packageName },
        )
    }

    @Test
    fun `search ignores spaces and case in label and package`() {
        val spaced = DeviceAppPolicy.searchInstalled(
            searchApps, emptySet(), "카카오 톡",
        )
        assertEquals(
            listOf("com.kakao.talk"), spaced.matches.map { it.packageName },
        )
        val english = DeviceAppPolicy.searchInstalled(
            searchApps, emptySet(), "youtube kids",
        )
        assertEquals(
            listOf("com.google.android.apps.youtube.kids"),
            english.matches.map { it.packageName },
        )
        val byPackage = DeviceAppPolicy.searchInstalled(
            searchApps, emptySet(), "kakao.talk",
        )
        assertEquals(
            listOf("com.kakao.talk"), byPackage.matches.map { it.packageName },
        )
    }

    @Test
    fun `search matches choseong and mixed queries`() {
        val choseong = DeviceAppPolicy.searchInstalled(
            searchApps, emptySet(), "ㅋㅋㅇㅌ",
        )
        assertEquals(
            listOf("com.kakao.talk"), choseong.matches.map { it.packageName },
        )
        val mixed = DeviceAppPolicy.searchInstalled(
            searchApps, emptySet(), "카ㅋ",
        )
        assertTrue(
            mixed.matches.any { it.packageName == "com.kakao.talk" },
        )
    }

    @Test
    fun `search ranks label prefix first and reports cap and allowed`() {
        val many = (1..25).map {
            InstalledApp("게임$it", "com.example.game$it")
        } + InstalledApp("게임", "com.example.game")
        val capped = DeviceAppPolicy.searchInstalled(many, emptySet(), "게임")
        assertEquals(20, capped.matches.size)
        assertEquals(26, capped.totalMatches)
        assertEquals("com.example.game", capped.matches.first().packageName)

        val allowedOnly = DeviceAppPolicy.searchInstalled(
            searchApps, setOf("com.kakao.talk"), "카카오톡",
        )
        assertTrue(allowedOnly.matches.isEmpty())
        assertEquals(1, allowedOnly.alreadyAllowedMatches)

        val blank = DeviceAppPolicy.searchInstalled(searchApps, emptySet(), "  ")
        assertTrue(blank.matches.isEmpty())
        assertEquals(0, blank.totalMatches)
    }
}
