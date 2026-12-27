package com.kimsh5725.studyreward.domain

/**
 * 공부 보너스 설정 (2026-12-27 상훈 지시).
 *
 * 부모모드 보상설정의 시간 보상·용돈 보상 양쪽에 "공부 보너스" 항목을
 * 두고, 아래 두 가지를 각각 따로 정한다.
 *
 *  1. 공부 완료 보상 — 공부하기 레슨을 끝까지 마쳤을 때. 중간에 나가면
 *     없고, 같은 레슨은 최초 완료 때만 지급한다(중복 지급 방지는
 *     레슨 플레이어가 완료 기록으로 막고, 여기서는 금액만 정한다).
 *  2. 공부 문제 보상 — 문제 풀이 한 번을 제출할 때 기본 보상
 *     (점수 비례/최소 점수/구간별)에 더해지는 보너스. 반복 풀이로
 *     무한히 쌓이지 않도록 1회·하루 상한 안에서 지급한다
 *     ([ParentRewardSettings.breakdown]·[AllowanceSettings.accruedWon]).
 *
 * 기본값은 전부 0이라 부모가 정하기 전에는 기존 보상과 똑같이 동작한다.
 * 용돈 쪽 금액은 용돈 적립이 켜져 있을 때만 지급된다(스페셜 추가
 * 용돈과 같은 규칙).
 */
data class StudyBonusSettings(
    /** 공부 완료 보상 · 시간(분). */
    val completionMinutes: Int = 0,
    /** 공부 문제 보상 · 시간(분). */
    val problemMinutes: Int = 0,
    /** 공부 완료 보상 · 용돈(원). */
    val completionWon: Int = 0,
    /** 공부 문제 보상 · 용돈(원). */
    val problemWon: Int = 0,
) {
    init {
        require(completionMinutes >= 0) { "completionMinutes must be >= 0" }
        require(problemMinutes >= 0) { "problemMinutes must be >= 0" }
        require(completionWon >= 0) { "completionWon must be >= 0" }
        require(problemWon >= 0) { "problemWon must be >= 0" }
    }

    /** 공부 완료 때 실제로 지급할 금액. 최초 완료가 아니면 0. */
    data class CompletionReward(val minutes: Int, val won: Int)

    /**
     * 레슨 완료 보상 금액. [firstCompletion]이 false(이미 완료한 레슨
     * 재시청)면 시간·용돈 모두 0이고, 용돈은 [allowanceEnabled]일
     * 때만 붙는다.
     */
    fun completionReward(
        firstCompletion: Boolean,
        allowanceEnabled: Boolean,
    ): CompletionReward =
        if (!firstCompletion) {
            CompletionReward(0, 0)
        } else {
            CompletionReward(
                minutes = completionMinutes,
                won = if (allowanceEnabled) completionWon else 0,
            )
        }

    /** 설정된 공부 보너스가 하나라도 있는지. */
    val isConfigured: Boolean
        get() = completionMinutes > 0 || problemMinutes > 0 ||
            completionWon > 0 || problemWon > 0
}
