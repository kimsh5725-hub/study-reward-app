package com.kimsh5725.studyreward.domain

import kotlin.random.Random

/**
 * 문항 설정 + #203 프롬프트 규칙을 반영한 출제 선정 (2026-12-27, 뮤즈 리뷰 HIGH 2 반영).
 *
 * 절대 기준(어떤 경우에도 넘지 않는다 — 보충·폴백으로도 되살아나지 않는다):
 * - 신고된 문항([QuestionPickerContext.excludedIds])은 제외한다.
 * - 부모가 체크한 단원([QuestionPickerContext.checkedUnits]) 밖으로 나가지 않는다.
 * - 프롬프트가 제외한 단원([QuestionPromptRules.excludeUnits])은 다시 넣지 않는다.
 * - 프롬프트가 부정("객관식 말고"·"어렵지 않게"·"빼고")으로 제외한 유형·난이도
 *   ([QuestionPromptRules.excludedKinds]·[QuestionPromptRules.excludedDifficulties])는
 *   다시 넣지 않는다. 가중치 0으로만 두면 보충이나 키워드 보너스(+50)로 되살아나기 때문에
 *   [scope]에서 아예 빼는 하드 제외다(2026-12-27 뮤즈 리뷰 MEDIUM).
 * - 부모가 체크한 난이도([QuestionPickerContext.difficultyTags]) 밖으로 나가지 않는다.
 *
 * 선정 순서:
 * 1. 신고 문항 제외.
 * 2. 체크한 단원(비어 있으면 전체)과 프롬프트 제외 단원·제외 유형·제외 난이도를 적용한
 *    [scope]를 만든다.
 * 3. 체크한 난이도(비어 있으면 전체)를 [scope] 안에서 적용한다.
 * 4. 프롬프트 규칙의 하드 조건(학년·학기·포함 단원, 제외 유형·난이도)을 적용한다.
 *    맞는 문항이 없으면 [scope] 안에서만 포함 단원 → 학기 → 학년 순으로 완화하고
 *    사유를 남긴다. 제외 유형·난이도는 완화하지 않는다.
 * 5. 점수(난이도 가중치 × 유형 가중치 + 문장제 가중치 + 키워드 일치) 순, 같은 점수면
 *    최근 푼 문제를 뒤로 미루고 무작위 셔플 순으로 고른다.
 * 6. 고른 수가 요청보다 적으면 **같은 [scope] 안에서만** 하드 규칙 밖 문항으로 보충한다.
 *    그래도 부족하면 체크 범위를 벗어나지 않고 가능한 만큼만 적게 출제하고 사유를 남긴다.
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
    /** 폴백(프롬프트 조건 완화·보충, 또는 체크 범위 부족으로 적게 출제)을 썼는지. */
    val usedFallback: Boolean,
    val fallbackReasons: List<String>,
    /** 프롬프트 규칙에 맞는(=폴백 없이 규칙을 만족한) 문항 수. 규칙이 비었으면 0. */
    val ruleMatchedCount: Int,
    /** 요청한 문항 수. */
    val requestedCount: Int = questions.size,
    /** 실제로 고른 문항 중 프롬프트 하드 규칙을 만족한 문항 수. 규칙이 비었으면 0. */
    val strictPickedCount: Int = 0,
    /** 실제로 고른 문항 중 하드 규칙 밖(규칙 완화·폴백)에서 보충한 문항 수. */
    val fallbackPickedCount: Int = 0,
) {
    /** 체크 범위에 문항이 부족해 요청보다 적게 출제한 수. */
    val shortfallCount: Int get() = (requestedCount - questions.size).coerceAtLeast(0)
}

object QuestionPicker {

