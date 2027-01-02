package com.kimsh5725.studyreward.domain

/**
 * Required-value validation for the parent reward settings (#184).
 *
 * The save button used to persist every raw string unchecked, so a
 * threshold mode with 기준 점수 80 and no 기준 도달 시 분 saved fine
 * and then silently paid 0. Each option now names its required
 * values; optional caps stay optional (blank = no limit) but must
 * be positive when filled. Pure and unit-tested; the UI maps
 * [RewardSettingError.field] back to the input/tab to highlight.
 */
data class RewardSettingsInput(
    val mode: RewardCalculator.RewardMode,
    val minutesPerPoint: String = "",
    val thresholdScore: String = "",
    val thresholdMinutes: String = "",
    val scoreBands: String = "",
    val capMinutesPerAttempt: String = "",
    val capMinutesPerDay: String = "",
    val allowanceEnabled: Boolean = false,
    val allowanceWonPerPoint: String = "",
    val allowanceCapPerAttempt: String = "",
    val challengeEnabled: Boolean = false,
    val challengeBonusMinutes: String = "",
    val questionsPerRun: String = "",
    val perfectBonusEnabled: Boolean = false,
    val perfectBonusMinutes: String = "",
    val perfectBonusWon: String = "",
    val studyCompletionMinutes: String = "",
    val studyProblemMinutes: String = "",
    val studyCompletionWon: String = "",
    val studyProblemWon: String = "",
)

data class RewardSettingError(val field: String, val message: String)

object RewardSettingsValidation {

    /** Field keys the UI uses to focus/switch to the offending input. */
    object Field {
        const val MINUTES_PER_POINT = "minutesPerPoint"
        const val THRESHOLD_SCORE = "thresholdScore"
        const val THRESHOLD_MINUTES = "thresholdMinutes"
        const val SCORE_BANDS = "scoreBands"
        const val CAP_MINUTES = "capMinutes"
        const val CAP_MINUTES_PER_DAY = "capMinutesPerDay"
        const val ALLOWANCE_WON_PER_POINT = "allowanceWonPerPoint"
        const val ALLOWANCE_CAP = "allowanceCap"
        const val CHALLENGE_BONUS = "challengeBonus"
        const val QUESTIONS_PER_RUN = "questionsPerRun"
        const val PERFECT_BONUS = "perfectBonus"
        const val STUDY_BONUS = "studyBonus"
        const val CARRY_RATIO = "carryRatio"
        const val CARRY_MIN_SCORE = "carryMinScore"
    }

