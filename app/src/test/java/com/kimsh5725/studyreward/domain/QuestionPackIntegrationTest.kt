package com.kimsh5725.studyreward.domain

import com.kimsh5725.studyreward.data.ProblemPackLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * 실제 번들 문제팩(초2 1,000문항 + 보통 400문항)으로 문항 설정·#203 규칙 선정을 검증한다.
 * 파서의 단원 키(학년·학기·단원명)와 팩의 태그가 어긋나면 여기서 잡힌다.
 */
class QuestionPackIntegrationTest {

    private fun assetsDir(): File =
        listOf(File("src/main/assets"), File("app/src/main/assets"))
            .first { it.isDirectory }

    private fun loadBundledQuestions(): List<Question> {
        val dir = assetsDir()
        val jsons = listOf(
            "pack-math-g2-1000-a.json",
            "pack-math-g2-1000-b.json",
            "pack-math-g2-mid-400.json",
        ).map { dir.resolve(it).readText() }
        return ProblemPackLoader.parseAll(jsons)
    }

    @Test
    fun `번들 문제팩과 단원 카탈로그 키가 일치한다`() {
        val questions = loadBundledQuestions()
        assertEquals(1400, questions.size)
        val catalog = QuestionCatalog.fromQuestions(questions)
        // 초2 13개 단원 + 길이 재기 1·2학기 분리 = 14개 항목.
        assertEquals(14, catalog.size)
        assertEquals(
            QuestionCatalog.GRADE2_SEED_UNITS.map { it.key }.toSet(),
            catalog.map { it.key }.toSet(),
        )
        // 길이 재기는 학기별로 다른 키여야 한다.
        assertEquals(
            setOf(
                QuestionCatalog.unitKey(2, 1, "길이 재기"),
                QuestionCatalog.unitKey(2, 2, "길이 재기"),
            ),
            catalog.filter { it.unit == "길이 재기" }.map { it.key }.toSet(),
        )
        assertEquals(1400, catalog.sumOf { it.questionCount })
    }

    @Test
    fun `프롬프트 규칙으로 실제 팩에서 체크한 단원과 학기만 고른다`() {
        val questions = loadBundledQuestions()
        val catalog = QuestionCatalog.fromQuestions(questions)
        val rules = QuestionPromptParser.parse("초2 1학기 덧셈과 뺄셈 위주로 쉬운 문제", catalog)
        assertEquals(
            listOf(QuestionCatalog.unitKey(2, 1, "덧셈과 뺄셈")),
            rules.includeUnits,
        )

        val result = QuestionPicker.pick(
            pool = questions,
            count = 10,
            context = QuestionPickerContext(rules = rules),
            random = Random(20261227),
        )
        assertEquals(10, result.questions.size)
        assertFalse(result.usedFallback)
        assertTrue(result.ruleMatchedCount > 0)
        assertTrue(result.questions.all { it.unit == "덧셈과 뺄셈" && it.semester == 1 })
        assertTrue(
            result.questions.all {
                it.id.startsWith("math-g2-1000-") ||
                    it.id.startsWith("g2-mid-")
            },
        )
        // 프롬프트가 "쉬운 문제"라 위주면 쉬움이 섞여야 한다(하드 필터는 아님).
        assertTrue(result.questions.any { QuestionCatalog.difficultyTagOf(it) == "쉬움" })
    }

    @Test
    fun `단원 체크와 난이도 체크가 함께 걸러낸다`() {
        val questions = loadBundledQuestions()
        val result = QuestionPicker.pick(
            pool = questions,
            count = 10,
            context = QuestionPickerContext(
                checkedUnits = setOf(QuestionCatalog.unitKey(2, 2, "시각과 시간")),
                difficultyTags = setOf("어려움"),
            ),
            random = Random(20261227),
        )
        assertEquals(10, result.questions.size)
        assertFalse(result.usedFallback)
        assertTrue(
            result.questions.all {
                it.unit == "시각과 시간" && it.semester == 2 &&
                    QuestionCatalog.difficultyTagOf(it) == "어려움"
            },
        )
    }

    @Test
    fun `체크한 단원이 팩에 없으면 체크 밖으로 넘어가지 않고 0문항`() {
        val questions = loadBundledQuestions()
        val result = QuestionPicker.pick(
            pool = questions,
            count = 5,
            context = QuestionPickerContext(
                checkedUnits = setOf(QuestionCatalog.unitKey(2, 1, "없는 단원")),
            ),
            random = Random(20261227),
        )
        assertTrue(result.questions.isEmpty())
        assertTrue(result.usedFallback)
        assertTrue(result.fallbackReasons.any { it.contains("체크한 단원") })
    }

