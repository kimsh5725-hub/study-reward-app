package com.kimsh5725.studyreward.domain

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * 문항 설정 본체 (2026-12-26 합의 → 2026-12-27 구현):
 *
 * - 부모가 학년·학기·단원별로 "배운 단원"을 체크하면 그 단원의 문항만 출제한다.
 *   단원 키는 unitCode가 아니라 (학년, 학기, 단원명)으로 만든다. 현재 팩에는
 *   아직 unitCode 중복(2-2-02: 곱셈구구/나눗셈 기초, 2-2-04: 시각과 시간/달력과 날짜)이
 *   남아 있어 unitCode만으로는 단원을 구분할 수 없기 때문이다.
 * - 난이도(쉬움/보통/어려움)는 체크한 태그만 출제하고, 아무것도 체크하지 않으면 전체.
 * - 단원도 아무것도 체크하지 않으면 "전체 단원"으로 간주해 기존 동작(전체 풀)을 유지한다.
 * - 체크한 단원이 팩에 없으면 선정 로직이 안전하게 전체 풀로 폴백한다.
 *
 * #203 — 자녀별 출제 프롬프트:
 * - 부모가 자유 문장으로 쓴 프롬프트를 [QuestionPromptParser]가 결정론적으로
 *   학년·학기·단원·난이도 가중치·유형 선호·키워드 규칙으로 바꾼다.
 * - 프롬프트를 저장하면 상태가 [QuestionPromptStatus.PENDING]("반영 대기")이 되고,
 *   다음 문제풀기에서 규칙을 문제팩에 적용하는 순간 [QuestionPromptStatus.APPLIED]
 *   ("반영 완료")로 바뀐다.
 */
data class QuestionUnitInfo(
    /** (학년, 학기, 단원명) 기반의 안정 키. 예: "g2-s1-덧셈과 뺄셈". */
    val key: String,
    val grade: Int,
    val semester: Int,
    val unit: String,
    val unitCode: String = "",
    val questionCount: Int = 0,
) {
    /** 예: "초2 · 1학기 · 덧셈과 뺄셈" */
    val label: String get() = "초${grade} · ${semester}학기 · $unit"
}

object QuestionCatalog {
    fun unitKey(grade: Int, semester: Int, unit: String): String =
        "g$grade-s$semester-${unit.trim()}"

    /**
     * 문항이 표준 단원 태그(학기 1|2, 단원명)를 가졌을 때만 단원 키를 돌려준다.
     * 기존 100문항 팩처럼 semester·unit 태그가 없는 레거시 문항은 null이며,
     * 단원 필터가 켜져 있으면 출제·샘플에서 제외된다.
     */
    fun unitKeyOf(q: Question): String? =
        if (q.semester in 1..2 && q.unit.isNotBlank()) {
            unitKey(q.grade, q.semester, q.unit)
        } else {
            null
        }

    /** 팩 JSON에 difficultyTag가 없을 때 level(1..5)로 매기는 기준(쉬움=1~2, 보통=3, 어려움=4~5). */
    fun difficultyTagOf(q: Question): String =
        q.difficultyTag.ifBlank {
            when (q.level) {
                1, 2 -> "쉬움"
                3 -> "보통"
                else -> "어려움"
            }
        }