    fun validate(input: RewardSettingsInput): List<RewardSettingError> {
        val errors = mutableListOf<RewardSettingError>()
        when (input.mode) {
            RewardCalculator.RewardMode.PER_POINT -> {
                val value = input.minutesPerPoint.trim().toDoubleOrNull()
                if (value == null || value <= 0.0) {
                    errors += RewardSettingError(
                        Field.MINUTES_PER_POINT,
                        "① 점수 비례는 1점당 분을 0보다 크게 입력해야 해요.",
                    )
                }
            }
            RewardCalculator.RewardMode.THRESHOLD -> {
                val score = input.thresholdScore.trim().toIntOrNull()
                if (score == null || score !in 1..100) {
                    errors += RewardSettingError(
                        Field.THRESHOLD_SCORE,
                        "② 최소 점수는 기준 점수를 1~100으로 입력해야 해요.",
                    )
                }
                val minutes = input.thresholdMinutes.trim().toIntOrNull()
                if (minutes == null || minutes <= 0) {
                    errors += RewardSettingError(
                        Field.THRESHOLD_MINUTES,
                        "② 최소 점수는 기준 도달 시 분을 0보다 크게 입력해야 해요.",
                    )
                }
            }
            RewardCalculator.RewardMode.SCORE_BANDS -> {
                validateBands(input.scoreBands)?.let { errors += it }
            }
        }
        // Optional per-attempt cap: blank = unlimited.
        val cap = input.capMinutesPerAttempt.trim()
        if (cap.isNotEmpty() && (cap.toIntOrNull() ?: 0) <= 0) {
            errors += RewardSettingError(
                Field.CAP_MINUTES,
                "1회 최대 분은 비우거나 0보다 크게 입력해 주세요.",
            )
        }
        // Optional daily cap: blank = unlimited (same rule).
        val dailyCap = input.capMinutesPerDay.trim()
        if (dailyCap.isNotEmpty() && (dailyCap.toIntOrNull() ?: 0) <= 0) {
            errors += RewardSettingError(
                Field.CAP_MINUTES_PER_DAY,
                "하루 최대 보상 분은 비우거나 0보다 크게 입력해 주세요.",
            )
        }
        if (input.allowanceEnabled) {
            val won = input.allowanceWonPerPoint.trim().toIntOrNull()
            if (won == null || won <= 0) {
                errors += RewardSettingError(
                    Field.ALLOWANCE_WON_PER_POINT,
                    "용돈 적립을 켰으면 용돈 1점당 원을 0보다 크게 입력해야 해요.",
                )
            }
        }
        val allowanceCap = input.allowanceCapPerAttempt.trim()
        if (allowanceCap.isNotEmpty() &&
            (allowanceCap.toIntOrNull() ?: 0) <= 0
        ) {
            errors += RewardSettingError(
                Field.ALLOWANCE_CAP,
                "용돈 1회 최대 원은 비우거나 0보다 크게 입력해 주세요.",
            )
        }
        if (input.challengeEnabled) {
            val bonus = input.challengeBonusMinutes.trim().toIntOrNull()
            if (bonus == null || bonus <= 0) {
                errors += RewardSettingError(
                    Field.CHALLENGE_BONUS,
                    "도전 문제를 켰으면 도전 성공 보너스 시간을 0보다 크게 입력해야 해요.",
                )
            }
        }
        val questions = input.questionsPerRun.trim().toIntOrNull()
        if (questions == null || questions !in 1..30) {
            errors += RewardSettingError(
                Field.QUESTIONS_PER_RUN,
                "한 번에 풀 문제 수는 1~30개로 입력해 주세요.",
            )
        }
        if (input.perfectBonusEnabled) {
            val minutes = input.perfectBonusMinutes.trim().toIntOrNull() ?: 0
            val won = input.perfectBonusWon.trim().toIntOrNull() ?: 0
            if (minutes <= 0 && won <= 0) {
                errors += RewardSettingError(
                    Field.PERFECT_BONUS,
                    "100점 스페셜 보너스를 켰으면 추가 시간이나 추가 용돈 중 " +
                        "하나는 0보다 커야 해요.",
                )
            }
        }
        // 공부 보너스: 비우거나 0이면 꺼짐. 음수·숫자 아닌 값만 막는다.
        val studyBonusValues = listOf(
            input.studyCompletionMinutes, input.studyProblemMinutes,
            input.studyCompletionWon, input.studyProblemWon,
        )
        if (studyBonusValues.any {
                val text = it.trim()
                text.isNotEmpty() && (text.toIntOrNull() ?: -1) < 0
            }
        ) {
            errors += RewardSettingError(
                Field.STUDY_BONUS,
                "공부 보너스는 0 이상으로 입력해 주세요. " +
                    "0이면 그 보너스는 지급되지 않아요.",
            )
        }
        return errors
    }

    /**
     * Carryover (policy page) required values: ratio 0~100 while on;
     * the minimum-score condition stays optional (blank = off).
     */
    fun validateCarryover(
        enabled: Boolean,
        ratioPercent: String,
        minScorePercent: String,
    ): List<RewardSettingError> {
        if (!enabled) return emptyList()
        val errors = mutableListOf<RewardSettingError>()
        val ratio = ratioPercent.trim().toIntOrNull()
        if (ratio == null || ratio !in 0..100) {
            errors += RewardSettingError(
                Field.CARRY_RATIO,
                "내일로 넘어가는 시간을 켰으면 넘어가는 비율을 0~100으로 입력해야 해요.",
            )
        }
        val minScore = minScorePercent.trim()
        if (minScore.isNotEmpty()) {
            val value = minScore.toIntOrNull()
            if (value == null || value !in 1..100) {
                errors += RewardSettingError(
                    Field.CARRY_MIN_SCORE,
                    "내일로 넘어가는 시간의 최소 점수 조건은 비우거나 1~100으로 입력해 주세요.",
                )
            }
        }
        return errors
    }

    /** Strict band table: "90:60,70:30"; duplicates are ambiguous. */
    private fun validateBands(raw: String): RewardSettingError? {
        val text = raw.trim()
        if (text.isEmpty()) {
            return RewardSettingError(
                Field.SCORE_BANDS,
                "③ 구간별은 구간 표를 입력해야 해요. 예: 90:60,70:30",
            )
        }
        val seenScores = mutableSetOf<Int>()
        for (entry in text.split(",")) {
            val parts = entry.trim().split(":")
            val score = parts.getOrNull(0)?.trim()?.toIntOrNull()
            val minutes = parts.getOrNull(1)?.trim()?.toIntOrNull()
            if (parts.size != 2 || score == null || minutes == null ||
                score !in 0..100 || minutes <= 0
            ) {
                return RewardSettingError(
                    Field.SCORE_BANDS,
                    "구간 표 형식이 맞지 않아요. 점수 0~100, 분은 0보다 크게, " +
                        "예: 90:60,70:30",
                )
            }
            if (!seenScores.add(score)) {
                return RewardSettingError(
                    Field.SCORE_BANDS,
                    "구간 표에 같은 점수(${score}점)가 두 번 있어요. 하나로 합쳐 주세요.",
                )
            }
        }
        return null
    }
}