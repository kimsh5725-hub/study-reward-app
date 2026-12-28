package com.kimsh5725.studyreward.domain

/**
 * Spouse (co-parent) invite share text (2026-12-29).
 *
 * The joining parent has no app yet, so the invite must carry the
 * APK download link plus the join steps, not just a code: the P-
 * code is minted on the joining device (ParentJoinCode) and only
 * lives 10 minutes, so it cannot be sent ahead by the inviter.
 *
 * The link is the fixed GitHub Releases "latest" page of the
 * public repo. It always redirects to the newest release, where
 * the signed APK asset (study-reward-v<version>+<code>.apk) is
 * tapped to download. A direct .../releases/latest/download/<file>
 * link cannot be fixed because the asset name carries the
 * version; that would need release.yml to also upload a
 * fixed-name copy, which is a separate workflow change.
 */
object InviteShare {

    const val APK_URL =
        "https://github.com/kimsh5725-hub/study-reward-app/releases/latest"

    const val SUBJECT = "다풀고 배우자 초대"

    fun message(): String =
        """
        다풀고 앱에 초대해요. 아래 순서대로 해 주세요.

        1) 링크를 열고 .apk 파일(study-reward-로 시작해요)을 눌러 설치해 주세요. '이 앱의 설치 허용'을 물으면 허용해 주세요.
        $APK_URL

        2) 앱을 열고 '부모에요'를 고른 뒤 부모 Google 로그인을 해 주세요.

        3) 아빠에요/엄마에요와 내 PIN을 정하고, 아래쪽 '이미 가족이 있어요'에서 '가족에 가입 요청하기 (배우자)'를 눌러 주세요. 새 가족은 만들지 마세요.

        4) 화면에 뜬 P-로 시작하는 코드를 저에게 보내 주세요. 코드는 10분만 유효하니 바로 보내 주세요. 만료되면 '새 코드 받기'를 눌러 새 코드를 보내 주세요.

        5) 제가 승인했다고 하면 같은 화면에서 '승인 확인'을 눌러 주세요. 그러면 같은 가족으로 연결돼요.
        """.trimIndent()
}
