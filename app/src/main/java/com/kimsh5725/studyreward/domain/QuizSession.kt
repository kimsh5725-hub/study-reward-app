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

    fun answerFirst(questionId: String, answer: String) {
        require(questions.any { it.id == questionId }) { "unknown question: $questionId" }
        firstAnswers[questionId] = answer
    }

    fun answerRetry(questionId: String, answer: String) {
        require(questions.any { it.id == questionId }) { "unknown question: $questionId" }
        retryAnswers[questionId] = answer
    }

    fun firstAnswer(questionId: String): String? = firstAnswers[questionId]

    fun retryAnswer(questionId: String): String? = retryAnswers[questionId]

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
                val parts = submitted.split('|')
                if (parts.size != question.unitFields.size) return false
                return question.unitFields.indices.all { index ->
                    normalize(parts[index]) == normalize(question.unitFields[index].answer)
                }
            }
            return normalize(submitted) == normalize(question.answer)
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
