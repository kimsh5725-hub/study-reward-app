package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertTrue
import org.junit.Test

class InviteShareTest {

    @Test
    fun inviteCarriesFixedLatestReleaseLink() {
        // Fixed link: always the newest release page, never a
        // version-pinned tag or asset name that goes stale.
        assertTrue(
            InviteShare.APK_URL.endsWith("/releases/latest"),
        )
        assertTrue(InviteShare.message().contains(InviteShare.APK_URL))
    }

    @Test
    fun inviteExplainsInstallThenJoinCodeHandoff() {
        val message = InviteShare.message()
        // Install first, then the spouse join flow as it exists:
        // parent role, Google login, PIN, join request (not a new
        // family), P- code handed to the existing parent, and the
        // 10-minute code life from ParentJoinCode.TTL_MS.
        assertTrue(message.contains(".apk"))
        assertTrue(message.contains("부모에요"))
        assertTrue(message.contains("Google 로그인"))
        assertTrue(message.contains("가족에 가입 요청하기 (배우자)"))
        assertTrue(message.contains("새 가족은 만들지 마세요"))
        assertTrue(message.contains("P-"))
        assertTrue(message.contains("10분"))
        assertTrue(message.contains("승인 확인"))
    }
}