    fun pick(
        pool: List<Question>,
        count: Int,
        context: QuestionPickerContext = QuestionPickerContext(),
        recentIds: List<String> = emptyList(),
        random: Random = Random.Default,
    ): QuestionPickResult {
        val requested = count.coerceAtLeast(0)
        if (pool.isEmpty() || requested == 0) {
            return QuestionPickResult(
                questions = emptyList(),
                usedFallback = false,
                fallbackReasons = emptyList(),
                ruleMatchedCount = 0,
                requestedCount = requested,
            )
        }
        val reasons = mutableListOf<String>()
        val rules = context.rules

        // 1. 신고된 문항은 절대 기준 — 전부 신고됐어도 전체 풀에서 되살리지 않는다.
        val allowed = pool.filterNot { it.id in context.excludedIds }
        if (allowed.isEmpty()) {
            reasons += "신고된 문항을 빼면 출제할 문항이 없어요"
            return QuestionPickResult(emptyList(), true, reasons, 0, requested)
        }

        // 2. 체크한 단원(절대 기준) + 프롬프트 excludeUnits(절대 제외) → scope.
        var scope = allowed
        if (context.checkedUnits.isNotEmpty()) {
            val filtered = scope.filter {
                QuestionCatalog.unitKeyOf(it) in context.checkedUnits
            }
            if (filtered.isEmpty()) {
                reasons += "체크한 단원에 맞는 문항이 없어요 (체크한 단원 밖으로는 출제하지 않아요)"
                return QuestionPickResult(emptyList(), true, reasons, 0, requested)
            }
            scope = filtered
        }
        if (rules.excludeUnits.isNotEmpty()) {
            val filtered = scope.filter {
                QuestionCatalog.unitKeyOf(it) !in rules.excludeUnits
            }
            if (filtered.isEmpty()) {
                reasons += "프롬프트에서 제외한 단원을 빼면 출제할 문항이 없어요"
                return QuestionPickResult(emptyList(), true, reasons, 0, requested)
            }
            scope = filtered
        }
        // 2-1. 프롬프트가 부정("객관식 말고"·"어렵지 않게")으로 제외한 유형·난이도는
        //      절대 기준 — scope에서 빼야 보충·키워드 보너스 경로로도 되살아나지 않는다.
        if (rules.excludedKinds.isNotEmpty()) {
            val filtered = scope.filter { it.kind !in rules.excludedKinds }
            if (filtered.isEmpty()) {
                reasons += "프롬프트에서 제외한 유형을 빼면 출제할 문항이 없어요"
                return QuestionPickResult(emptyList(), true, reasons, 0, requested)
            }
            scope = filtered
        }
        if (rules.excludedDifficulties.isNotEmpty()) {
            val filtered = scope.filter {
                QuestionCatalog.difficultyTagOf(it) !in rules.excludedDifficulties
            }
            if (filtered.isEmpty()) {
                reasons += "프롬프트에서 제외한 난이도를 빼면 출제할 문항이 없어요"
                return QuestionPickResult(emptyList(), true, reasons, 0, requested)
            }
            scope = filtered
        }

        // 2-2. 프롬프트 제외 키워드("분수 제외")도 절대 기준 — scope에서 빼야
        //      보충·완화 경로로도 되살아나지 않는다.
        if (rules.excludeKeywords.isNotEmpty()) {
            val filtered = scope.filterNot { q ->
                rules.excludeKeywords.any { keyword -> keywordMatches(q, keyword) }
            }
            if (filtered.isEmpty()) {
                reasons += "프롬프트에서 제외한 키워드를 빼면 출제할 문항이 없어요"
                return QuestionPickResult(emptyList(), true, reasons, 0, requested)
            }
            scope = filtered
        }

        // 3. 체크한 난이도는 scope 안에서만 — 체크 밖 난이도로 넘어가지 않는다.
        if (context.difficultyTags.isNotEmpty()) {
            val filtered = scope.filter {
                QuestionCatalog.difficultyTagOf(it) in context.difficultyTags
            }
            if (filtered.isEmpty()) {
                reasons += "체크한 난이도에 맞는 문항이 없어요 (체크한 난이도 밖으로는 출제하지 않아요)"
                return QuestionPickResult(emptyList(), true, reasons, 0, requested)
            }
            scope = filtered
        }

        // 4. 프롬프트 하드 조건(학년·학기·포함 단원). 없으면 scope 안에서만 완화한다.
        val strictMatches: List<Question>? = if (rules.isEmpty) {
            null
        } else {
            scope.filter { matchesHardRules(it, rules) }
        }
        val ruleMatchedCount = strictMatches?.size ?: 0
        val primaryPool: List<Question> = when {
            strictMatches == null -> scope
            strictMatches.isNotEmpty() -> strictMatches
            else -> {
                reasons += "프롬프트 규칙에 맞는 문항이 없어 체크 범위 안에서 규칙을 완화했어요"
                relaxPromptFilters(scope, rules)
            }
        }

        // 5. 점수·최근 회피 순으로 고른다.
        val picked = mutableListOf<Question>()
        picked += orderByPreference(primaryPool, rules, recentIds, random)
            .take(requested.coerceAtMost(primaryPool.size))

        // 6. 모자라면 같은 scope 안에서만 보충한다. 체크 범위·제외·신고 문항은 절대 넘지 않는다.
        if (picked.size < requested) {
            val pickedIds = picked.map { it.id }.toSet()
            val rest = scope.filterNot { it.id in pickedIds }
            if (rest.isNotEmpty()) {
                val fill = orderByPreference(rest, rules, recentIds, random)
                    .take(requested - picked.size)
                if (fill.isNotEmpty()) {
                    picked += fill
                    reasons += "프롬프트 조건에 맞는 문항이 부족해 체크 범위 안에서 ${fill.size}문항을 보충했어요"
                }
            }
        }
        if (picked.size < requested) {
            reasons += "체크한 범위 안 문항이 ${picked.size}개뿐이라 ${requested - picked.size}문항 적게 출제해요"
        }

        val strictPickedCount = if (rules.isEmpty) 0 else picked.count { matchesHardRules(it, rules) }
        val fallbackPickedCount = if (rules.isEmpty) 0 else picked.size - strictPickedCount

        return QuestionPickResult(
            questions = picked,
            usedFallback = reasons.isNotEmpty(),
            fallbackReasons = reasons,
            ruleMatchedCount = ruleMatchedCount,
            requestedCount = requested,
            strictPickedCount = strictPickedCount,
            fallbackPickedCount = fallbackPickedCount,
        )
    }