    /**
     * 초2 수학 1,000문제 팩 기준 단원 씨앗(13개 단원, 길이 재기는 1·2학기 각각).
     * 문항이 아직 로드되지 않은 테스트/초기 화면에서도 같은 키를 만들 수 있게 둔다.
     */
    val GRADE2_SEED_UNITS: List<QuestionUnitInfo> = listOf(
        QuestionUnitInfo(unitKey(2, 1, "세 자리 수"), 2, 1, "세 자리 수", "2-1-01"),
        QuestionUnitInfo(unitKey(2, 1, "여러 가지 도형"), 2, 1, "여러 가지 도형", "2-1-02"),
        QuestionUnitInfo(unitKey(2, 1, "덧셈과 뺄셈"), 2, 1, "덧셈과 뺄셈", "2-1-03"),
        QuestionUnitInfo(unitKey(2, 1, "길이 재기"), 2, 1, "길이 재기", "2-1-04"),
        QuestionUnitInfo(unitKey(2, 1, "분류하기"), 2, 1, "분류하기", "2-1-05"),
        QuestionUnitInfo(unitKey(2, 1, "곱셈"), 2, 1, "곱셈", "2-1-06"),
        QuestionUnitInfo(unitKey(2, 2, "네 자리 수"), 2, 2, "네 자리 수", "2-2-01"),
        QuestionUnitInfo(unitKey(2, 2, "곱셈구구"), 2, 2, "곱셈구구", "2-2-02"),
        QuestionUnitInfo(unitKey(2, 2, "나눗셈 기초"), 2, 2, "나눗셈 기초", "2-2-02"),
        QuestionUnitInfo(unitKey(2, 2, "길이 재기"), 2, 2, "길이 재기", "2-2-03"),
        QuestionUnitInfo(unitKey(2, 2, "시각과 시간"), 2, 2, "시각과 시간", "2-2-04"),
        QuestionUnitInfo(unitKey(2, 2, "달력과 날짜"), 2, 2, "달력과 날짜", "2-2-04"),
        QuestionUnitInfo(unitKey(2, 2, "표와 그래프"), 2, 2, "표와 그래프", "2-2-05"),
        QuestionUnitInfo(unitKey(2, 2, "규칙 찾기"), 2, 2, "규칙 찾기", "2-2-06"),
    )

    /** 로드된 문항에서 표준 단원 목록을 만든다(학기·단원명이 있는 문항만). */
    fun fromQuestions(questions: List<Question>): List<QuestionUnitInfo> {
        data class Acc(
            val key: String,
            val grade: Int,
            val semester: Int,
            val unit: String,
            val unitCode: String,
            var count: Int,
        )
        val byKey = LinkedHashMap<String, Acc>()
        for (q in questions) {
            val key = unitKeyOf(q) ?: continue
            val existing = byKey[key]
            if (existing == null) {
                byKey[key] = Acc(key, q.grade, q.semester, q.unit, q.unitCode, 1)
            } else {
                existing.count++
            }
        }
        return byKey.values
            .map {
                QuestionUnitInfo(
                    key = it.key,
                    grade = it.grade,
                    semester = it.semester,
                    unit = it.unit,
                    unitCode = it.unitCode,
                    questionCount = it.count,
                )
            }
            .sortedWith(
                compareBy<QuestionUnitInfo> { it.grade }
                    .thenBy { it.semester }
                    .thenBy { it.unitCode.ifBlank { "zzzz" } }
                    .thenBy { it.unit },
            )
    }

    /** 카탈로그가 비어 있으면(문항 미로드) 초2 씨앗 단원을 쓴다. */
    fun effectiveCatalog(questions: List<Question>): List<QuestionUnitInfo> =
        fromQuestions(questions).ifEmpty { GRADE2_SEED_UNITS }
}

/** 프롬프트 반영 상태 (#203). */
enum class QuestionPromptStatus {
    /** 저장된 프롬프트 없음. */
    NONE,

    /** 저장했지만 아직 출제에 적용되지 않은 새 규칙 ("반영 대기"). */
    PENDING,

    /** 문제팩에 규칙을 적용해 출제한 상태 ("반영 완료"). */
    APPLIED,
    ;

    companion object {
        fun parse(name: String?): QuestionPromptStatus =
            entries.firstOrNull { it.name == name?.trim() } ?: NONE
    }
}

/**
 * 프롬프트를 결정론적으로 해석한 출제 규칙.
 * 하드 조건(학년·학기·포함/제외 단원)은 선정 후보를 줄이고,
 * 소프트 선호(난이도 가중치·유형 가중치·키워드)는 후보 정렬 점수에만 쓴다.
 */