    @Test
    fun `체크한 단원 안 문항이 요청보다 적으면 체크 밖으로 나가지 않고 적게 출제한다`() {
        val questions = loadBundledQuestions()
        // 나눗셈 기초는 번들 팩에 40문항이다(기존 30 + 보통 팩 10).
        val result = QuestionPicker.pick(
            pool = questions,
            count = 50,
            context = QuestionPickerContext(
                checkedUnits = setOf(QuestionCatalog.unitKey(2, 2, "나눗셈 기초")),
            ),
            random = Random(20261227),
        )
        assertEquals(40, result.questions.size)
        assertEquals(50, result.requestedCount)
        assertEquals(10, result.shortfallCount)
        assertTrue(result.questions.all { it.unit == "나눗셈 기초" && it.semester == 2 })
        assertTrue(result.usedFallback)
        assertTrue(result.fallbackReasons.any { it.contains("적게 출제") })
    }

    @Test
    fun `프롬프트 규칙에 맞는 문항이 없으면 전체 풀로 폴백한다`() {
        val questions = loadBundledQuestions()
        val rules = QuestionPromptRules(
            includeUnits = listOf(QuestionCatalog.unitKey(2, 1, "없는 단원")),
        )
        val result = QuestionPicker.pick(
            pool = questions,
            count = 5,
            context = QuestionPickerContext(rules = rules),
            random = Random(20261227),
        )
        assertEquals(5, result.questions.size)
        assertEquals(0, result.ruleMatchedCount)
        assertTrue(result.usedFallback)
        assertTrue(result.fallbackReasons.any { it.contains("프롬프트 규칙") })
    }

    @Test
    fun `프롬프트 저장에서 반영 대기 그리고 출제 시 반영 완료까지 이어진다`() {
        val questions = loadBundledQuestions()
        val catalog = QuestionCatalog.fromQuestions(questions)
        val saved = QuestionSettingsComposer.withPrompt(
            QuestionSettings(),
            "2학기 곱셈구구 위주로 어려운 문제",
            catalog,
            nowMs = 100L,
        )
        assertEquals(QuestionPromptStatus.PENDING, saved.promptStatus)

        val result = QuestionPicker.pick(
            pool = questions,
            count = 5,
            context = QuestionPickerContext(rules = saved.rules),
            random = Random(20261227),
        )
        assertTrue(result.questions.all { it.unit == "곱셈구구" && it.semester == 2 })

        val applied = QuestionSettingsComposer.markApplied(
            saved, result, nowMs = 200L,
        )
        assertEquals(QuestionPromptStatus.APPLIED, applied.promptStatus)
        assertTrue(applied.promptMatchedCount > 0)
        assertTrue(applied.promptStatusLabel()!!.contains("반영 완료"))
        assertEquals(5, applied.promptServedCount)
        assertEquals(5, applied.promptRequestedCount)
        assertTrue(applied.promptStatusLabel()!!.contains("규칙 적용 중"))
    }

    @Test
    fun `체크한 단원과 프롬프트 규칙이 겹쳐도 체크 범위 안에서만 고르고 부족하면 적게 출제한다`() {
        val questions = loadBundledQuestions()
        val catalog = QuestionCatalog.fromQuestions(questions)
        val rules = QuestionPromptParser.parse("2학기 곱셈구구 위주로", catalog)
        // 곱셈구구는 번들 팩에 178문항뿐(기존 132 + 보통 팩 46) — 200문항을 요청해도 체크 밖은 쓰지 않는다.
        val result = QuestionPicker.pick(
            pool = questions,
            count = 200,
            context = QuestionPickerContext(
                checkedUnits = setOf(QuestionCatalog.unitKey(2, 2, "곱셈구구")),
                rules = rules,
            ),
            random = Random(20261227),
        )
        assertEquals(178, result.questions.size)
        assertEquals(178, result.ruleMatchedCount)
        assertEquals(22, result.shortfallCount)
        assertTrue(result.questions.all { it.semester == 2 && it.unit == "곱셈구구" })
        assertTrue(result.usedFallback)
        assertTrue(result.fallbackReasons.any { it.contains("적게 출제") })
    }
}
