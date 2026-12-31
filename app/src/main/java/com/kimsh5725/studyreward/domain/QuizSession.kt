package com.kimsh5725.studyreward.domain

import kotlin.math.roundToInt

/**
 * One local quiz run: first pass over every question, then an optional
 * retry pass over the wrong ones.
 *
 * Scoring (DESIGN 9.4): the score is 0..100. A question answered right on
 * the first pass earns its full share; a question fixed on retry earns
 * half its share. The score is never exposed before the retry decision,
 * so [wrongQuestions] reveals only which questions to retry, not points.
 */
class QuizSession(val questions: List<Question>) {

    init {
        require(questions.isNotEmpty()) { "quiz needs at least one question" }
        require(questions.distinctBy { it.id }.size == questions.size) {
            "question ids must be unique in a session"
        }
    }

    private val firstAnswers = mutableMapOf<String, String>()
    private val retryAnswers = mutableMapOf<String, String>()

    // 18 (2026-12-31 정정): 이동(다음 문제)만으로는 잠그지 않는다.
    // 최종 제출 전에는 이전 문제로 돌아가 고칠 수 있고, 1회차
    // 채점이 시작될 때 세션 단위로 한 번에 잠근다. 채점 후
    // 재도전 중 돌아와도 1회차 답·점수·보상은 바뀌지 않는다.
    private var firstPassLocked = false
    private val submittedFirst = mutableSetOf<String>()
    private val submittedRetry = mutableSetOf<String>()

    /** Half-typed/draft answer; ignored once submitted. */
    fun answerFirst(questionId: String, answer: String) {
        require(questions.any { it.id == questionId }) { "unknown question: $questionId" }
        if (firstPassLocked) return
        firstAnswers[questionId] = answer
    }

    fun answerRetry(questionId: String, answer: String) {
        require(questions.any { it.id == questionId }) { "unknown question: $questionId" }
        if (questionId in submittedRetry) return
        retryAnswers[questionId] = answer
    }

    /** Record only; moving on does not lock (18). */
    fun submitFirst(questionId: String, answer: String) {
        answerFirst(questionId, answer)
    }

    /** Lock the whole first pass at grading time (18). */
    fun lockFirstPass() {
        firstPassLocked = true
        submittedFirst.addAll(questions.map { it.id })
    }

    fun isFirstPassLocked(): Boolean = firstPassLocked

    fun submitRetry(questionId: String, answer: String) {
        answerRetry(questionId, answer)
        submittedRetry.add(questionId)
    }

    fun isFirstSubmitted(questionId: String): Boolean =
        firstPassLocked

    fun isRetrySubmitted(questionId: String): Boolean =
        questionId in submittedRetry

    fun submittedFirstIds(): Set<String> = submittedFirst.toSet()

    fun submittedRetryIds(): Set<String> = submittedRetry.toSet()

    /** Draft restore only: re-apply answers and their locks. */
    fun restoreFirst(questionId: String, answer: String, submitted: Boolean) {
        require(questions.any { it.id == questionId }) { "unknown question: $questionId" }
        firstAnswers[questionId] = answer
        // 구버전 draft의 문항별 submitted는 이동 잠금이라 무시한다.
        // 채점 후 복원은 호출자가 retryPhase로 lockFirstPass() 한다.
        @Suppress("UNUSED_EXPRESSION") submitted
    }

    fun restoreRetry(questionId: String, answer: String, submitted: Boolean) {
        require(questions.any { it.id == questionId }) { "unknown question: $questionId" }
        retryAnswers[questionId] = answer
        if (submitted) submittedRetry.add(questionId)
    }

    fun firstAnswer(questionId: String): String? = firstAnswers[questionId]

    fun retryAnswer(questionId: String): String? = retryAnswers[questionId]

    /** Copies for draft (임시저장) persistence; restore via answer*. */
    fun firstAnswersSnapshot(): Map<String, String> = firstAnswers.toMap()

    fun retryAnswersSnapshot(): Map<String, String> = retryAnswers.toMap()

    /** Questions wrong (or unanswered) on the first pass, in quiz order. */
    fun wrongQuestions(): List<Question> =
        questions.filter { !isCorrect(it, firstAnswers[it.id]) }

    data class Result(
        /** Final score 0..100, retry fixes counted at half share. */
        val score: Int,
        val firstCorrect: Int,
        val retryCorrect: Int,
        val total: Int,
    )

    fun result(): Result {
        var firstCorrect = 0
        var retryCorrect = 0
        for (question in questions) {
            if (isCorrect(question, firstAnswers[question.id])) {
                firstCorrect++
            } else if (isCorrect(question, retryAnswers[question.id])) {
                retryCorrect++
            }
        }
        val share = 100.0 / questions.size
        val score = (firstCorrect * share + retryCorrect * share * 0.5).roundToInt()
        return Result(
            score = score.coerceIn(0, 100),
            firstCorrect = firstCorrect,
            retryCorrect = retryCorrect,
            total = questions.size,
        )
    }