data class QuestionPromptRules(
    val grade: Int? = null,
    val semester: Int? = null,
    /** 프롬프트가 언급한 단원 키(포함 조건). */
    val includeUnits: List<String> = emptyList(),
    /** "X 빼고"처럼 제외한 단원 키. */
    val excludeUnits: List<String> = emptyList(),
    /** "쉬움"/"보통"/"어려움" → 가중치(1..4). 비어 있으면 선호 없음. */
    val difficultyWeights: Map<String, Int> = emptyMap(),
    /** 유형 → 가중치. 비어 있으면 선호 없음. */
    val kindWeights: Map<QuestionKind, Int> = emptyMap(),
    /** 문제 문장·단원·태그에서 찾을 자유 키워드. */
    val keywords: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = grade == null && semester == null &&
            includeUnits.isEmpty() && excludeUnits.isEmpty() &&
            difficultyWeights.isEmpty() && kindWeights.isEmpty() &&
            keywords.isEmpty()

    fun difficultyWeightOf(tag: String): Int = difficultyWeights[tag] ?: 1

    fun kindWeightOf(kind: QuestionKind): Int = kindWeights[kind] ?: 1

    fun serialize(): String = listOf(
        "grade=${grade?.toString().orEmpty()}",
        "semester=${semester?.toString().orEmpty()}",
        "include=${includeUnits.joinToString("|") { PromptCodec.enc(it) }}",
        "exclude=${excludeUnits.joinToString("|") { PromptCodec.enc(it) }}",
        "diff=" + difficultyWeights.entries.joinToString("|") {
            "${PromptCodec.enc(it.key)}:${it.value}"
        },
        "kinds=" + kindWeights.entries.joinToString("|") {
            "${it.key.name}:${it.value}"
        },
        "keywords=${keywords.joinToString("|") { PromptCodec.enc(it) }}",
    ).joinToString("\n")

    /**
     * 사람이 읽는 해석 규칙 한 줄. 예: "초2 · 1학기 · 단원 덧셈과 뺄셈 · 난이도 어려움 위주 · 유형 객관식 선호".
     */
    fun summary(catalog: List<QuestionUnitInfo> = emptyList()): String {
        val parts = mutableListOf<String>()
        grade?.let { parts += "초$it" }
        semester?.let { parts += "${it}학기" }
        if (includeUnits.isNotEmpty()) {
            parts += "단원 " + includeUnits.joinToString(", ") { key -> unitName(key, catalog) }
        }
        if (excludeUnits.isNotEmpty()) {
            parts += "제외 " + excludeUnits.joinToString(", ") { key -> unitName(key, catalog) }
        }
        if (difficultyWeights.isNotEmpty()) {
            val uniform = difficultyWeights.values.distinct().size == 1
            parts += if (uniform) {
                "난이도 전체"
            } else {
                val top = difficultyWeights.entries.maxByOrNull { it.value }?.key
                "난이도 ${top ?: "?"} 위주"
            }
        }
        if (kindWeights.isNotEmpty()) {
            parts += "유형 " + kindWeights.keys.joinToString(", ") { kindLabel(it) } + " 선호"
        }
        if (keywords.isNotEmpty()) {
            parts += "키워드 " + keywords.joinToString(", ")
        }
        return if (parts.isEmpty()) "해석된 규칙이 없어요" else parts.joinToString(" · ")
    }

    private fun unitName(key: String, catalog: List<QuestionUnitInfo>): String =
        catalog.firstOrNull { it.key == key }?.let { "${it.unit}(${it.semester}학기)" }
            ?: key.removePrefix("g").let { rest ->
                val parts = rest.split("-", limit = 3)
                if (parts.size == 3) "${parts[2]}(${parts[1].removePrefix("s")}학기)" else key
            }

    private fun kindLabel(kind: QuestionKind): String = when (kind) {
        QuestionKind.CHOICE -> "객관식"
        QuestionKind.SHORT -> "단답형"
        QuestionKind.UNIT_SPLIT -> "단위칸"
    }

    companion object {
        fun deserialize(raw: String?): QuestionPromptRules {
            if (raw.isNullOrBlank()) return QuestionPromptRules()
            val fields = raw.split("\n").mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
            }.toMap()
            fun list(key: String): List<String> =
                fields[key].orEmpty().split("|").map { PromptCodec.dec(it).trim() }
                    .filter { it.isNotEmpty() }
            val diffs = fields["diff"].orEmpty().split("|")
                .mapNotNull { entry ->
                    val idx = entry.indexOf(':')
                    if (idx <= 0) return@mapNotNull null
                    val tag = PromptCodec.dec(entry.substring(0, idx))
                    val weight = entry.substring(idx + 1).toIntOrNull() ?: return@mapNotNull null
                    tag to weight.coerceIn(1, 9)
                }.toMap()
            val kinds = fields["kinds"].orEmpty().split("|")
                .mapNotNull { entry ->
                    val idx = entry.indexOf(':')
                    if (idx <= 0) return@mapNotNull null
                    val kind = QuestionKind.entries.firstOrNull {
                        it.name == entry.substring(0, idx)
                    } ?: return@mapNotNull null
                    val weight = entry.substring(idx + 1).toIntOrNull() ?: return@mapNotNull null
                    kind to weight.coerceIn(1, 9)
                }.toMap()
            return QuestionPromptRules(
                grade = fields["grade"]?.toIntOrNull()?.takeIf { it in 1..6 },
                semester = fields["semester"]?.toIntOrNull()?.takeIf { it in 1..2 },
                includeUnits = list("include"),
                excludeUnits = list("exclude"),
                difficultyWeights = diffs,
                kindWeights = kinds,
                keywords = list("keywords"),
            )
        }
    }
}

