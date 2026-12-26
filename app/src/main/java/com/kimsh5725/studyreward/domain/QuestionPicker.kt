package com.kimsh5725.studyreward.domain

import kotlin.random.Random

/**
 * 문항 설정 + #203 프롬프트 규칙을 반영한 출제 선정 (2026-12-27).
 *
 * 선정 순서(하드 조건 → 소프트 선호):
 * 1. 신고된 문항([QuestionPickerContext.excludedIds]) 제외.
 * 2. 부모가 체크한 단원([QuestionPickerContext.checkedUnits])만. 단원 체크는
 *    절대 기준이라 프롬프트가 언급한 단원이 체크 밖으로 확장되지 않는다.
 *    체크한 단원에 문항이 하나도 없으면 안전하게 전체 풀에서 고른다(폴백).
 * 3. 부모가 체크한 난이도만(비어 있으면 전체). 맞는 문항이 없으면 폴백.
 * 4. 프롬프트 규칙의 하드 조건(학년·학기·포함 단원·제외 단원)을 적용한다.
 *    조건에 맞는 문항이 없으면 포함 단원 → 학기 → 학년 순으로 풀어 주고,
 *    그 사실을 [QuestionPickResult.fallbackReasons]에 남긴다.
 * 5. 후보를 점수(난이도 가중치 × 유형 가중치 + 키워드 일치 보너스) 순으로,
 *    같은 점수면 최근 푼 문제를 뒤로 미루고(최신일수록 더 뒤) 무작위 셔플 순으로 정렬해 고른다.
 * 6. 후보가 요청 수보다 적으면 모자란 만큼 전체 풀에서 안전하게 보충한다.
 *
 * 선정 결과는 모두 문제팩에 고정된 문항 ID(예: `math-g2-1000-0001`, `math-g2-01-001`)를
 * 그대로 돌려준다. 앱이 실행 중에 새 문항을 만들지 않는다(새 문제팩은 배치 생성·검산 후 고정 ID로 올린다).
 */
data class QuestionPickerContext(
    /** 부모가 체크한 단원 키. 비어 있으면 전체 단원. */
    val checkedUnits: Set<String> = emptySet(),
    /** 부모가 체크한 난이도 태그(쉬움/보통/어려움). 비어 있으면 전체. */
    val difficultyTags: Set<String> = emptySet(),
    /** #203 프롬프트 해석 규칙. 비어 있으면 규칙 없음. */
    val rules: QuestionPromptRules = QuestionPromptRules(),
    /** 부모가 신고해 출제에서 뺄 문항 ID. */
    val excludedIds: Set<String> = emptySet(),
)

data class QuestionPickResult(
    val questions: List<Question>,
    /** 폴백(단원·난이도·프롬프트 조건 완화, 또는 후보 부족 보충)을 썼는지. */
    val usedFallback: Boolean,
    val fallbackReasons: List<String>,
    /** 프롬프트 규칙에 맞는(=폴백 없이 규칙을 만족한) 문항 수. 규칙이 비었으면 0. */
    val ruleMatchedCount: Int,
)

object QuestionPicker {

    fun pick(
        pool: List<Question>,
        count: Int,
        context: QuestionPickerContext = QuestionPickerContext(),
        recentIds: List<String> = emptyList(),
        random: Random = Random.Default,
    ): QuestionPickResult {
        if (pool.isEmpty() || count <= 0) {
            return QuestionPickResult(emptyList(), false, emptyList(), 0)
        }
        val reasons = mutableListOf<String>()

        // 1. 신고된 문항 제외. 전부 신고돼 있으면 예전처럼 전체 풀을 쓴다.
        val basePool = pool.filterNot { it.id in context.excludedIds }.ifEmpty { pool }

        // 2. 단원 체크(절대 기준) — 체크한 단원에 문항이 없을 때만 전체로 폴백.
        var eligible = basePool
        if (context.checkedUnits.isNotEmpty()) {
            val filtered = basePool.filter {
                QuestionCatalog.unitKeyOf(it) in context.checkedUnits
            }
            if (filtered.isNotEmpty()) {
                eligible = filtered
            } else {
                reasons += "체크한 단원에 맞는 문항이 없어 전체 풀에서 골라요"
            }
        }

        // 3. 난이도 체크 — 맞는 문항이 없으면 전체 난이도로 폴백.
        if (context.difficultyTags.isNotEmpty()) {
            val filtered = eligible.filter {
                QuestionCatalog.difficultyTagOf(it) in context.difficultyTags
            }
            if (filtered.isNotEmpty()) {
                eligible = filtered
            } else {
                reasons += "체크한 난이도에 맞는 문항이 없어 전체 난이도에서 골라요"
            }
        }

        // 4. 프롬프트 규칙 하드 조건.
        val rules = context.rules
        var scoredPool = eligible
        var ruleMatchedCount = 0
        if (!rules.isEmpty) {
            val strict = eligible.filter { matchesHardRules(it, rules) }
            ruleMatchedCount = strict.size
            scoredPool = when {
                strict.isNotEmpty() -> strict
                else -> {
                    reasons += "프롬프트 규칙에 맞는 문항이 없어 전체 풀에서 골라요"
                    relaxPromptFilters(eligible, rules)
                }
            }
        }

        // 5. 점수·최근 회피 순으로 정렬해 고른다.
        val ordered = orderByPreference(scoredPool, rules, recentIds, random)
        val picked = ordered.take(count.coerceAtMost(ordered.size)).toMutableList()

        // 6. 후보가 모자라면 전체 풀에서 안전하게 보충한다.
        if (picked.size < count) {
            val pickedIds = picked.map { it.id }.toSet()
            val rest = basePool.filterNot { it.id in pickedIds }
            if (rest.isNotEmpty()) {
                val fill = orderByPreference(rest, rules, recentIds, random)
                    .take(count - picked.size)
                picked += fill
                reasons += "후보가 부족해 전체 풀에서 ${fill.size}문항을 보충했어요"
            }
        }

        return QuestionPickResult(
            questions = picked,
            usedFallback = reasons.isNotEmpty(),
            fallbackReasons = reasons,
            ruleMatchedCount = ruleMatchedCount,
        )
    }

