package com.kimsh5725.studyreward.data

import com.kimsh5725.studyreward.domain.QuestionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProblemPackLoaderTest {
    private fun pack(unitFields: String, extra: String = ""): String =
        """
        {"questions":[{
          "id":"t1","grade":2,"kind":"unit_split",
          "prompt":"2시간 30분은 몇 시간 몇 분일까요?",
          "answer":"2시간 30분",
          "unitFields":$unitFields $extra,
          "solutionSteps":["정답은 2시간 30분"]
        }]}
        """.trimIndent()

    @Test
    fun objectUnitFieldsParse() {
        val questions = ProblemPackLoader.parse(
            pack("""[{"label":"시간","answer":"2"},{"label":"분","answer":"30"}]"""),
        )
        assertEquals(1, questions.size)
        assertEquals(QuestionKind.UNIT_SPLIT, questions[0].kind)
        assertEquals(listOf("시간" to "2", "분" to "30"),
            questions[0].unitFields.map { it.label to it.answer })
    }

    @Test
    fun stringLabelsPairWithUnitAnswers() {
        val questions = ProblemPackLoader.parse(
            pack("""["시간","분"]""", """, "unitAnswers":["2","30"]"""),
        )
        assertEquals(1, questions.size)
        assertEquals(listOf("시간" to "2", "분" to "30"),
            questions[0].unitFields.map { it.label to it.answer })
    }

    @Test
    fun malformedPackYieldsNoQuestionsInsteadOfThrowing() {
        assertTrue(ProblemPackLoader.parse("{not json").isEmpty())
        assertTrue(ProblemPackLoader.parse("[{").isEmpty())
    }

    @Test
    fun malformedPackDoesNotSinkOtherPacks() {
        val merged = ProblemPackLoader.parseAll(
            listOf("{broken", pack("""["시간","분"]""", """, "unitAnswers":[2,30]""")),
        )
        assertEquals(1, merged.size)
        assertEquals("t1", merged[0].id)
    }
}