/**
 * 자유 문장 프롬프트 → [QuestionPromptRules] 결정론 파서 (#203).
 *
 * 같은 문장은 언제나 같은 규칙이 된다(난수·시각·네트워크 없음).
 * 학년("초2", "2학년"), 학기("1학기"), 단원 이름/별칭("덧셈", "구구단", "도형" …),
 * 제외("곱셈구구 빼고"), 난이도("쉬운", "어려운", "보통", "골고루"),
 * 유형("객관식", "단답형", "단위칸"), 나머지 자유 키워드("받아올림", "문장제" …)를 읽는다.
 * 단원 이름은 가장 긴 별칭부터 소비해 "곱셈구구"가 "곱셈"으로 중복 매칭되지 않는다.
 */
object QuestionPromptParser {

    private val GRADE_REGEX = Regex(
        "(?:초등\\s*)?([1-6])\\s*학년|초\\s*([1-6])(?![0-9])",
    )
    private val SEMESTER_REGEX = Regex("([12])\\s*학기")

    private val EASY_WORDS = listOf("쉬움", "쉬운", "쉽게", "낮은 난이도", "기본 난이도", "하위")
    private val HARD_WORDS = listOf("어려움", "어려운", "어렵게", "고난도", "높은 난이도", "심화", "상위")
    private val MEDIUM_WORDS = listOf("보통", "중간 난이도", "중간")
    private val UNIFORM_WORDS = listOf("골고루", "섞어", "섞어서", "다양하게", "다양", "무작위", "랜덤")

    private val KIND_WORDS: Map<QuestionKind, List<String>> = mapOf(
        QuestionKind.CHOICE to listOf("객관식", "선택형", "4지선다", "보기형"),
        QuestionKind.SHORT to listOf("주관식", "단답형", "단답", "직접 입력", "직접입력", "입력형", "서술형"),
        QuestionKind.UNIT_SPLIT to listOf("단위 칸", "단위칸", "단위 입력", "단위입력", "단위형", "칸 채우기"),
    )

