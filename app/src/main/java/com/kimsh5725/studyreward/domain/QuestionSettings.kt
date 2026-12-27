package com.kimsh5725.studyreward.domain

import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * 문항 설정 본체 (2026-12-26 합의 → 2026-12-27 구현):
 *
 * - 부모가 학년·학기·단원별로 "배운 단원"을 체크하면 그 단원의 문항만 출제한다.
 *   단원 키는 unitCode가 아니라 (학년, 학기, 단원명)으로 만든다. 현재 팩에는
 *   아직 unitCode 중복(2-2-02: 곱셈구구/나눗셈 기초, 2-2-04: 시각과 시간/달력과 날짜)이
 *   남아 있어 unitCode만으로는 단원을 구분할 수 없기 때문이다.
 * - 난이도(쉬움/보통/어려움)는 체크한 태그만 출제하고, 아무것도 체크하지 않으면 전체.
 * - 단원도 아무것도 체크하지 않으면 "전체 단원"으로 간주해 기존 동작(전체 풀)을 유지한다.
 * - 단원·난이도 체크는 절대 기준이다(2026-12-27 뮤즈 리뷰 HIGH 2): 체크한 범위 안의
 *   문항이 요청 수보다 적으면 체크 밖으로 넘어가지 않고 가능한 만큼만 적게 출제한다.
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
     * "서술형"(= 생활 문장으로 상황을 제시하는 문장형 문제, DESIGN 9.3) 판별.
     *
     * 문제팩에는 문장제 전용 태그가 없다. 그래서 실제 필드로 판별한다:
     * - `source_type=ai_inspired`는 팩 검증 리포트(docs/pack-math-g2-1000-report.md)가
     *   "생활 문장제"로 분류하는 출처 유형이다(`QuestionSource.AI_INSPIRED`).
     * - `source_note`에 "문장제"·"생활" 같은 문장형 표기가 있으면 문장제로 본다.
     * (단순 계산식 template 문항은 제외된다. 단위칸 입력 여부는 유형 선호로 따로 읽는다.)
     */
    fun isWordProblem(q: Question): Boolean {
        if (q.source == QuestionSource.AI_INSPIRED) return true
        val note = q.sourceNote.orEmpty()
        return note.contains("문장제") || note.contains("문장형") || note.contains("생활")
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
    /**
     * "쉬움"/"보통"/"어려움" → 가중치(1..4). 비어 있으면 선호 없음.
     * 0은 "선호 없음"이 아니라 부정("어렵지 않게"·"쉬운 건 빼고")으로 **하드 제외**된
     * 난이도다([excludedDifficulties]).
     */
    val difficultyWeights: Map<String, Int> = emptyMap(),
    /**
     * 유형 → 가중치. 비어 있으면 선호 없음.
     * 0은 "선호 없음"이 아니라 부정("객관식 말고"·"빼고")으로 **하드 제외**된 유형이다
     * ([excludedKinds]).
     */
    val kindWeights: Map<QuestionKind, Int> = emptyMap(),
    /**
     * "서술형"(= 이 앱에서 말하는 생활 문장제, DESIGN 9.3) 선호 가중치.
     * 0이면 선호 없음. 문제팩에 문장제 전용 태그가 없어 [QuestionCatalog.isWordProblem]
     * (source_type=ai_inspired · source_note의 "문장제" 표기)을 기준으로 점수를 준다.
     */
    val wordProblemWeight: Int = 0,
    /** 문제 문장·단원·태그에서 찾을 자유 키워드. */
    val keywords: List<String> = emptyList(),
    /**
     * "분수·분자·분모 제외"처럼 부정 표현으로 하드 제외된 자유 키워드.
     * 이 단어가 문장·단원·태그에 든 문항은 출제 후보(scope)에서 아예 빠진다.
     * 일반 키워드로 두면 오히려 +50 가점이 붙는 반대 버그가 된다(2026-12-27).
     */
    val excludeKeywords: List<String> = emptyList(),
) {
    /**
     * 부정 표현으로 하드 제외된 난이도 태그(가중치 0).
     * [QuestionPicker]의 scope 필터에서 빼므로 보충·키워드 보너스 경로로도 되살아나지 않는다
     * (2026-12-27 뮤즈 리뷰 MEDIUM: 가중치 0만으로는 보충·키워드 +50에서 되살아났음).
     */
    val excludedDifficulties: Set<String>
        get() = difficultyWeights.filterValues { it <= 0 }.keys

    /** 부정 표현으로 하드 제외된 유형(가중치 0). [excludedDifficulties]와 같은 원칙. */
    val excludedKinds: Set<QuestionKind>
        get() = kindWeights.filterValues { it <= 0 }.keys

    val isEmpty: Boolean
        get() = grade == null && semester == null &&
            includeUnits.isEmpty() && excludeUnits.isEmpty() &&
            difficultyWeights.isEmpty() && kindWeights.isEmpty() &&
            wordProblemWeight == 0 && keywords.isEmpty() && excludeKeywords.isEmpty()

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
        "word=$wordProblemWeight",
        "keywords=${keywords.joinToString("|") { PromptCodec.enc(it) }}",
        "excludeKeywords=${excludeKeywords.joinToString("|") { PromptCodec.enc(it) }}",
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
            val excluded = excludedDifficulties
            val positive = difficultyWeights.filterValues { it > 0 }
            // 부정으로 제외된 난이도는 가중치 조정이 아니라 출제 자체에서 빠지는 하드 제외다.
            if (excluded.isNotEmpty()) {
                parts += "난이도 " + excluded.joinToString(", ") + " 제외(출제 안 함)"
            }
            if (positive.isNotEmpty()) {
                val uniform = positive.values.distinct().size == 1
                if (uniform && excluded.isEmpty()) {
                    parts += "난이도 전체"
                } else if (!uniform) {
                    val top = positive.entries.maxByOrNull { it.value }?.key
                    parts += "난이도 ${top ?: "?"} 위주"
                }
            }
        }
        if (kindWeights.isNotEmpty()) {
            val excluded = excludedKinds
            val preferred = kindWeights.filterValues { it > 0 }.keys
            if (excluded.isNotEmpty()) {
                parts += "유형 " + excluded.joinToString(", ") { kindLabel(it) } + " 제외(출제 안 함)"
            }
            if (preferred.isNotEmpty()) {
                parts += "유형 " + preferred.joinToString(", ") { kindLabel(it) } + " 선호"
            }
        }
        if (wordProblemWeight > 0) {
            parts += "문장제(서술형) 선호"
        }
        if (keywords.isNotEmpty()) {
            parts += "키워드 " + keywords.joinToString(", ")
        }
        if (excludeKeywords.isNotEmpty()) {
            parts += "제외 키워드 " + excludeKeywords.joinToString(", ") + " (출제 안 함)"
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
                    // 0 = "말고/빼고/않게" 부정으로 하드 제외된 태그(excludedDifficulties). 1..9 = 가중치.
                    tag to weight.coerceIn(0, 9)
                }.toMap()
            val kinds = fields["kinds"].orEmpty().split("|")
                .mapNotNull { entry ->
                    val idx = entry.indexOf(':')
                    if (idx <= 0) return@mapNotNull null
                    val kind = QuestionKind.entries.firstOrNull {
                        it.name == entry.substring(0, idx)
                    } ?: return@mapNotNull null
                    val weight = entry.substring(idx + 1).toIntOrNull() ?: return@mapNotNull null
                    // 0 = 부정으로 하드 제외된 유형(excludedKinds). 1..9 = 가중치.
                    kind to weight.coerceIn(0, 9)
                }.toMap()
            return QuestionPromptRules(
                grade = fields["grade"]?.toIntOrNull()?.takeIf { it in 1..6 },
                semester = fields["semester"]?.toIntOrNull()?.takeIf { it in 1..2 },
                includeUnits = list("include"),
                excludeUnits = list("exclude"),
                difficultyWeights = diffs,
                kindWeights = kinds,
                wordProblemWeight = fields["word"]?.toIntOrNull()?.coerceIn(0, 9) ?: 0,
                keywords = list("keywords"),
                excludeKeywords = list("excludeKeywords"),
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
 * 유형("객관식", "단답형", "단위칸"), 문장제("서술형"), 나머지 자유 키워드("받아올림" …)를 읽는다.
 * 단원 이름은 가장 긴 별칭부터 소비해 "곱셈구구"가 "곱셈"으로 중복 매칭되지 않는다.
 *
 * 뮤즈 리뷰 MEDIUM 1 반영(2026-12-27):
 * - 부정 표현("객관식 말고", "어렵지 않게", "쉬운 건 빼고")은 긍정 가중치로 세지 않는다.
 *   부정 대상은 가중치 0으로 두고 [QuestionPromptRules.excludedKinds]·
 *   [QuestionPromptRules.excludedDifficulties]로 **하드 제외**한다(2026-12-27 뮤즈 MEDIUM).
 * - 학기는 문장 전체가 아니라 등장 위치 기준으로 단원마다 적용한다
 *   ("1학기 덧셈, 2학기 곱셈구구"에서 덧셈과 뺄셈은 1학기, 곱셈구구는 2학기).
 * - "서술형"은 이 앱에서는 생활 문장제(DESIGN 9.3)다. 단답형 선호로 매핑하지 않고
 *   [QuestionPromptRules.wordProblemWeight]로 따로 담는다.
 */
object QuestionPromptParser {

    private val GRADE_REGEX = Regex(
        "(?:초등\\s*)?([1-6])\\s*학년|초\\s*([1-6])(?![0-9])",
    )
    private val SEMESTER_REGEX = Regex("([12])\\s*학기")

    // "어렵지 않게"·"쉽지 않아"처럼 부정어와 붙는 어간까지 포함한다(뮤즈 리뷰 MEDIUM 1).
    private val EASY_WORDS = listOf(
        "쉬움", "쉬운", "쉽게", "쉽지", "쉽고", "쉬워", "낮은 난이도", "기본 난이도", "하위",
    )
    private val HARD_WORDS = listOf(
        "어려움", "어려운", "어렵게", "어렵지", "어렵고", "어려워", "고난도", "높은 난이도",
        "심화", "상위",
    )
    private val MEDIUM_WORDS = listOf("보통", "중간 난이도", "중간")
    private val UNIFORM_WORDS = listOf("골고루", "섞어", "섞어서", "다양하게", "다양", "무작위", "랜덤")

    private val KIND_WORDS: Map<QuestionKind, List<String>> = mapOf(
        QuestionKind.CHOICE to listOf("객관식", "선택형", "4지선다", "보기형"),
        QuestionKind.SHORT to listOf("주관식", "단답형", "단답", "직접 입력", "직접입력", "입력형"),
        QuestionKind.UNIT_SPLIT to listOf("단위 칸", "단위칸", "단위 입력", "단위입력", "단위형", "칸 채우기"),
    )

    /**
     * "서술형"은 답을 길게 쓰는 문제가 아니라 생활 문장으로 상황을 제시하는 문장형 문제다
     * (DESIGN 9.3 — 사용자가 말한 "서술형"). 문제팩에는 문장제 전용 태그가 없으므로
     * [QuestionCatalog.isWordProblem]이 실제 필드(source_type=ai_inspired, source_note의
     * "문장제" 표기)로 판별한 문항에 가중치를 준다. 단답형(QuestionKind.SHORT) 선호가 아니다.
     */
    private val WORD_PROBLEM_WORDS = listOf("서술형", "문장형", "문장제", "생활 문장", "생활문장")

    // 단어 뒤(조사·지/건/것/문제 같은 3글자 이하 꼬리 포함)에 붙는 부정 표현.
    // "곱셈구구 빼고", "객관식 말고", "어렵지 않게", "쉬운 건 빼고"를 모두 잡는다.
    private val NEGATION_AFTER = Regex(
        "^\\s*(?:[가-힣]{1,3}\\s*)?" +
            "(?:은|는|이|가|을|를|도|과|와|지|한)?\\s*" +
            "(?:빼고|빼|제외|말고|없이|아니라|아니고|아닌|아녀|않게|않은|않고|않아|않지|않다|않" +
            "|싶지|싫|별로|안\\s*(?:돼|좋|써|해|나오게|나와|내|넣))",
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

    /** 부정 표현으로 시작하는 토큰은 일반 키워드(가점)가 되면 안 된다. */
    private val NEGATION_PREFIXES: List<String> = listOf(
        "제외", "빼고", "빼줘", "빼주세요", "말고", "없이", "나오지", "내지", "금지",
    )

    /**
     * 주제어가 아닌 서술어·연결어. "분수 나오는/들어간/포함된 문제 제외"에서
     * 이 단어들이 제외 키워드로 잡히면 엉뚱한 문항까지 빠진다(2026-12-27).
     * 저장된 규칙을 읽을 때도 이 집합만 걸러낸다.
     */
    internal val PREDICATE_WORDS: Set<String> = setOf(
        "나오는", "나온", "나오", "나옵니다", "나와서", "나오면",
        "들어간", "들어가는", "들어가", "포함된", "포함한", "포함",
        "관련된", "관련", "관한", "대한", "대해",
        "쓰인", "쓰는", "사용된", "사용한", "나타난", "나타나는", "등장하는", "등장한", "등장",
    )

    private val STOP_WORDS: Set<String> = setOf(
        "문제", "문항", "출제", "해줘", "해주세요", "해요", "좋아", "좋아요", "아이", "자녀", "우리",
        "학년", "학기", "단원", "난이도", "유형", "종류", "수준", "범위", "느낌", "정도",
        "쉬운", "쉬움", "쉽게", "어려운", "어려움", "어렵게", "보통", "중간", "고난도", "심화",
        "객관식", "주관식", "단답형", "단답", "선택형", "입력형", "서술형", "문장형", "문장제",
        "생활", "생활문장", "단위칸", "단위",
        "골고루", "섞어", "섞어서", "무작위", "랜덤", "다양", "다양하게", "전체", "모두",
        "위주", "위주로", "중심", "중심으로", "주로", "많이", "조금", "적게", "너무", "아주", "좀", "더",
        "빼고", "빼", "빼줘", "빼주세요", "제외", "제외해줘", "말고", "없이", "나오지", "내지", "금지", "아니라", "아니고", "아닌", "않게", "않고",
        "않아", "않지", "않다", "싶지", "별로", "그리고", "또는", "이나", "하고", "있는", "있는지", "없는",
        "배운", "배우지", "않은", "아직", "알맞은", "맞는", "맞춰", "맞춤", "설정",
        "초", "초등", "1학기", "2학기", "1학년", "2학년", "3학년", "4학년", "5학년", "6학년",
        "이", "가", "은", "는", "을", "를", "의", "에", "에서", "부터", "까지", "와", "과", "도", "만",
        "로", "으로", "요", "주세요", "해", "줘", "나", "나오게", "나와", "나와요", "내", "넣어",
    ) + PREDICATE_WORDS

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
        // 학기는 문장 전체에 고정하지 않고 등장 위치 기준으로 단원마다 적용한다.
        // "1학기 덧셈, 2학기 곱셈구구"처럼 절마다 학기가 바뀔 때 2학기 단원이 탈락하지 않는다.
        val semesterMentions = SEMESTER_REGEX.findAll(text)
            .map { it.range.first to it.groupValues[1].toInt() }
            .toList()
        val mentionedSemesters = semesterMentions.map { it.second }.distinct()
        // 문장 전체에 한 학기만 언급됐으면 그 학기를 하드 조건(semester)으로 둠;
        // 여러 학기가 섞이면 semester는 null이고 포함 단원 키(학기 포함)가 범위를 정한다.
        val semester = mentionedSemesters.singleOrNull()
        fun semesterAt(position: Int): Int? =
            semesterMentions.lastOrNull { it.first <= position }?.second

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
                // 이 위치에 가장 가깝게 앞서 나온 1·2학기 언급으로 그 단원의 학기를 스코핑한다.
                // 학기 언급이 없으면 학기별 동명 단원(길이 재기)은 둘 다 매칭한다.
                val localSemester = semesterAt(idx)
                val matchedUnits = if (localSemester != null) {
                    units.filter { it.semester == localSemester }
                } else {
                    units
                }
                if (matchedUnits.isEmpty()) continue
                consumedSpans += span
                if (isNegatedAfter(text, end)) {
                    matchedUnits.forEach { exclude += it.key }
                } else {
                    matchedUnits.forEach { include += it.key }
                }
            }
        }
        // 같은 단원이 포함·제외 양쪽에 걸리면 제외를 우선한다.
        exclude.forEach { include.remove(it) }
        val easyMention = mentions(text, EASY_WORDS)
        val hardMention = mentions(text, HARD_WORDS)
        val mediumMention = mentions(text, MEDIUM_WORDS)
        val hasUniform = containsAny(text, UNIFORM_WORDS)
        val baseDifficulty: Map<String, Int> = when {
            hasUniform || (easyMention.positive && hardMention.positive) ->
                mapOf("쉬움" to 1, "보통" to 1, "어려움" to 1)
            easyMention.positive -> mapOf("쉬움" to 4, "보통" to 2, "어려움" to 1)
            hardMention.positive -> mapOf("쉬움" to 1, "보통" to 2, "어려움" to 4)
            mediumMention.positive -> mapOf("쉬움" to 1, "보통" to 4, "어려움" to 1)
            else -> emptyMap()
        }
        val negatedDifficulties = buildSet {
            if (easyMention.negative) add("쉬움")
            if (hardMention.negative) add("어려움")
            if (mediumMention.negative) add("보통")
        }
        val difficultyWeights: Map<String, Int> = if (negatedDifficulties.isEmpty()) {
            baseDifficulty
        } else {
            // "어렵지 않게"·"쉬운 건 빼고": 부정 대상은 가중치 0(하드 제외 —
            // QuestionPromptRules.excludedDifficulties)으로 두고, 긍정 언급이 없으면
            // 나머지 둘을 가중치 2로 둠(부정 대상을 피하는 선호).
            val weights = (if (baseDifficulty.isEmpty()) {
                mapOf("쉬움" to 2, "보통" to 2, "어려움" to 2)
            } else {
                baseDifficulty
            }).toMutableMap()
            negatedDifficulties.forEach { weights[it] = 0 }
            weights
        }

        val kindWeights = linkedMapOf<QuestionKind, Int>()
        var hasNegatedKind = false
        for ((kind, words) in KIND_WORDS) {
            val mention = mentions(text, words)
            when {
                // "객관식 말고"처럼 부정이 붙으면 긍정보다 우선해 하드 제외(가중치 0)로 둠.
                // QuestionPicker가 kindWeights 0인 유형을 scope에서 아예 뺀다.
                mention.negative -> {
                    kindWeights[kind] = 0
                    hasNegatedKind = true
                }
                mention.positive -> kindWeights[kind] = 3
            }
        }
        // 세 유형을 다 긍정 언급했으면 선호 없음(골고루). 부정이 섞이면 그대로 둠.
        val effectiveKindWeights =
            if (!hasNegatedKind && kindWeights.values.count { it > 0 } >= 3) emptyMap() else kindWeights

        // "서술형" = 생활 문장제 선호(단답형 선호가 아님 — DESIGN 9.3, QuestionCatalog.isWordProblem).
        val wordProblemMention = mentions(text, WORD_PROBLEM_WORDS)
        val wordProblemWeight = if (wordProblemMention.positive && !wordProblemMention.negative) 3 else 0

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
        val excludeKeywords = extractExcludeKeywords(text, consumedSpans, aliasGroups.keys)
        val keywordRegex = Regex("[^\\p{L}\\p{N}]+")
        val keywords = stripped.split(keywordRegex)
            .map { stripTrailingParticle(it.trim()) }
            .filter { token ->
                token.length in 2..12 &&
                    token !in STOP_WORDS &&
                    !token.matches(Regex("^(?:(?:초|초등)?[1-6]|\\d+(?:학년|학기|번|개|분|점|문제))$")) &&
                    !containsAny(token, EASY_WORDS + HARD_WORDS + MEDIUM_WORDS + UNIFORM_WORDS) &&
                    token !in excludeKeywords &&
                    NEGATION_PREFIXES.none { token.startsWith(it) }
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
            wordProblemWeight = wordProblemWeight,
            keywords = keywords,
            excludeKeywords = excludeKeywords,
        )
    }

    /**
     * "분수·분자·분모 제외", "분수 문제 빼고", "분수는 말고"에서 제외 대상 토큰만 뽑는다.
     * 부정어 앞 같은 절(쉼표·마침표·세미콜론 경계)의 토큰 중 단원 별칭으로 이미
     * 소비된 구간·난이도/유형 단어·불용어를 빼고 남은 것이 제외 키워드다.
     */
    private fun extractExcludeKeywords(
        text: String,
        consumedSpans: List<IntRange>,
        aliasKeys: Set<String>,
    ): List<String> {
        val negation = Regex(
            "제외|빼고|빼줘|빼주세요|말고|없이|나오지\\s*않게|안\\s*나오게|내지\\s*마",
        )
        val kindWords = KIND_WORDS.values.flatten() + WORD_PROBLEM_WORDS
        val found = linkedSetOf<String>()
        for (match in negation.findAll(text)) {
            var clauseStart = maxOf(
                text.lastIndexOf('.', match.range.first - 1),
                text.lastIndexOf(';', match.range.first - 1),
                text.lastIndexOf('。', match.range.first - 1),
            ) + 1
            // 쉼표 나열("분수, 분자, 분모 제외")은 마지막 쉼표 뒤만 보면
            // 앞 토큰이 일반 키워드로 남아 +50 가점이 붙는다(제미나이 지적).
            // 부정어가 든 절에서 쉼표로 거슬러 올라가되, 앞 조각이
            // 불용어 없는 짧은 명사 나열일 때만 같은 제외 목록으로 본다.
            // "받아올림이 있는 문제, 분수 문제 빼고"의 앞 조각은
            // 있는·문제 같은 불용어를 품은 긍정 절이라 끌어오지 않는다.
            val segments = text.substring(clauseStart, match.range.first)
                .split(',')
            var keepFrom = segments.lastIndex
            while (keepFrom > 0) {
                val prevTokens = Regex("[\\p{L}\\p{N}]+")
                    .findAll(segments[keepFrom - 1])
                    .map { stripTrailingParticle(it.value.trim()) }
                    .toList()
                val bareList = prevTokens.isNotEmpty() &&
                    prevTokens.size <= 3 &&
                    prevTokens.none { it in STOP_WORDS }
                if (!bareList) break
                keepFrom--
            }
            if (keepFrom > 0) {
                clauseStart += segments.take(keepFrom)
                    .sumOf { it.length + 1 }
            }
            val clause = text.substring(clauseStart, match.range.first)
            // 절 안 토큰의 원본 위치를 알아야 단원 별칭 소비 구간을 건너뛸 수 있다.
            for (tokenMatch in Regex("[\\p{L}\\p{N}]+").findAll(clause)) {
                val token = stripTrailingParticle(tokenMatch.value.trim())
                val absStart = clauseStart + tokenMatch.range.first
                val absEnd = clauseStart + tokenMatch.range.last
                if (consumedSpans.any { it.first <= absEnd && absStart <= it.last }) continue
                if (token.length !in 2..12) continue
                if (token in STOP_WORDS || token.lowercase() in aliasKeys) continue
                if (containsAny(token, EASY_WORDS + HARD_WORDS + MEDIUM_WORDS + UNIFORM_WORDS)) continue
                if (containsAny(token, kindWords)) continue
                if (token.matches(Regex("^(?:(?:초|초등)?[1-6]|\\d+(?:학년|학기|번|개|분|점|문제))$"))) continue
                found += token
            }
        }
        return found.take(8)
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

    private data class Mention(val positive: Boolean, val negative: Boolean)

    /** 단어의 모든 등장을 부정어("말고/빼고/않게" 등)와 함께 분류한다. */
    private fun mentions(text: String, words: List<String>): Mention {
        var positive = false
        var negative = false
        for (word in words) {
            if (word.isEmpty()) continue
            var from = 0
            while (from <= text.length - word.length) {
                val idx = text.indexOf(word, from, ignoreCase = true)
                if (idx < 0) break
                val end = idx + word.length
                from = end
                if (isNegatedAfter(text, end)) negative = true else positive = true
            }
        }
        return Mention(positive, negative)
    }

    /** 단어 바로 뒤(짧은 꼬리 포함)에 부정 표현이 붙었는지. */
    private fun isNegatedAfter(text: String, end: Int): Boolean {
        val after = text.substring(end, minOf(text.length, end + 12))
        return NEGATION_AFTER.containsMatchIn(after)
    }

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
    /** 프롬프트 규칙에 맞는(하드 조건을 만족한 strict 후보) 문항 수. 규칙이 비어 있으면 -1, 아직 평가 전이면 -1. */
    val promptMatchedCount: Int = -1,
    /**
     * 마지막 출제에서 규칙 완화·폴백(또는 체크 범위 부족으로 적게 출제)을 썼는지.
     * 뮤즈 리뷰 MEDIUM 2: strict 후보 수만으로 "규칙 적용 중"이라고 과장하지 않기 위해
     * 실제 출제 결과를 함께 저장한다.
     */
    val promptFallbackUsed: Boolean = false,
    /** 이번 출제에서 하드 규칙 밖(완화·폴백)에서 고른 문항 수. */
    val promptFallbackCount: Int = 0,
    /** 이번 출제에 요청한 문항 수. */
    val promptRequestedCount: Int = 0,
    /** 이번 출제에서 실제로 고른 문항 수(체크 범위가 작으면 요청보다 적을 수 있음). */
    val promptServedCount: Int = 0,
) {
    val hasPrompt: Boolean get() = prompt.isNotBlank()

    /** 문항 탭 상단에 보여 줄 프롬프트 상태 문구. 프롬프트가 없으면 null. */
    fun promptStatusLabel(): String? = when (promptStatus) {
        QuestionPromptStatus.NONE -> null
        QuestionPromptStatus.PENDING ->
            "반영 대기 · 다음 문제풀기부터 새 프롬프트 규칙이 적용돼요."
        QuestionPromptStatus.APPLIED -> when {
            promptMatchedCount > 0 && !promptFallbackUsed ->
                "반영 완료 · 규칙 적용 중 (맞는 문항 ${promptMatchedCount}개)"
            promptMatchedCount > 0 -> {
                val strictServed = (promptServedCount - promptFallbackCount).coerceAtLeast(0)
                val shortfall = (promptRequestedCount - promptServedCount).coerceAtLeast(0)
                val sb = StringBuilder("반영 완료 · 규칙에 맞는 문항 ${promptMatchedCount}개")
                sb.append(" · 이번 출제 규칙대로 ${strictServed}문항")
                if (promptFallbackCount > 0) {
                    sb.append(", 완화·폴백 ${promptFallbackCount}문항")
                }
                if (shortfall > 0) {
                    sb.append(", 체크 범위 부족으로 ${shortfall}문항 적게 출제")
                }
                sb.toString()
            }
            promptMatchedCount == 0 -> {
                val served = if (promptRequestedCount > 0) {
                    " (요청 ${promptRequestedCount}문항 중 ${promptServedCount}문항 출제)"
                } else {
                    ""
                }
                "반영 완료 · 규칙에 맞는 문항이 없어 폴백으로 출제돼요$served"
            }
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
        "fallbackUsed=$promptFallbackUsed",
        "fallbackCount=$promptFallbackCount",
        "requestedCount=$promptRequestedCount",
        "servedCount=$promptServedCount",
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
            val promptText = PromptCodec.dec(fields["prompt"].orEmpty())
            val storedRules = QuestionPromptRules.deserialize(
                PromptCodec.dec(fields["rules"].orEmpty()),
            )
            // 구버전 파서가 "분수 제외"를 일반 키워드(가점)로 저장한 반영 대기
            // 규칙은 프롬프트 원문으로 다시 해석해 제외 키워드로 바로잡는다.
            // 구버전 파서가 "나오는"에서 떼어낸 "나오" 같은 서술어를 키워드로
            // 저장한 규칙은 읽을 때 불용어를 걸러 바로잡는다(2026-12-27).
            val cleanedRules = storedRules.copy(
                keywords = storedRules.keywords
                    .filterNot { it in QuestionPromptParser.PREDICATE_WORDS },
                excludeKeywords = storedRules.excludeKeywords
                    .filterNot { it in QuestionPromptParser.PREDICATE_WORDS },
            )
            val rules = if (promptText.isNotBlank() &&
                storedRules.excludeKeywords.isEmpty() &&
                storedRules.keywords.any { keyword ->
                    listOf("제외", "빼고", "빼줘", "말고", "나오지", "내지")
                        .any { keyword.startsWith(it) }
                }
            ) {
                QuestionPromptParser.parse(promptText)
            } else {
                cleanedRules
            }
            return QuestionSettings(
                checkedUnits = list("units"),
                difficultyTags = list("difficulties"),
                prompt = promptText,
                rules = rules,
                promptStatus = QuestionPromptStatus.parse(fields["status"]),
                promptSavedAtMs = fields["savedAtMs"]?.toLongOrNull() ?: 0L,
                promptAppliedAtMs = fields["appliedAtMs"]?.toLongOrNull() ?: 0L,
                promptMatchedCount = fields["matchedCount"]?.toIntOrNull() ?: -1,
                promptFallbackUsed = fields["fallbackUsed"]?.toBooleanStrictOrNull() ?: false,
                promptFallbackCount = fields["fallbackCount"]?.toIntOrNull() ?: 0,
                promptRequestedCount = fields["requestedCount"]?.toIntOrNull() ?: 0,
                promptServedCount = fields["servedCount"]?.toIntOrNull() ?: 0,
            )
        }
    }
}

