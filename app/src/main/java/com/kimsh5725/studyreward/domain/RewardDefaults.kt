package com.kimsh5725.studyreward.domain

/**
 * Required reward values ship pre-filled (user direction
 * 2026-12-27: 자녀를 새로 만들면 필수값이 비어 있다고 나오니 기본값을
 * 다 넣어줘). A blank saved value reads as the default everywhere —
 * settings inputs, validation, the published child policy and the
 * scoring settings — so a child created before this change (or one
 * whose values were never saved) shows and earns with the defaults
 * instead of a 필수값 경고 and 0분. Caps stay blank on purpose:
 * blank means "제한 없음", which is already a valid choice, and the
 * allowance switch stays OFF — only its value is pre-filled.
 */
object RewardDefaults {

    /** Raw-string defaults keyed by the prefs/policy key names. */
    val VALUES: Map<String, String> = mapOf(
        "minutes_per_point" to "0.5",
        "threshold_score" to "70",
        "threshold_minutes" to "30",
        "score_bands" to "90:60,70:30",
        "allowance_won_per_point" to "10",
    )

    /** [saved] if present and non-blank, else the default for [key]. */
    fun withDefault(key: String, saved: String?): String =
        saved?.takeIf { it.isNotBlank() } ?: VALUES[key] ?: saved.orEmpty()
}
