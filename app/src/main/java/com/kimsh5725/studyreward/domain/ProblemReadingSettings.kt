package com.kimsh5725.studyreward.domain

/**
 * Read-the-problem-aloud (TTS) settings (2026-12-23 user request).
 *
 * Each problem gets a speaker button that reads the problem text and
 * its choices with Android TTS; replay and stop are always available.
 * Confirmed 2026-12-23: always speaker-button only — a problem is
 * never read automatically when shown, and there is no off setting.
 * Only the speech rate is a parent-mode setting; the child cannot
 * change it. Reading a problem aloud never affects
 * score or reward — it is separate from the bonus for the child
 * reading their own solution aloud.
 */
data class ProblemReadingSettings(
    val speechRate: Float = 1.0f,
) {

    init {
        require(speechRate in MIN_SPEECH_RATE..MAX_SPEECH_RATE) {
            "speechRate must be in $MIN_SPEECH_RATE..$MAX_SPEECH_RATE"
        }
    }

    /** The speaker button is always shown for a problem. */
    val buttonVisible: Boolean get() = true

    /** A newly shown problem never starts reading itself. */
    val autoReadOnShow: Boolean get() = false

    companion object {
        const val MIN_SPEECH_RATE = 0.5f
        const val MAX_SPEECH_RATE = 2.0f

        /**
         * Problem text rewritten so TTS speaks math symbols as words
         * instead of skipping or misreading them.
         */
        fun spokenText(problemText: String): String = problemText
            // Fractions first: 3/4 -> "4분의 3" (before any "/" rule).
            .replace(Regex("(\\d+)\\s*/\\s*(\\d+)")) { m ->
                "${m.groupValues[2]}분의 ${m.groupValues[1]}"
            }
            .replace("*", " 곱하기 ")
            .replace("×", " 곱하기 ")
            .replace("÷", " 나누기 ")
            .replace("=", " 는 ")
            .replace("+", " 더하기 ")
            .replace("−", " 빼기 ")
            .replace("-", " 빼기 ")
            .replace("(", " 괄호 열고 ")
            .replace(")", " 괄호 닫고 ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}