/**
 * 프롬프트 본문의 결정론적 해시(16자리 hex).
 * 자녀 기기가 기록하는 `question_settings_applied`와 부모 화면이 보고 있는
 * 프롬프트가 같은 프롬프트인지 비교하는 데 쓴다(뮤즈 리뷰 HIGH 1).
 */
object QuestionPromptHash {
    fun of(prompt: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(prompt.trim().toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}

/**
 * 자녀 기기가 Firestore에 남기는 "이 프롬프트를 실제 출제에 적용했다" 기록.
 *
 * 뮤즈 리뷰 HIGH 1: 종전에는 자녀 기기가 `publishChildPolicy`로 APPLIED를 올리려 했지만
 * FamilyAuth의 부모 전용 가드에 막혀 부모 기기에 도달하지 못했다.
 * `firestore.rules` 변경 없이, 자녀 기기가 이미 write할 수 있고 가족 구성원이 읽을 수 있는
 * `families/{fid}/attempts/{id}` 문서에 `question_settings_applied` 맵으로 기록하고
 * 부모 기기가 이를 읽어 로컬 PENDING 상태에 병합한다.
 */
data class QuestionAppliedMarker(
    val childId: String,
    val promptHash: String,
    val appliedAtMs: Long,
    val matchedCount: Int,
    val fallbackUsed: Boolean,
    val fallbackCount: Int,
    val requestedCount: Int,
    val servedCount: Int,
    val summary: String,
) {
    /** `attempts` 문서 안 `question_settings_applied` 맵 필드. */
    fun toMap(): Map<String, Any> = mapOf(
        "promptHash" to promptHash,
        "appliedAt" to appliedAtMs,
        "matchedCount" to matchedCount.toLong(),
        "fallbackUsed" to fallbackUsed,
        "fallbackCount" to fallbackCount.toLong(),
        "requestedCount" to requestedCount.toLong(),
        "servedCount" to servedCount.toLong(),
        "summary" to summary.take(200),
    )

    fun serialize(): String = listOf(
        "child=${PromptCodec.enc(childId)}",
        "hash=$promptHash",
        "appliedAt=$appliedAtMs",
        "matched=$matchedCount",
        "fallback=$fallbackUsed",
        "fallbackCount=$fallbackCount",
        "requested=$requestedCount",
        "served=$servedCount",
        "summary=${PromptCodec.enc(summary)}",
    ).joinToString("\n")

    companion object {
        fun fromMap(childId: String, raw: Any?): QuestionAppliedMarker? {
            val map = raw as? Map<*, *> ?: return null
            val hash = (map["promptHash"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            fun num(key: String): Long = (map[key] as? Number)?.toLong() ?: 0L
            return QuestionAppliedMarker(
                childId = childId,
                promptHash = hash,
                appliedAtMs = num("appliedAt"),
                matchedCount = num("matchedCount").toInt(),
                fallbackUsed = map["fallbackUsed"] as? Boolean ?: false,
                fallbackCount = num("fallbackCount").toInt(),
                requestedCount = num("requestedCount").toInt(),
                servedCount = num("servedCount").toInt(),
                summary = (map["summary"] as? String).orEmpty(),
            )
        }

        fun deserialize(raw: String?): QuestionAppliedMarker? {
            if (raw.isNullOrBlank()) return null
            val fields = raw.split("\n").mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
            }.toMap()
            val childId = PromptCodec.dec(fields["child"].orEmpty())
            val hash = fields["hash"].orEmpty()
            if (childId.isBlank() || hash.isBlank()) return null
            return QuestionAppliedMarker(
                childId = childId,
                promptHash = hash,
                appliedAtMs = fields["appliedAt"]?.toLongOrNull() ?: 0L,
                matchedCount = fields["matched"]?.toIntOrNull() ?: -1,
                fallbackUsed = fields["fallback"]?.toBooleanStrictOrNull() ?: false,
                fallbackCount = fields["fallbackCount"]?.toIntOrNull() ?: 0,
                requestedCount = fields["requested"]?.toIntOrNull() ?: 0,
                servedCount = fields["served"]?.toIntOrNull() ?: 0,
                summary = PromptCodec.dec(fields["summary"].orEmpty()),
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
     *
     * [appliedMarker]가 있고 새 문장의 해시가 이미 적용된 해시와 같으면(예: 되돌렸거나
     * 부모의 자동저장이 같은 프롬프트를 다시 올리는 경우) 다시 PENDING으로 덮지 않고
     * 이전 APPLIED 결과를 유지한다.
     */
    fun withPrompt(
        current: QuestionSettings,
        newPrompt: String,
        catalog: List<QuestionUnitInfo>,
        nowMs: Long,
        appliedMarker: QuestionAppliedMarker? = null,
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
                promptFallbackUsed = false,
                promptFallbackCount = 0,
                promptRequestedCount = 0,
                promptServedCount = 0,
            )
        }
        val rules = QuestionPromptParser.parse(trimmed, catalog)
        val pending = current.copy(
            prompt = trimmed,
            rules = rules,
            promptStatus = QuestionPromptStatus.PENDING,
            promptSavedAtMs = nowMs,
            promptAppliedAtMs = 0L,
            promptMatchedCount = -1,
            promptFallbackUsed = false,
            promptFallbackCount = 0,
            promptRequestedCount = 0,
            promptServedCount = 0,
        )
        return mergeRemoteApplied(pending, appliedMarker)
    }

    /**
     * 출제 선정이 프롬프트 규칙을 문제팩에 적용했을 때 호출한다.
     * "반영 대기" 상태일 때만 "반영 완료"로 바꾸고, 규칙이 비어 있으면 matchedCount를 -1로 둔다.
     * strict 후보 수([result.ruleMatchedCount])와 함께, 실제 출제에서 규칙 완화·폴백을
     * 썼는지와 몇 문항을 썼는지도 저장해 상태 문구가 과장되지 않게 한다(MEDIUM 2).
     */
    fun markApplied(
        current: QuestionSettings,
        result: QuestionPickResult,
        nowMs: Long,
    ): QuestionSettings {
        if (current.promptStatus != QuestionPromptStatus.PENDING) return current
        val hasRules = !current.rules.isEmpty
        return current.copy(
            promptStatus = QuestionPromptStatus.APPLIED,
            promptAppliedAtMs = nowMs,
            promptMatchedCount = if (hasRules) result.ruleMatchedCount.coerceAtLeast(0) else -1,
            promptFallbackUsed = hasRules && result.usedFallback,
            promptFallbackCount = if (hasRules) result.fallbackPickedCount.coerceAtLeast(0) else 0,
            promptRequestedCount = result.requestedCount.coerceAtLeast(0),
            promptServedCount = result.questions.size,
        )
    }

    /**
     * 자녀 기기가 기록한 `question_settings_applied`를 부모 쪽 로컬 설정에 병합한다.
     * 프롬프트 해시가 같고 아직 PENDING(또는 더 오래된 APPLIED)일 때만 APPLIED로 올린다.
     * 체크 단원·난이도·프롬프트 문장은 로컬 값을 그대로 둔다.
     */
    fun mergeRemoteApplied(
        current: QuestionSettings,
        marker: QuestionAppliedMarker?,
    ): QuestionSettings {
        if (marker == null || current.prompt.isBlank()) return current
        if (QuestionPromptHash.of(current.prompt) != marker.promptHash) return current
        val hasRules = !current.rules.isEmpty
        val applied = current.copy(
            promptStatus = QuestionPromptStatus.APPLIED,
            promptAppliedAtMs = maxOf(current.promptAppliedAtMs, marker.appliedAtMs),
            promptMatchedCount = if (hasRules) marker.matchedCount.coerceAtLeast(0) else -1,
            promptFallbackUsed = marker.fallbackUsed,
            promptFallbackCount = marker.fallbackCount.coerceAtLeast(0),
            promptRequestedCount = marker.requestedCount.coerceAtLeast(0),
            promptServedCount = marker.servedCount.coerceAtLeast(0),
        )
        return when {
            current.promptStatus == QuestionPromptStatus.PENDING -> applied
            current.promptStatus == QuestionPromptStatus.APPLIED &&
                marker.appliedAtMs > current.promptAppliedAtMs -> applied
            else -> current
        }
    }

    /**
     * Firestore `rewardSettings.question_settings`로 내려온 설정을 로컬에 반영할 때
     * (자녀 기기·다른 부모 기기 공통) 반영 상태를 합친다.
     * 같은 프롬프트인데 원격이 PENDING이면 이미 APPLIED인 로컬 상태를 되돌리지 않는다
     * (부모 자동저장이 같은 question_settings를 다시 올려도 자녀 로컬이 PENDING으로
     * 되덮이지 않게 — 뮤즈 리뷰 HIGH 1).
     */
    fun mergeIncomingPolicy(
        local: QuestionSettings,
        remote: QuestionSettings,
    ): QuestionSettings {
        val samePrompt = remote.prompt == local.prompt && remote.prompt.isNotBlank()
        if (!samePrompt) return remote
        if (local.promptStatus == QuestionPromptStatus.APPLIED &&
            (remote.promptStatus == QuestionPromptStatus.PENDING ||
                (remote.promptStatus == QuestionPromptStatus.APPLIED &&
                    remote.promptAppliedAtMs < local.promptAppliedAtMs))
        ) {
            return remote.copy(
                promptStatus = QuestionPromptStatus.APPLIED,
                promptAppliedAtMs = maxOf(local.promptAppliedAtMs, remote.promptAppliedAtMs),
                promptMatchedCount = local.promptMatchedCount,
                promptFallbackUsed = local.promptFallbackUsed,
                promptFallbackCount = local.promptFallbackCount,
                promptRequestedCount = local.promptRequestedCount,
                promptServedCount = local.promptServedCount,
            )
        }
        return remote
    }

    /** APPLIED 상태를 자녀가 기록할 마커로 바꾼다. APPLIED가 아니면 null. */
    fun appliedMarker(
        settings: QuestionSettings,
        childId: String,
        catalog: List<QuestionUnitInfo> = emptyList(),
    ): QuestionAppliedMarker? {
        if (settings.prompt.isBlank() || settings.promptStatus != QuestionPromptStatus.APPLIED) {
            return null
        }
        return QuestionAppliedMarker(
            childId = childId,
            promptHash = QuestionPromptHash.of(settings.prompt),
            appliedAtMs = settings.promptAppliedAtMs,
            matchedCount = settings.promptMatchedCount,
            fallbackUsed = settings.promptFallbackUsed,
            fallbackCount = settings.promptFallbackCount,
            requestedCount = settings.promptRequestedCount,
            servedCount = settings.promptServedCount,
            summary = settings.rules.summary(catalog).take(200),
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