    /** 프롬프트 규칙의 하드 조건(가중치·키워드는 제외)을 모두 만족하는가. */
    fun matchesHardRules(q: Question, rules: QuestionPromptRules): Boolean {
        if (rules.grade != null && q.grade != rules.grade) return false
        if (rules.semester != null) {
            // 학기 태그가 없는 레거시 문항은 학기 조건을 만족하지 못한다.
            if (q.semester != rules.semester) return false
        }
        val key = QuestionCatalog.unitKeyOf(q)
        if (rules.includeUnits.isNotEmpty() && key !in rules.includeUnits) return false
        if (rules.excludeUnits.isNotEmpty() && key != null && key in rules.excludeUnits) return false
        return true
    }

    /** 포함 단원 → 학기 → 학년 순으로 하나씩 풀어 본다. 제외 단원은 마지막까지 유지한다. */
    private fun relaxPromptFilters(
        eligible: List<Question>,
        rules: QuestionPromptRules,
    ): List<Question> {
        val steps = listOf(
            rules.copy(includeUnits = emptyList()),
            rules.copy(includeUnits = emptyList(), semester = null),
            rules.copy(includeUnits = emptyList(), semester = null, grade = null),
            rules.copy(
                includeUnits = emptyList(), semester = null, grade = null,
                excludeUnits = emptyList(),
            ),
        )
        for (step in steps) {
            val candidate = if (step.isEmpty) eligible else eligible.filter {
                matchesHardRules(it, step)
            }
            if (candidate.isNotEmpty()) return candidate
        }
        return eligible
    }

    private fun orderByPreference(
        candidates: List<Question>,
        rules: QuestionPromptRules,
        recentIds: List<String>,
        random: Random,
    ): List<Question> {
        if (candidates.size <= 1) return candidates
        val recentRank = recentIds.distinct()
            .withIndex().associate { (index, id) -> id to index }
        // 셔플을 먼저 해 두면 sortedWith가 안정 정렬이라 동점 문항의 순서가 무작위로 섞인다.
        return candidates.shuffled(random).sortedWith(
            compareByDescending<Question> { scoreOf(it, rules) }
                .thenBy { q ->
                    val rank = recentRank[q.id]
                    if (rank == null) 0 else recentRank.size - rank
                },
        )
    }

    /** 난이도 가중치 × 유형 가중치 + 키워드 일치 보너스. 규칙이 없으면 모두 0. */
    fun scoreOf(q: Question, rules: QuestionPromptRules): Int {
        if (rules.isEmpty) return 0
        val diff = rules.difficultyWeightOf(QuestionCatalog.difficultyTagOf(q))
        val kind = rules.kindWeightOf(q.kind)
        val keywordHits = rules.keywords.count { keyword ->
            q.prompt.contains(keyword, ignoreCase = true) ||
                q.unit.contains(keyword, ignoreCase = true) ||
                q.tags.any { it.contains(keyword, ignoreCase = true) } ||
                (q.sourceNote?.contains(keyword, ignoreCase = true) == true)
        }
        return diff * kind * 10 + keywordHits * 50
    }
}
