package com.kimsh5725.studyreward.domain

/** Subject is a field from day one so English can be added without a schema change. */
enum class Subject { MATH, ENGLISH }

/**
 * Where a question came from (DESIGN 9.8, parent-only tag).
 * The wire names are the `source_type` values in problem-pack JSON.
 * This tag is shown only in parent mode; child screens must never render it.
 */
enum class QuestionSource(val wireName: String) {
    TEMPLATE("template"),
    EXTERNAL_LICENSED("external_licensed"),
    AI_INSPIRED("ai_inspired"),
}

enum class RightsStatus { NOT_APPLICABLE, PENDING, CONFIRMED, REJECTED }

enum class QuestionLifecycle { DRAFT, AUTO_VERIFIED, REVIEWED, ACTIVE, RETIRED }

/** How the child answers: pick one, type a short answer, or fill unit boxes. */
enum class QuestionKind { CHOICE, SHORT, UNIT_SPLIT }

/**
 * Unit-split grading policy from the pack's top-level `gradingPolicy`.
 * Defaults are the pack-math-g2-01 policy agreed in the group chat:
 * only the standard normalized form is correct, an equivalent but
 * un-normalized input (e.g. 1시간 90분 for 2시간 30분) gets a carry hint
 * instead of an immediate wrong mark, leading zeros are allowed, an
 * all-blank submission is blocked, and a single blank box counts as 0.
 */
data class GradingPolicy(
    val allowEquivalentCarry: Boolean = false,
    val carryHint: Boolean = true,
    val trimLeadingZeros: Boolean = true,
    val allBlankAction: String = "block",
    val singleBlankAsZero: Boolean = true,
)

/** One unit box of a unit-split answer, e.g. label "시간" answer "15". */
data class UnitField(val label: String, val answer: String) {
    init {
        require(label.isNotBlank()) { "unit label must not be blank" }
        require(answer.isNotBlank()) { "unit answer must not be blank" }
    }
}

/**
 * Common question schema for template-generated and external questions.
 *
 * Quality gate (DESIGN 9.8): a question may be used for reward-bearing
 * quizzes only when it is ACTIVE, independently verified, its worked
 * solution ends at the answer, and (for external questions) rights are
 * confirmed. Anything else is practice-only or discarded.
 */
data class Question(
    val id: String,
    val subject: Subject,
    val grade: Int,
    /** Topic/unit name, e.g. "덧셈과 뺄셈". */
    val unit: String,
    /** Declared difficulty; calibrated later from real answer rates. */
    val difficulty: Int,
    val prompt: String,
    val choices: List<String> = emptyList(),
    val answer: String,
    /** Step-by-step solution; the last step must end at [answer]. */
    val solutionSteps: List<String>,
    val source: QuestionSource,
    val rightsStatus: RightsStatus = RightsStatus.NOT_APPLICABLE,
    val lifecycle: QuestionLifecycle = QuestionLifecycle.DRAFT,
    /** True only after an independent recomputation matched the answer. */
    val independentlyVerified: Boolean = false,
    /** Problem pack this question belongs to, e.g. "pack-math-g2-01". */
    val packId: String = "",
    /** Pack level 1..5 (separate from the finer-grained [difficulty]). */
    val level: Int = 1,
    val kind: QuestionKind = QuestionKind.SHORT,
    /** Unit boxes for [QuestionKind.UNIT_SPLIT], e.g. [시간][분]. */
    val unitFields: List<UnitField> = emptyList(),
    /** Parent-only provenance note (source/license for external, origin for AI). */
    val sourceNote: String? = null,
    /** Pack-level unit-split grading policy (top-level `gradingPolicy`). */
    val gradingPolicy: GradingPolicy = GradingPolicy(),
    /** Semester tag 1|2, or 0 when the pack does not declare one. */
    val semester: Int = 0,
    /**
     * Curriculum unit code, e.g. "2-1-01". Not unique on its own
     * (곱셈구구/나눗셈 기초 share 2-2-02), so unit selection keys on
     * [unit] name, never on this code alone.
     */
    val unitCode: String = "",
    /** 쉬움(level 1~2) · 보통(3) · 어려움(4~5). */
    val difficultyTag: String = "",
    val tags: List<String> = emptyList(),
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(grade in 1..12) { "grade out of range" }
        require(difficulty in 1..10) { "difficulty out of range" }
        require(level in 1..5) { "level out of range" }
        require(prompt.isNotBlank()) { "prompt must not be blank" }
        require(answer.isNotBlank()) { "answer must not be blank" }
        require(solutionSteps.isNotEmpty()) { "solution steps required" }
        if (choices.isNotEmpty()) {
            require(choices.size >= 2) { "multiple choice needs at least 2 choices" }
            require(choices.distinct().size == choices.size) { "choices must be unique" }
            require(choices.count { it == answer } == 1) {
                "exactly one choice must be the answer"
            }
        }
        if (kind == QuestionKind.CHOICE) {
            require(choices.isNotEmpty()) { "choice question needs choices" }
        }
        if (kind == QuestionKind.UNIT_SPLIT) {
            require(unitFields.size >= 2) { "unit-split needs at least 2 unit fields" }
        }
        if (source == QuestionSource.EXTERNAL_LICENSED) {
            require(rightsStatus != RightsStatus.NOT_APPLICABLE) {
                "external questions must record a rights status"
            }
        }
    }

    val solutionEndsAtAnswer: Boolean
        get() = solutionSteps.last().trim().endsWith(answer.trim())

    val rightsCleared: Boolean
        get() = when (source) {
            QuestionSource.TEMPLATE -> true
            QuestionSource.AI_INSPIRED -> true
            QuestionSource.EXTERNAL_LICENSED -> rightsStatus == RightsStatus.CONFIRMED
        }

    /** Eligible for reward-bearing quizzes; otherwise practice-only. */
    val isRewardEligible: Boolean
        get() = lifecycle == QuestionLifecycle.ACTIVE &&
            independentlyVerified &&
            solutionEndsAtAnswer &&
            rightsCleared
}

/** Import path shared by template generation and external question banks. */
interface QuestionImporter {
    fun import(): List<Question>
}
