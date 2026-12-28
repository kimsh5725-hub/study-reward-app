package com.kimsh5725.studyreward.domain

/**
 * Parent 기록 tab top filters (#206, confirmed 2026-12-25):
 * 전체 / 풀이 / 보너스·감점 / 앱·시간 사용. Pure classification so
 * the timeline and its tests share one rule; policy-change rows
 * (지급·정책) belong to 보너스·감점 beside bonus/penalty entries.
 */
enum class RecordFilter(val label: String) {
    ALL("전체"),
    QUIZ("학습·풀이"),
    BONUS_PENALTY("보너스·감점"),
    USAGE("앱·시간 사용"),
    LOCATION("위치"),
}

object RecordFilters {

    fun matches(entry: RewardEntry, filter: RecordFilter): Boolean =
        when (filter) {
            RecordFilter.ALL -> true
            // 학습·풀이 (2026-12-28 사용자 지시): 문제풀이와
            // 공부하기 레슨 완료 보상(lesson-*)을 함께 보여준다.
            RecordFilter.QUIZ -> entry.totalQuestions > 0 ||
                entry.sessionId.startsWith("lesson-")
            RecordFilter.BONUS_PENALTY ->
                entry.sessionId.startsWith("bonus-") ||
                    entry.kind == RewardEntryKind.PENALTY ||
                    // Manual grants/adjustments carry no quiz and no
                    // bonus- prefix; keep them out of 전체-only limbo.
                    (entry.totalQuestions == 0 &&
                        entry.kind != RewardEntryKind.SPEND &&
                        !entry.sessionId.startsWith("settle-") &&
                        !entry.sessionId.startsWith("lesson-"))
            RecordFilter.USAGE ->
                entry.kind == RewardEntryKind.SPEND ||
                    entry.sessionId.startsWith("settle-")
            // 입출입 기록은 원장 행이 아니라 위치 이벤트라
            // 기록 탭이 따로 그린다 (2026-12-26).
            RecordFilter.LOCATION -> false
        }

    /** Policy-change rows show under 전체 and 보너스·감점 only. */
    fun policyRowVisible(filter: RecordFilter): Boolean =
        filter == RecordFilter.ALL || filter == RecordFilter.BONUS_PENALTY

    /**
     * Cap note (#206): a quiz credit trimmed by a cap (하루 최대
     * 보상 or 1회 최대) says so instead of looking like a short
     * payment. The entry does not record which cap trimmed it, so
     * the wording stays generic. Null when nothing was trimmed.
     */
    fun capTrimNote(entry: RewardEntry): String? =
        if (entry.kind == RewardEntryKind.CREDIT &&
            entry.totalQuestions > 0 &&
            entry.computedMinutes > entry.creditedMinutes
        ) {
            "상한에 걸려 ${entry.computedMinutes}분 중 " +
                "${entry.creditedMinutes}분만 지급"
        } else {
            null
        }
}