    private val EXCLUDE_AFTER = Regex(
        "^\\s*(?:은|는|이|가|을|를|도|과|와)?\\s*(?:빼고|빼|제외|말고|없이|안\\s*나오게|안\\s*나와|안\\s*내|안\\s*넣)",
    )

    /** 초2 수학 팩 13개 단원의 대표 별칭. 카탈로그의 다른 단원은 이름에서 별칭을 만든다. */
    private val KNOWN_ALIASES: Map<String, List<String>> = mapOf(
        "세 자리 수" to listOf("세 자리 수", "세자리수", "세 자리"),
        "여러 가지 도형" to listOf("여러 가지 도형", "여러가지 도형", "도형"),
        "덧셈과 뺄셈" to listOf("덧셈과 뺄셈", "덧셈과뺄셈", "덧셈", "뺄셈"),
        "길이 재기" to listOf("길이 재기", "길이재기", "길이"),
        "분류하기" to listOf("분류하기", "분류"),
        "곱셈" to listOf("곱셈"),
        "네 자리 수" to listOf("네 자리 수", "네자리수", "네 자리"),
        "곱셈구구" to listOf("곱셈구구", "곱셈 구구", "구구단"),
        "나눗셈 기초" to listOf("나눗셈 기초", "나눗셈기초", "나눗셈"),
        // "시간"·"규칙" 같은 흔한 단어는 단독 별칭으로 쓰지 않는다(문장 속에서 잘못된 단원으로 잡히는 것 방지).
        "시각과 시간" to listOf("시각과 시간", "시각과시간", "시각"),
        "달력과 날짜" to listOf("달력과 날짜", "달력과날짜", "달력", "날짜"),
        "표와 그래프" to listOf("표와 그래프", "표와그래프", "그래프"),
        "규칙 찾기" to listOf("규칙 찾기", "규칙찾기"),
    )

    private val STOP_WORDS: Set<String> = setOf(
        "문제", "문항", "출제", "해줘", "해주세요", "해요", "좋아", "좋아요", "아이", "자녀", "우리",
        "학년", "학기", "단원", "난이도", "유형", "종류", "수준", "범위", "느낌", "정도",
        "쉬운", "쉬움", "쉽게", "어려운", "어려움", "어렵게", "보통", "중간", "고난도", "심화",
        "객관식", "주관식", "단답형", "단답", "선택형", "입력형", "서술형", "단위칸", "단위",
        "골고루", "섞어", "섞어서", "무작위", "랜덤", "다양", "다양하게", "전체", "모두",
        "위주", "위주로", "중심", "중심으로", "주로", "많이", "조금", "적게", "너무", "아주", "좀", "더",
        "빼고", "빼", "제외", "말고", "없이", "그리고", "또는", "이나", "하고", "있는", "있는지", "없는",
        "배운", "배우지", "않은", "아직", "알맞은", "맞는", "맞춰", "맞춤", "설정",
        "초", "초등", "1학기", "2학기", "1학년", "2학년", "3학년", "4학년", "5학년", "6학년",
        "이", "가", "은", "는", "을", "를", "의", "에", "에서", "부터", "까지", "와", "과", "도", "만",
        "로", "으로", "요", "주세요", "해", "줘", "나", "나오게", "나와", "나와요", "내", "넣어",
    )

