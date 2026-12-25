package com.kimsh5725.studyreward.domain

/**
 * Parent 기록 tab top filters (#206, confirmed 2026-12-25):
 * 전체 / 풀이 / 보너스·감점 / 앱·시간 사용. Pure classification so
 * the timeline and its tests share one rule; policy-change rows
 * (지급·정책) belong to 보너스·감점 beside bonus/penalty entries.
 */
enum class RecordFilter(val label: String) {
    ALL("전체"),
    QUIZ("풀이"),
    BONUS_PENALTY("보너스·감점"),
    USAGE("앱·시간 사용"),
}

object RecordFilters {

    fun matches(entry: RewardEntry, filter: RecordFilter): Boolean =
        when (filter) {
            RecordFilter.ALL -> true
            RecordFilter.QUIZ -> entry.totalQuestions > 0
            RecordFilter.BONUS_PENALTY ->
                entry.sessionId.startsWith("bonus-") ||
                    entry.kind == RewardEntryKind.PENALTY
            RecordFilter.USAGE ->
                entry.kind == RewardEntryKind.SPEND ||
                    entry.sessionId.startsWith("settle-")
        }

    /** Policy-change rows show under 전체 and 보너스·감점 only. */
    fun policyRowVisible(filter: RecordFilter): Boolean =
        filter == RecordFilter.ALL || filter == RecordFilter.BONUS_PENALTY

    /**
     * Daily-cap note (#206): a quiz credit trimmed by the 하루 최대
     * 보상 cap says so instead of looking like a short payment.
     * Null when nothing was trimmed.
     */
    fun capTrimNote(entry: RewardEntry): String? =
        if (entry.kind == RewardEntryKind.CREDIT &&
            entry.totalQuestions > 0 &&
            entry.computedMinutes > entry.creditedMinutes
        ) {
            "하루 최대 보상에 걸려 ${entry.computedMinutes}분 중 " +
                "${entry.creditedMinutes}분만 지급"
        } else {
            null
        }
}
