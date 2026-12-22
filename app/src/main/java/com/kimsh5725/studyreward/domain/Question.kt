package com.kimsh5725.studyreward.domain

/** Subject is a field from day one so English can be added without a schema change. */
enum class Subject { MATH, ENGLISH }

enum class QuestionSource { TEMPLATE, EXTERNAL }

enum class RightsStatus { NOT_APPLICABLE, PENDING, CONFIRMED, REJECTED }

enum class QuestionLifecycle { DRAFT, AUTO_VERIFIED, REVIEWED, ACTIVE, RETIRED }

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
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(grade in 1..12) { "grade out of range" }
        require(difficulty in 1..10) { "difficulty out of range" }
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
        if (source == QuestionSource.EXTERNAL) {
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
            QuestionSource.EXTERNAL -> rightsStatus == RightsStatus.CONFIRMED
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