    fun parse(
        prompt: String,
        catalog: List<QuestionUnitInfo> = emptyList(),
    ): QuestionPromptRules {
        val raw = prompt.trim()
        if (raw.isEmpty()) return QuestionPromptRules()
        val text = raw.replace(Regex("\\s+"), " ")
        val lower = text.lowercase()

        val gradeMatch = GRADE_REGEX.find(text)
        val grade = (gradeMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: gradeMatch?.groupValues?.getOrNull(2)?.toIntOrNull())
        val semester = SEMESTER_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()

        val unitCatalog = catalog.ifEmpty { QuestionCatalog.GRADE2_SEED_UNITS }
        val include = linkedSetOf<String>()
        val exclude = linkedSetOf<String>()
        val consumedSpans = mutableListOf<IntRange>()

        // 가장 긴 별칭부터 소비해 "곱셈구구"가 "곱셈"으로도 잡히지 않게 한다.
        // 같은 별칭을 쓰는 단원이 학기별로 둘(길이 재기)이면 학기가 없을 때 둘 다 포함한다.
        val aliasGroups: Map<String, List<QuestionUnitInfo>> = unitCatalog
            .flatMap { unit -> aliasesFor(unit).map { it.lowercase() to unit } }
            .groupBy({ it.first }, { it.second })
        val aliasKeys = aliasGroups.keys.sortedWith(
            compareByDescending<String> { it.length }.thenBy { it },
        )

        for (aliasLower in aliasKeys) {
            if (aliasLower.isEmpty()) continue
            val units = aliasGroups[aliasLower].orEmpty()
            var from = 0
            while (from <= lower.length - aliasLower.length) {
                val idx = lower.indexOf(aliasLower, from)
                if (idx < 0) break
                val end = idx + aliasLower.length
                from = end
                val span = idx until end
                if (consumedSpans.any { it.first <= span.last && span.first <= it.last }) continue
                // "1학기"가 명시되면 그 학기의 단원만 매칭한다(길이 재기처럼 학기별로 다른 단원 구분).
                val matchedUnits = if (semester != null) {
                    units.filter { it.semester == semester }
                } else {
                    units
                }
                if (matchedUnits.isEmpty()) continue
                consumedSpans += span
                val after = text.substring(end, minOf(text.length, end + 14))
                if (EXCLUDE_AFTER.containsMatchIn(after)) {
                    matchedUnits.forEach { exclude += it.key }
                } else {
                    matchedUnits.forEach { include += it.key }
                }
            }
        }
        // 같은 단원이 포함·제외 양쪽에 걸리면 제외를 우선한다.
        exclude.forEach { include.remove(it) }

        val hasEasy = containsAny(text, EASY_WORDS)
        val hasHard = containsAny(text, HARD_WORDS)
        val hasMedium = containsAny(text, MEDIUM_WORDS)
        val hasUniform = containsAny(text, UNIFORM_WORDS)
        val difficultyWeights: Map<String, Int> = when {
            hasUniform || (hasEasy && hasHard) ->
                mapOf("쉬움" to 1, "보통" to 1, "어려움" to 1)
            hasEasy -> mapOf("쉬움" to 4, "보통" to 2, "어려움" to 1)
            hasHard -> mapOf("쉬움" to 1, "보통" to 2, "어려움" to 4)
            hasMedium -> mapOf("쉬움" to 1, "보통" to 4, "어려움" to 1)
            else -> emptyMap()
        }

        val kindWeights = linkedMapOf<QuestionKind, Int>()
        for ((kind, words) in KIND_WORDS) {
            if (containsAny(text, words)) kindWeights[kind] = 3
        }
        // 세 유형을 다 언급했으면 선호 없음(골고루).
        val effectiveKindWeights = if (kindWeights.size >= 3) emptyMap() else kindWeights

        // 키워드: 매칭된 단원 별칭 구간을 지운 문장에서 남은 토막 중 의미 있는 것만.
        val stripped = buildString {
            var last = 0
            consumedSpans.sortedBy { it.first }.forEach { span ->
                if (span.first > last) append(text, last, span.first)
                append(' ')
                last = span.last + 1
            }
            if (last < text.length) append(text, last, text.length)
        }
        val keywordRegex = Regex("[^\\p{L}\\p{N}]+")
        val keywords = stripped.split(keywordRegex)
            .map { stripTrailingParticle(it.trim()) }
            .filter { token ->
                token.length in 2..12 &&
                    token !in STOP_WORDS &&
                    !token.matches(Regex("^(?:(?:초|초등)?[1-6]|\\d+(?:학년|학기|번|개|분|점|문제))$")) &&
                    !containsAny(token, EASY_WORDS + HARD_WORDS + MEDIUM_WORDS + UNIFORM_WORDS)
            }
            .distinct()
            .take(8)

        return QuestionPromptRules(
            grade = grade,
            semester = semester,
            includeUnits = include.toList(),
            excludeUnits = exclude.toList(),
            difficultyWeights = difficultyWeights,
            kindWeights = effectiveKindWeights,
            keywords = keywords,
        )
    }

