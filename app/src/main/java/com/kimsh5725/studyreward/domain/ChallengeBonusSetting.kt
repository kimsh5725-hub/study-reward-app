package com.kimsh5725.studyreward.domain

/**
 * 도전문제 보너스 시간 설정의 상태 로직 (2026-12-27, 문항 → 보상 탭 이동).
 *
 * 상훈 님 요청: "문항 설정에 도전문제 보너스 시간이 있는데 이거 보상 설정으로
 * 옮겨줘. 문항에서 도전 문제를 켤 때만 보상 탭에서 도전 보상 설정하도록 해줘
 * (비활성화되도록 하고 활성화하려면 ...)".
 *
 * 도전 문제 사용 스위치는 문항 탭에 그대로 있고(같은 자녀의 `challenge_enabled`),
 * 보상 탭의 보너스 시간 입력·조절은 그 값이 OFF면 비활성화되며
 * "도전문제를 켜야 적용됩니다" 안내를 보여 준다. 도전 문제가 꺼져 있으면
 * 보너스 시간은 실제 지급에도 쓰이지 않는다(0분).
 */
object ChallengeBonusSetting {
    const val DISABLED_HINT = "도전문제를 켜야 적용됩니다"
    const val ENABLED_HINT = "도전 문제를 맞히면 이 시간만큼 보너스가 붙어요."
    const val VALUE_OFF_LABEL = "꺼짐"

    /** 보상 탭의 보너스 시간 입력/조절을 켤 수 있는가. */
    fun isInputEnabled(challengeEnabled: Boolean): Boolean = challengeEnabled

    /** 입력 아래에 보여 줄 안내 문구. */
    fun hintText(challengeEnabled: Boolean): String =
        if (challengeEnabled) ENABLED_HINT else DISABLED_HINT

    /** 실제 지급에 쓰이는 보너스 분. 도전 문제가 꺼져 있으면 0. */
    fun effectiveBonusMinutes(challengeEnabled: Boolean, bonusMinutes: Int): Int =
        if (challengeEnabled) bonusMinutes.coerceAtLeast(0) else 0

    /** 행에 보여 줄 값 표시. 꺼져 있으면 "꺼짐 ›", 켜져 있으면 "30분 ›". */
    fun valueLabel(
        challengeEnabled: Boolean,
        bonusMinutes: Int,
        suffix: String = "분",
    ): String = if (challengeEnabled) "${bonusMinutes.coerceAtLeast(0)}$suffix ›" else "$VALUE_OFF_LABEL ›"

    /**
     * 도전 문제가 켜져 있을 때만 보너스 시간(> 0)을 필수로 검증한다.
     * 꺼져 있으면 입력이 비활성화된 상태이므로 값이 비어도 오류로 보지 않는다.
     */
    fun validationMessage(challengeEnabled: Boolean, bonusText: String): String? {
        if (!challengeEnabled) return null
        val minutes = bonusText.trim().toIntOrNull()
        return if (minutes == null || minutes <= 0) {
            "도전 문제를 켰으면 도전 성공 보너스 시간을 0보다 크게 입력해야 해요."
        } else {
            null
        }
    }
}
