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
    fun `default allowed is only phone messages samsung pay`() {
        // 2026-12-31 user correction: 기본 허용은 전화·메시지·
        // 삼성페이만 미리 등록, 나머지 기본앱 목록은 안 보여준다.
        val apps = listOf(
            InstalledApp("월렛", "com.samsung.android.spay"),
            InstalledApp("삼성 패스", "com.samsung.android.samsungpass"),
            InstalledApp("카메라", "com.sec.android.app.camera"),
            InstalledApp("갤러리", "com.sec.android.gallery3d"),
            InstalledApp("메시지", "com.samsung.android.messaging"),
            InstalledApp("전화", "com.samsung.android.dialer"),
            InstalledApp("Class5", "com.example.class5"),
        )
        val defaults = DeviceAppPolicy.defaultAllowedAppsIn(apps)
        assertEquals(
            listOf("전화", "메시지", "삼성페이"),
            defaults.map { it.label },
        )
        assertEquals(
            listOf(
                "com.samsung.android.dialer",
                "com.samsung.android.messaging",
                "com.samsung.android.spay",
            ),
            defaults.map { it.packageName },
        )
        // 미리 등록: 허용 집합에 셋이 들어가고, 다시 불러도 그대로다.
        val allowed = mutableSetOf("com.example.class5")
        assertTrue(DeviceAppPolicy.seedDefaultAllowed(apps, allowed))
        assertEquals(
            setOf(
                "com.example.class5",
                "com.samsung.android.dialer",
                "com.samsung.android.messaging",
                "com.samsung.android.spay",
            ),
            allowed,
        )
        assertTrue(!DeviceAppPolicy.seedDefaultAllowed(apps, allowed))
        // 표시 행: 기본 허용 먼저, 직접 고른 앱 다음. 카메라·
        // 삼성패스는 허용에 없으면 안 뜨고, 있어도 기본 행과
        // 겹치지 않는다.
        assertEquals(
            listOf("전화", "메시지", "삼성페이", "Class5"),
            DeviceAppPolicy.allowedDisplayApps(apps, allowed)
                .map { it.label },
        )
        assertTrue(
            DeviceAppPolicy.isDefaultAllowedPackage(
                "com.samsung.android.spayfw",
            ),
        )
        assertTrue(
            !DeviceAppPolicy.isDefaultAllowedPackage(
                "com.sec.android.app.camera",
            ),
        )
        // 검색해도 기본 허용은 추가 후보가 아니다 (이미 등록됨).
        val result = DeviceAppPolicy.searchInstalled(
            apps, allowed, "전화",
        )
        assertEquals(emptyList<String>(), result.matches.map {
            it.packageName
        })
        assertTrue(result.alreadyAllowedMatches > 0)
    }

    @Test
    fun `default seed re-evaluates when app list arrives late`() {
        // 2026-12-31 Gemini review: seeding once on a partial
        // first list would leave allowed missing entries that
        // the display rows already show. Seeding is idempotent,
        // so every render re-evaluates it.
        val allowed = mutableSetOf<String>()
        assertTrue(
            !DeviceAppPolicy.seedDefaultAllowed(emptyList(), allowed),
        )
        val partial = listOf(
            InstalledApp("전화", "com.samsung.android.dialer"),
        )
        assertTrue(DeviceAppPolicy.seedDefaultAllowed(partial, allowed))
        val full = partial + listOf(
            InstalledApp("메시지", "com.samsung.android.messaging"),
            InstalledApp("월렛", "com.samsung.android.spay"),
        )
        assertTrue(DeviceAppPolicy.seedDefaultAllowed(full, allowed))
        assertEquals(
            setOf(
                "com.samsung.android.dialer",
                "com.samsung.android.messaging",
                "com.samsung.android.spay",
            ),
            allowed,
        )
        assertTrue(!DeviceAppPolicy.seedDefaultAllowed(full, allowed))
    }

    @Test
    fun `secondary default candidates pass lock via safety set`() {
        // 대표 패키지만 시드·표시되고 보조 후보(구글 전화·
        // 메시지)는 검색 후보에서 숨지만, GuardPolicy SAFETY에
        // 후보 전체가 들어 있어 잠금에서는 항상 통과한다.
        for (pkg in listOf(
            "com.google.android.dialer",
            "com.android.dialer",
            "com.google.android.apps.messaging",
            "com.android.mms",
            "com.samsung.android.spayfw",
        )) {
            assertTrue(DeviceAppPolicy.isDefaultAllowedPackage(pkg))
            assertTrue(GuardPolicy.isSafetyPackage(pkg))
        }
    }

    @Test
    fun `search finds samsung pay by korean alias`() {
        // 2026-12-31: an English "Samsung Wallet" label did not
        // match a 삼성페이 search. Since the 기본 허용 correction
        // the same day, 전화·삼성페이 are pre-registered, so an
        // alias search reports them as already allowed instead of
        // offering them as add candidates. Non-default default
        // apps (카메라) are still found by alias and addable.
        val apps = listOf(
            InstalledApp("Samsung Wallet", "com.samsung.android.spay"),
            InstalledApp("Phone", "com.samsung.android.dialer"),
            InstalledApp("Camera", "com.sec.android.app.camera"),
        )
        for (query in listOf("삼성페이", "삼성월렛", "전화")) {
            val result = DeviceAppPolicy.searchInstalled(
                apps, emptySet(), query,
            )
            assertTrue(result.matches.isEmpty())
            assertEquals(1, result.alreadyAllowedMatches)
        }
        assertEquals(
            listOf("com.sec.android.app.camera"),
            DeviceAppPolicy.searchInstalled(apps, emptySet(), "카메라")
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

    @Test
    fun `remote child home picks device with most usage today`() {
        val phone = DeviceAppPolicy(
            walletChildId = "child-1", walletDayKey = "2026-12-31",
            childHomeUsedTodaySec = 372 * 60,
            childHomeUpdatedAtMs = 1_000L,
        )
        val tablet = DeviceAppPolicy(
            walletChildId = "child-1", walletDayKey = "2026-12-31",
            childHomeUsedTodaySec = 332 * 60,
            childHomeUpdatedAtMs = 2_000L,
        )
        val staleDay = phone.copy(
            walletDayKey = "2026-12-30",
            childHomeUsedTodaySec = 999 * 60,
            childHomeUpdatedAtMs = 3_000L,
        )
        assertEquals(
            phone,
            DeviceAppPolicy.selectRemoteChildHome(
                listOf(tablet, staleDay, phone), "child-1", "2026-12-31",
            ),
        )
    }

    @Test
    fun `lock switch applies only when newer than applied`() {
        val policy = DeviceAppPolicy(
            lockEnabled = false, lockEnabledUpdatedAtMs = 5_000L,
        )
        assertEquals(false, policy.lockEnabledToApply(4_000L))
        assertEquals(null, policy.lockEnabledToApply(5_000L))
        assertEquals(null, policy.lockEnabledToApply(6_000L))
        // Absent field (old doc) never flips the lock.
        assertEquals(null, DeviceAppPolicy().lockEnabledToApply(0L))
    }

    @Test
    fun `safety packages survive pruning when installed list misses them`() {
        // 2027-01-02: 삼성페이가 설치목록에서 빠지면 허용목록에서도
        // 지워져 잠금화면 아이콘이 사라졌다.
        val policy = DeviceAppPolicy(
            installedApps = listOf(
                InstalledApp("카메라", "com.example.camera"),
            ),
            allowedPackages = setOf(
                "com.example.camera",
                "com.samsung.android.spay",
                "com.example.removed",
            ),
        )
        assertEquals(
            setOf("com.example.camera", "com.samsung.android.spay"),
            policy.prunedToInstalled().allowedPackages,
        )
    }

    @Test
    fun `default allowed candidates survive installed cap`() {
        val many = (1..400).map {
            InstalledApp("앱$it", "com.example.app$it")
        } + InstalledApp("월렛", "com.samsung.android.spay")
        val normalized = DeviceAppPolicy.normalizeInstalled(
            many, ownPackage = "com.kimsh5725.studyreward",
        )
        assertTrue(
            normalized.any {
                it.packageName == "com.samsung.android.spay"
            },
        )
    }
}