    private fun aliasesFor(unit: QuestionUnitInfo): List<String> {
        val known = KNOWN_ALIASES[unit.unit].orEmpty()
        val derived = if (known.isEmpty()) derivedAliases(unit.unit) else emptyList()
        return (listOf(unit.unit, unit.unit.replace(" ", "")) + known + derived)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinct()
    }

    private fun derivedAliases(unit: String): List<String> {
        val tokens = unit.split(Regex("[\\s과와]+")).filter { it.length >= 2 }
        val stems = tokens.mapNotNull { token ->
            listOf("하기", "재기", "찾기").firstOrNull { token.endsWith(it) }
                ?.let { token.removeSuffix(it) }
                ?.takeIf { it.length >= 2 }
        }
        return (tokens + stems).distinct()
    }

    private fun containsAny(text: String, words: List<String>): Boolean =
        words.any { text.contains(it, ignoreCase = true) }

    /** "받아올림이" → "받아올림"처럼 붙은 조사를 떼어 키워드가 문제 문장과 맞게 한다. */
    private fun stripTrailingParticle(token: String): String {
        if (token.length < 3) return token
        val last = token.last()
        if (last !in "이가은는을를도만과와") return token
        return token.dropLast(1).takeIf { it.length >= 2 } ?: token
    }
}

/**
 * 자녀별 문항 설정 한 덩어리(프리퍼런스 `question_settings` 키로 직렬화).
 * 단원 체크·난이도 체크·프롬프트·해석 규칙·반영 상태를 함께 저장해
 * 다른 부모 기기와 자녀 기기에 `rewardSettings.question_settings`로 동기화한다.
 */
