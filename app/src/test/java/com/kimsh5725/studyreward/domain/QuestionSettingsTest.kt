package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestionSettingsTest {

    private val catalog = QuestionCatalog.GRADE2_SEED_UNITS

    private val sampleRules = QuestionPromptRules(
        grade = 2,
        semester = 1,
        includeUnits = listOf(QuestionCatalog.unitKey(2, 1, "덧셈과 뺄셈")),
        excludeUnits = listOf(QuestionCatalog.unitKey(2, 2, "곱셈구구")),
        difficultyWeights = mapOf("쉬움" to 4, "보통" to 2, "어려움" to 1),
        kindWeights = mapOf(QuestionKind.CHOICE to 3),
        keywords = listOf("받아올림", "문장제"),
    )

    @Test
    fun `규칙 직렬화 왕복`() {
        val restored = QuestionPromptRules.deserialize(sampleRules.serialize())
        assertEquals(sampleRules, restored)
    }

    @Test
    fun `문항 설정 직렬화 왕복 - 줄바꿈과 구분 문자 포함 프롬프트`() {
        val settings = QuestionSettings(
            checkedUnits = setOf(
                QuestionCatalog.unitKey(2, 1, "덧셈과 뺄셈"),
                QuestionCatalog.unitKey(2, 2, "곱셈구구"),
            ),
            difficultyTags = setOf("쉬움", "보통"),
            prompt = "초2 1학기\n덧셈과 뺄셈=핵심 | 위주로 ✓",
            rules = sampleRules,
            promptStatus = QuestionPromptStatus.PENDING,
            promptSavedAtMs = 1798306000000L,
            promptAppliedAtMs = 0L,
            promptMatchedCount = -1,
        )
        val restored = QuestionSettings.deserialize(settings.serialize())
        assertEquals(settings, restored)
    }

    @Test
    fun `빈 값은 기본 설정`() {
        val empty = QuestionSettings.deserialize(null)
        assertEquals(QuestionSettings(), empty)
        assertEquals(QuestionSettings(), QuestionSettings.deserialize(""))
        assertNull(empty.promptStatusLabel())
        assertFalse(empty.hasPrompt)
    }

    @Test
    fun `프롬프트를 저장하면 규칙을 해석하고 반영 대기가 된다`() {
        val start = QuestionSettings()
        val saved = QuestionSettingsComposer.withPrompt(
            start,
            "초2 1학기 덧셈과 뺄셈 위주로 쉬운 문제",
            catalog,
            nowMs = 1000L,
        )
        assertEquals("초2 1학기 덧셈과 뺄셈 위주로 쉬운 문제", saved.prompt)
        assertEquals(QuestionPromptStatus.PENDING, saved.promptStatus)
        assertEquals(2, saved.rules.grade)
        assertEquals(
            listOf(QuestionCatalog.unitKey(2, 1, "덧셈과 뺄셈")),
            saved.rules.includeUnits,
        )
        assertEquals(1000L, saved.promptSavedAtMs)
        assertNotNull(saved.promptStatusLabel())
        assertTrue(saved.promptStatusLabel()!!.startsWith("반영 대기"))
    }

    @Test
    fun `같은 프롬프트를 다시 저장하면 상태를 유지한다`() {
        val applied = QuestionSettings(
            prompt = "어려운 문제",
            rules = QuestionPromptParser.parse("어려운 문제", catalog),
            promptStatus = QuestionPromptStatus.APPLIED,
            promptAppliedAtMs = 500L,
            promptMatchedCount = 12,
        )
        val again = QuestionSettingsComposer.withPrompt(
            applied, "  어려운 문제  ", catalog, nowMs = 900L,
        )
        assertEquals(applied, again)
    }

    @Test
    fun `프롬프트를 바꾸면 다시 반영 대기로 돌아간다`() {
        val applied = QuestionSettings(
            prompt = "어려운 문제",
            rules = QuestionPromptParser.parse("어려운 문제", catalog),
            promptStatus = QuestionPromptStatus.APPLIED,
            promptAppliedAtMs = 500L,
            promptMatchedCount = 12,
        )
        val changed = QuestionSettingsComposer.withPrompt(
            applied, "쉬운 문제", catalog, nowMs = 900L,
        )
        assertEquals(QuestionPromptStatus.PENDING, changed.promptStatus)
        assertEquals(0L, changed.promptAppliedAtMs)
        assertEquals(-1, changed.promptMatchedCount)
        assertEquals(4, changed.rules.difficultyWeightOf("쉬움"))
    }

    @Test
    fun `프롬프트를 지우면 규칙과 상태가 비워진다`() {
        val pending = QuestionSettingsComposer.withPrompt(
            QuestionSettings(), "곱셈구구 위주로", catalog, nowMs = 100L,
        )
        val cleared = QuestionSettingsComposer.withPrompt(
            pending, "   ", catalog, nowMs = 200L,
        )
        assertEquals("", cleared.prompt)
        assertTrue(cleared.rules.isEmpty)
        assertEquals(QuestionPromptStatus.NONE, cleared.promptStatus)
        assertNull(cleared.promptStatusLabel())
    }

    @Test
    fun `반영 완료로 바꾸고 맞는 문항 수를 남긴다`() {
        val pending = QuestionSettingsComposer.withPrompt(
            QuestionSettings(), "곱셈구구 위주로", catalog, nowMs = 100L,
        )
        val applied = QuestionSettingsComposer.markApplied(pending, 42, nowMs = 300L)
        assertEquals(QuestionPromptStatus.APPLIED, applied.promptStatus)
        assertEquals(42, applied.promptMatchedCount)
        assertEquals(300L, applied.promptAppliedAtMs)
        assertTrue(applied.promptStatusLabel()!!.contains("반영 완료"))
        assertTrue(applied.promptStatusLabel()!!.contains("42"))

        // 이미 반영 완료면 다시 호출해도 그대로.
        assertEquals(applied, QuestionSettingsComposer.markApplied(applied, 99, 400L))
    }

    @Test
    fun `규칙에 맞는 문항이 없으면 폴백 안내를 보여 준다`() {
        val pending = QuestionSettingsComposer.withPrompt(
            QuestionSettings(), "곱셈구구 위주로", catalog, nowMs = 100L,
        )
        val noMatch = QuestionSettingsComposer.markApplied(pending, 0, nowMs = 300L)
        assertEquals(0, noMatch.promptMatchedCount)
        assertTrue(noMatch.promptStatusLabel()!!.contains("폴백으로 출제"))

        // 해석된 규칙이 없으면 matchedCount -1 + 별도 안내.
        val noRules = QuestionSettings(
            prompt = "아무 단어",
            rules = QuestionPromptRules(),
            promptStatus = QuestionPromptStatus.PENDING,
        )
        val appliedNoRules = QuestionSettingsComposer.markApplied(noRules, 5, nowMs = 10L)
        assertEquals(-1, appliedNoRules.promptMatchedCount)
        assertTrue(appliedNoRules.promptStatusLabel()!!.contains("해석된 규칙이 없어"))
    }

    @Test
    fun `도전문제가 꺼져 있으면 보너스 입력 비활성과 안내를 표시한다`() {
        assertFalse(ChallengeBonusSetting.isInputEnabled(false))
        assertTrue(ChallengeBonusSetting.isInputEnabled(true))
        assertEquals("도전문제를 켜야 적용됩니다", ChallengeBonusSetting.hintText(false))
        assertEquals(ChallengeBonusSetting.DISABLED_HINT, ChallengeBonusSetting.hintText(false))
        assertEquals("꺼짐 ›", ChallengeBonusSetting.valueLabel(false, 30))
        assertEquals("30분 ›", ChallengeBonusSetting.valueLabel(true, 30))
        assertNull(ChallengeBonusSetting.validationMessage(false, ""))
        assertNull(ChallengeBonusSetting.validationMessage(false, "0"))

        assertEquals(0, ChallengeBonusSetting.effectiveBonusMinutes(false, 30))
        assertEquals(30, ChallengeBonusSetting.effectiveBonusMinutes(true, 30))
        assertEquals(0, ChallengeBonusSetting.effectiveBonusMinutes(true, -5))

        assertNotNull(ChallengeBonusSetting.validationMessage(true, ""))
        assertNotNull(ChallengeBonusSetting.validationMessage(true, "0"))
        assertNull(ChallengeBonusSetting.validationMessage(true, "30"))
        assertTrue(ChallengeBonusSetting.hintText(true).contains("보너스"))
    }

    @Test
    fun `문항 카탈로그는 학기와 단원명으로 키를 만들고 학기별 길이 재기를 구분한다`() {
        val catalogUnits = QuestionCatalog.fromQuestions(listOf(
            question("a", 2, 1, "길이 재기", "2-1-04", "쉬움"),
            question("b", 2, 2, "길이 재기", "2-2-03", "보통"),
            question("c", 2, 2, "곱셈구구", "2-2-02", "쉬움"),
            question("d", 2, 2, "나눗셈 기초", "2-2-02", "쉬움"),
            // 레거시: 학기·단원 태그 없음 → 카탈로그에서 제외.
            question("legacy", 2, 0, "세 자리 수 덧셈·뺄셈", "", "쉬움"),
        ))
        assertEquals(
            listOf(
                QuestionCatalog.unitKey(2, 1, "길이 재기"),
                QuestionCatalog.unitKey(2, 2, "곱셈구구"),
                QuestionCatalog.unitKey(2, 2, "나눗셈 기초"),
                QuestionCatalog.unitKey(2, 2, "길이 재기"),
            ),
            catalogUnits.map { it.key },
        )
        // unitCode가 겹쳐도 단원명이 다르면 별도 항목(2개).
        assertEquals(2, catalogUnits.count { it.unitCode == "2-2-02" })
    }

    private fun question(
        id: String,
        grade: Int,
        semester: Int,
        unit: String,
        unitCode: String,
        difficultyTag: String,
    ) = Question(
        id = id,
        subject = Subject.MATH,
        grade = grade,
        unit = unit,
        difficulty = 2,
        prompt = "문제 $id",
        answer = "1",
        solutionSteps = listOf("풀이"),
        source = QuestionSource.TEMPLATE,
        level = 1,
        kind = QuestionKind.SHORT,
        semester = semester,
        unitCode = unitCode,
        difficultyTag = difficultyTag,
    )
}