    /**
     * 프롬프트 규칙의 하드 조건(가중치·키워드는 제외)을 모두 만족하는가.
     * 부정으로 제외된 유형·난이도도 하드 조건이다(보충·완화로 되살아나지 않는다).
     */
    fun matchesHardRules(q: Question, rules: QuestionPromptRules): Boolean {
        if (rules.grade != null && q.grade != rules.grade) return false
        if (rules.semester != null) {
            // 학기 태그가 없는 레거시 문항은 학기 조건을 만족하지 못한다.
            if (q.semester != rules.semester) return false
        }
        val key = QuestionCatalog.unitKeyOf(q)
        if (rules.includeUnits.isNotEmpty() && key !in rules.includeUnits) return false
        if (rules.excludeUnits.isNotEmpty() && key != null && key in rules.excludeUnits) return false
        if (rules.excludedKinds.isNotEmpty() && q.kind in rules.excludedKinds) return false
        if (rules.excludedDifficulties.isNotEmpty() &&
            QuestionCatalog.difficultyTagOf(q) in rules.excludedDifficulties
        ) {
            return false
        }
        if (rules.excludeKeywords.any { keyword -> keywordMatches(q, keyword) }) {
            return false
        }
        return true
    }

    /**
     * 포함 단원 → 학기 → 학년 순으로 하나씩 풀어 본다.
     * [eligible]은 이미 체크한 단원·난이도와 excludeUnits를 적용한 범위라서
     * 여기서 완화해도 그 절대 기준 밖으로 나가지 않는다.
     */
    private fun relaxPromptFilters(
        eligible: List<Question>,
        rules: QuestionPromptRules,
    ): List<Question> {
        val steps = listOf(
            rules.copy(includeUnits = emptyList()),
            rules.copy(includeUnits = emptyList(), semester = null),
            rules.copy(includeUnits = emptyList(), semester = null, grade = null),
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

    /** 키워드가 문장·단원·태그·출처 메모 중 어디에든 들어 있는가. */
    fun keywordMatches(q: Question, keyword: String): Boolean =
        q.prompt.contains(keyword, ignoreCase = true) ||
            q.unit.contains(keyword, ignoreCase = true) ||
            q.tags.any { it.contains(keyword, ignoreCase = true) } ||
            (q.sourceNote?.contains(keyword, ignoreCase = true) == true)

    /** 난이도 가중치 × 유형 가중치 + 문장제 가중치 + 키워드 일치 보너스. 규칙이 없으면 모두 0. */
    fun scoreOf(q: Question, rules: QuestionPromptRules): Int {
        if (rules.isEmpty) return 0
        val diff = rules.difficultyWeightOf(QuestionCatalog.difficultyTagOf(q))
        val kind = rules.kindWeightOf(q.kind)
        val wordBonus = if (rules.wordProblemWeight > 0 &&
            QuestionCatalog.isWordProblem(q)
        ) {
            rules.wordProblemWeight
        } else {
            0
        }
        // 부정("말고/빼고/않게")으로 제외된 난이도·유형은 scope에서 이미 빠져 후보에 없다.
        // (방어용: 혹시 후보로 들어오더라도 선호 점수를 주지 않는다.)
        val preference = if (diff <= 0 || kind <= 0) 0 else diff * kind + wordBonus
        val keywordHits = rules.keywords.count { keyword -> keywordMatches(q, keyword) }
        return preference * 10 + keywordHits * 50
    }
}