data class QuestionSettings(
    val checkedUnits: Set<String> = emptySet(),
    val difficultyTags: Set<String> = emptySet(),
    val prompt: String = "",
    val rules: QuestionPromptRules = QuestionPromptRules(),
    val promptStatus: QuestionPromptStatus = QuestionPromptStatus.NONE,
    val promptSavedAtMs: Long = 0L,
    val promptAppliedAtMs: Long = 0L,
    /** 프롬프트 규칙에 맞는 문항 수. 규칙이 비어 있으면 -1, 아직 평가 전이면 -1. */
    val promptMatchedCount: Int = -1,
) {
    val hasPrompt: Boolean get() = prompt.isNotBlank()

    /** 문항 탭 상단에 보여 줄 프롬프트 상태 문구. 프롬프트가 없으면 null. */
    fun promptStatusLabel(): String? = when (promptStatus) {
        QuestionPromptStatus.NONE -> null
        QuestionPromptStatus.PENDING ->
            "반영 대기 · 다음 문제풀기부터 새 프롬프트 규칙이 적용돼요."
        QuestionPromptStatus.APPLIED -> when {
            promptMatchedCount > 0 ->
                "반영 완료 · 규칙 적용 중 (맞는 문항 ${promptMatchedCount}개)"
            promptMatchedCount == 0 ->
                "반영 완료 · 규칙에 맞는 문항이 없어 폴백으로 출제돼요"
            else ->
                "반영 완료 · 해석된 규칙이 없어 출제 조건에는 쓰이지 않아요"
        }
    }

    fun serialize(): String = listOf(
        "v1",
        "units=" + checkedUnits.sorted().joinToString("|") { PromptCodec.enc(it) },
        "difficulties=" + difficultyTags.sorted().joinToString("|") { PromptCodec.enc(it) },
        "prompt=${PromptCodec.enc(prompt)}",
        "rules=${PromptCodec.enc(rules.serialize())}",
        "status=${promptStatus.name}",
        "savedAtMs=$promptSavedAtMs",
        "appliedAtMs=$promptAppliedAtMs",
        "matchedCount=$promptMatchedCount",
    ).joinToString("\n")

    companion object {
        fun deserialize(raw: String?): QuestionSettings {
            if (raw.isNullOrBlank()) return QuestionSettings()
            val fields = raw.split("\n").mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
            }.toMap()
            if (fields.isEmpty()) return QuestionSettings()
            fun list(key: String): Set<String> =
                fields[key].orEmpty().split("|").map { PromptCodec.dec(it) }
                    .filter { it.isNotBlank() }.toSet()
            return QuestionSettings(
                checkedUnits = list("units"),
                difficultyTags = list("difficulties"),
                prompt = PromptCodec.dec(fields["prompt"].orEmpty()),
                rules = QuestionPromptRules.deserialize(
                    PromptCodec.dec(fields["rules"].orEmpty()),
                ),
                promptStatus = QuestionPromptStatus.parse(fields["status"]),
                promptSavedAtMs = fields["savedAtMs"]?.toLongOrNull() ?: 0L,
                promptAppliedAtMs = fields["appliedAtMs"]?.toLongOrNull() ?: 0L,
                promptMatchedCount = fields["matchedCount"]?.toIntOrNull() ?: -1,
            )
        }
    }
}

/** 문항 설정 변경·반영 상태 전이(순수 함수). */
object QuestionSettingsComposer {

    /**
     * 프롬프트 문장이 바뀌면 결정론적으로 다시 해석해 규칙을 저장하고
     * 상태를 "반영 대기"로 둔다. 빈 문장이면 규칙·상태를 비운다.
     * 같은 문장이면 기존 규칙·상태를 그대로 둔다.
     */
    fun withPrompt(
        current: QuestionSettings,
        newPrompt: String,
        catalog: List<QuestionUnitInfo>,
        nowMs: Long,
    ): QuestionSettings {
        val trimmed = newPrompt.trim()
        if (trimmed == current.prompt) return current
        if (trimmed.isEmpty()) {
            return current.copy(
                prompt = "",
                rules = QuestionPromptRules(),
                promptStatus = QuestionPromptStatus.NONE,
                promptSavedAtMs = nowMs,
                promptAppliedAtMs = 0L,
                promptMatchedCount = -1,
            )
        }
        return current.copy(
            prompt = trimmed,
            rules = QuestionPromptParser.parse(trimmed, catalog),
            promptStatus = QuestionPromptStatus.PENDING,
            promptSavedAtMs = nowMs,
            promptAppliedAtMs = 0L,
            promptMatchedCount = -1,
        )
    }

    /**
     * 출제 선정이 프롬프트 규칙을 문제팩에 적용했을 때 호출한다.
     * "반영 대기" 상태일 때만 "반영 완료"로 바꾸고, 규칙이 비어 있으면 matchedCount를 -1로 둔다.
     */
    fun markApplied(
        current: QuestionSettings,
        matchedCount: Int,
        nowMs: Long,
    ): QuestionSettings {
        if (current.promptStatus != QuestionPromptStatus.PENDING) return current
        return current.copy(
            promptStatus = QuestionPromptStatus.APPLIED,
            promptAppliedAtMs = nowMs,
            promptMatchedCount = if (current.rules.isEmpty) -1 else matchedCount.coerceAtLeast(0),
        )
    }
}

internal object PromptCodec {
    fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
    fun dec(value: String): String = try {
        URLDecoder.decode(value, "UTF-8")
    } catch (e: Exception) {
        value
    }
}