    companion object {
        /**
         * Answer check tolerant of typing differences: surrounding/internal
         * whitespace and thousands separators are ignored, and numeric
         * answers compare by value ("7.0" == "7").
         *
         * Unit-split answers are submitted as parts joined with "|"
         * (e.g. "15|30") and compared box by box against [Question.unitFields],
         * so "15시간 30분" vs "15.5시간" style notation cannot misgrade.
         * A joined free-form answer matching [Question.answer] also counts.
         */
        fun isCorrect(question: Question, submitted: String?): Boolean {
            if (submitted.isNullOrBlank()) return false
            if (question.kind == QuestionKind.UNIT_SPLIT && submitted.contains('|')) {
                val parts = resolvedParts(question, submitted) ?: return false
                val exact = question.unitFields.indices.all { index ->
                    boxEquals(question, parts[index], question.unitFields[index].answer)
                }
                if (exact) return true
                // Equivalent but un-normalized (1시간 90분): only correct
                // when the pack policy explicitly allows equivalent carry.
                return question.gradingPolicy.allowEquivalentCarry &&
                    isEquivalent(question, parts)
            }
            return normalize(submitted) == normalize(question.answer)
        }

        /**
         * True when a unit-split input is equivalent in total value but not
         * in standard normalized form, and the policy asks for a carry hint
         * instead of an immediate wrong mark. The UI shows the hint and
         * does not record the attempt yet.
         */
        fun needsCarryHint(question: Question, submitted: String?): Boolean {
            if (question.kind != QuestionKind.UNIT_SPLIT) return false
            if (submitted.isNullOrBlank() || !submitted.contains('|')) return false
            val policy = question.gradingPolicy
            if (!policy.carryHint || policy.allowEquivalentCarry) return false
            if (isCorrect(question, submitted)) return false
            val parts = resolvedParts(question, submitted) ?: return false
            return isEquivalent(question, parts)
        }

        /** True when every unit box is blank (policy: block submission). */
        fun isAllBlankUnitInput(submitted: String?): Boolean =
            submitted != null && submitted.contains('|') &&
                submitted.split('|').all { it.isBlank() }

        /**
         * Applies the blank-box policy: all blank -> null (blocked);
         * a single blank box counts as 0 when the policy allows it,
         * otherwise null. Returns trimmed parts, or null if unusable.
         */
        private fun resolvedParts(question: Question, submitted: String): List<String>? {
            val parts = submitted.split('|').map { it.trim() }
            if (parts.size != question.unitFields.size) return null
            val blankCount = parts.count { it.isEmpty() }
            if (blankCount == parts.size) return null
            if (blankCount > 0 && !question.gradingPolicy.singleBlankAsZero) return null
            return parts.map { it.ifEmpty { "0" } }
        }

        private fun boxEquals(question: Question, submitted: String, answer: String): Boolean =
            if (question.gradingPolicy.trimLeadingZeros) {
                normalize(submitted) == normalize(answer)
            } else {
                submitted.trim() == answer.trim()
            }

        /** Adjacent-unit conversion factors, e.g. 시간->분 is 60. */
        private fun carryFactor(fromLabel: String, toLabel: String): Double? =
            when (fromLabel.trim() to toLabel.trim()) {
                "일" to "시간" -> 24.0
                "시간" to "분" -> 60.0
                "분" to "초" -> 60.0
                "km" to "m" -> 1000.0
                "m" to "cm" -> 100.0
                "cm" to "mm" -> 10.0
                "kg" to "g" -> 1000.0
                "L" to "mL" -> 1000.0
                "l" to "ml" -> 1000.0
                else -> null
            }

        /** Total value in the smallest unit, or null if a factor is unknown. */
        private fun totalInSmallestUnit(
            question: Question,
            values: List<String>,
        ): Double? {
            var total = 0.0
            for (index in values.indices) {
                val value = values[index].replace(",", "").toDoubleOrNull() ?: return null
                var scale = 1.0
                for (step in index until values.size - 1) {
                    val factor = carryFactor(
                        question.unitFields[step].label,
                        question.unitFields[step + 1].label,
                    ) ?: return null
                    scale *= factor
                }
                total += value * scale
            }
            return total
        }

        private fun isEquivalent(question: Question, parts: List<String>): Boolean {
            val submittedTotal = totalInSmallestUnit(question, parts) ?: return false
            val answerTotal = totalInSmallestUnit(
                question,
                question.unitFields.map { it.answer },
            ) ?: return false
            return kotlin.math.abs(submittedTotal - answerTotal) < 1e-9
        }

        fun normalize(raw: String): String {
            val compact = raw.trim().lowercase()
                .replace(" ", "")
                .replace(",", "")
            val number = compact.toDoubleOrNull() ?: return compact
            return if (number == number.toLong().toDouble()) {
                number.toLong().toString()
            } else {
                number.toString()
            }
        }
    }
}
