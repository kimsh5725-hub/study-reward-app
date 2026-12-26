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
        wordProblemWeight = 3,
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
            promptFallbackUsed = true,
            promptFallbackCount = 2,
            promptRequestedCount = 10,
            promptServedCount = 8,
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
        val clean = QuestionPickResult(
            questions = sampleQuestions(10),
            usedFallback = false,
            fallbackReasons = emptyList(),
            ruleMatchedCount = 42,
            requestedCount = 10,
            strictPickedCount = 10,
            fallbackPickedCount = 0,
        )
        val applied = QuestionSettingsComposer.markApplied(pending, clean, nowMs = 300L)
        assertEquals(QuestionPromptStatus.APPLIED, applied.promptStatus)
        assertEquals(42, applied.promptMatchedCount)
        assertEquals(300L, applied.promptAppliedAtMs)
        assertEquals(false, applied.promptFallbackUsed)
        assertEquals(10, applied.promptServedCount)
        assertEquals(10, applied.promptRequestedCount)
        assertTrue(applied.promptStatusLabel()!!.contains("반영 완료"))
        assertTrue(applied.promptStatusLabel()!!.contains("42"))
        assertTrue(applied.promptStatusLabel()!!.contains("규칙 적용 중"))

        // 이미 반영 완료면 다시 호출해도 그대로.
        assertEquals(applied, QuestionSettingsComposer.markApplied(applied, clean, 400L))
    }

    @Test
    fun `규칙에 맞는 문항이 없으면 폴백 안내를 보여 준다`() {
        val pending = QuestionSettingsComposer.withPrompt(
            QuestionSettings(), "곱셈구구 위주로", catalog, nowMs = 100L,
        )
        val noMatchResult = QuestionPickResult(
            questions = sampleQuestions(5),
            usedFallback = true,
            fallbackReasons = listOf("프롬프트 규칙에 맞는 문항이 없어 체크 범위 안에서 규칙을 완화했어요"),
            ruleMatchedCount = 0,
            requestedCount = 5,
            strictPickedCount = 0,
            fallbackPickedCount = 5,
        )
        val noMatch = QuestionSettingsComposer.markApplied(pending, noMatchResult, nowMs = 300L)
        assertEquals(0, noMatch.promptMatchedCount)
        assertTrue(noMatch.promptStatusLabel()!!.contains("폴백으로 출제"))
        assertTrue(noMatch.promptStatusLabel()!!.contains("요청 5문항 중 5문항"))

        // 해석된 규칙이 없으면 matchedCount -1 + 별도 안내.
        val noRules = QuestionSettings(
            prompt = "아무 단어",
            rules = QuestionPromptRules(),
            promptStatus = QuestionPromptStatus.PENDING,
        )
        val appliedNoRules = QuestionSettingsComposer.markApplied(noRules, noMatchResult, nowMs = 10L)
        assertEquals(-1, appliedNoRules.promptMatchedCount)
        assertTrue(appliedNoRules.promptStatusLabel()!!.contains("해석된 규칙이 없어"))
    }

    @Test
    fun `완화나 폴백이 쓰이면 strict 수만으로 규칙 적용 중이라 과장하지 않는다`() {
        val pending = QuestionSettingsComposer.withPrompt(
            QuestionSettings(), "곱셈구구 위주로", catalog, nowMs = 100L,
        )
        val partial = QuestionPickResult(
            questions = sampleQuestions(5),
            usedFallback = true,
            fallbackReasons = listOf("체크 범위 안에서 2문항을 보충했어요"),
            ruleMatchedCount = 3,
            requestedCount = 5,
            strictPickedCount = 3,
            fallbackPickedCount = 2,
        )
        val applied = QuestionSettingsComposer.markApplied(pending, partial, nowMs = 300L)
        val label = applied.promptStatusLabel()!!
        assertTrue(label.contains("규칙에 맞는 문항 3개"))
        assertTrue(label.contains("규칙대로 3문항"))
        assertTrue(label.contains("완화·폴백 2문항"))
        assertFalse(label.contains("규칙 적용 중"))

        val shortResult = QuestionPickResult(
            questions = sampleQuestions(4),
            usedFallback = true,
            fallbackReasons = listOf("체크한 범위 안 문항이 4개뿐이라 6문항 적게 출제해요"),
            ruleMatchedCount = 4,
            requestedCount = 10,
            strictPickedCount = 4,
            fallbackPickedCount = 0,
        )
        val shortLabel = QuestionSettingsComposer.markApplied(pending, shortResult, nowMs = 300L)
            .promptStatusLabel()!!
        assertTrue(shortLabel.contains("체크 범위 부족으로 6문항 적게 출제"))
        assertFalse(shortLabel.contains("규칙 적용 중"))
    }

    @Test
    fun `자녀 기기의 적용 마커를 부모 PENDING 상태에 병합한다`() {
        val pending = QuestionSettingsComposer.withPrompt(
            QuestionSettings(), "곱셈구구 위주로", catalog, nowMs = 100L,
        )
        assertEquals(QuestionPromptStatus.PENDING, pending.promptStatus)
        val applied = QuestionSettingsComposer.markApplied(
            pending,
            QuestionPickResult(
                questions = sampleQuestions(5), usedFallback = true,
                fallbackReasons = listOf("보충"), ruleMatchedCount = 3,
                requestedCount = 5, strictPickedCount = 3, fallbackPickedCount = 2,
            ),
            nowMs = 300L,
        )
        val marker = QuestionSettingsComposer.appliedMarker(applied, "c1", catalog)!!
        assertEquals(QuestionPromptHash.of("곱셈구구 위주로"), marker.promptHash)
        assertEquals(3, marker.matchedCount)
        assertTrue(marker.fallbackUsed)
        assertEquals(2, marker.fallbackCount)
        assertEquals(5, marker.servedCount)

        // 마커 직렬화 왕복
        val parsed = QuestionAppliedMarker.fromMap("c1", marker.toMap())!!
        assertEquals(marker, parsed)
        assertEquals(marker, QuestionAppliedMarker.deserialize(marker.serialize()))

        // 부모 PENDING → APPLIED 병합
        val merged = QuestionSettingsComposer.mergeRemoteApplied(pending, marker)
        assertEquals(QuestionPromptStatus.APPLIED, merged.promptStatus)
        assertEquals(3, merged.promptMatchedCount)
        assertTrue(merged.promptFallbackUsed)
        assertEquals(2, merged.promptFallbackCount)
        assertEquals(5, merged.promptServedCount)
        assertEquals(300L, merged.promptAppliedAtMs)
        assertTrue(merged.promptStatusLabel()!!.contains("완화·폴백 2문항"))

        // 다른 프롬프트의 마커는 무시한다.
        val other = marker.copy(promptHash = QuestionPromptHash.of("다른 프롬프트"))
        assertEquals(pending, QuestionSettingsComposer.mergeRemoteApplied(pending, other))
        assertEquals(pending, QuestionSettingsComposer.mergeRemoteApplied(pending, null))
    }

    @Test
    fun `같은 프롬프트의 PENDING이 내려와도 이미 APPLIED인 로컬을 되돌리지 않는다`() {
        val applied = QuestionSettingsComposer.markApplied(
            QuestionSettingsComposer.withPrompt(
                QuestionSettings(), "곱셈구구 위주로", catalog, nowMs = 100L,
            ),
            QuestionPickResult(
                questions = sampleQuestions(5), usedFallback = false,
                fallbackReasons = emptyList(), ruleMatchedCount = 42,
                requestedCount = 5, strictPickedCount = 5, fallbackPickedCount = 0,
            ),
            nowMs = 300L,
        )
        // 부모 자동저장이 같은 프롬프트를 PENDING으로 다시 올린 상황
        val remotePending = applied.copy(
            promptStatus = QuestionPromptStatus.PENDING,
            promptAppliedAtMs = 0L,
            promptMatchedCount = -1,
        )
        val merged = QuestionSettingsComposer.mergeIncomingPolicy(applied, remotePending)
        assertEquals(QuestionPromptStatus.APPLIED, merged.promptStatus)
        assertEquals(42, merged.promptMatchedCount)
        assertEquals(300L, merged.promptAppliedAtMs)

        // 새 프롬프트가 내려오면 PENDING을 그대로 따른다.
        val remoteNew = QuestionSettingsComposer.withPrompt(
            QuestionSettings(), "쉬운 문제 위주로", catalog, nowMs = 500L,
        )
        val mergedNew = QuestionSettingsComposer.mergeIncomingPolicy(applied, remoteNew)
        assertEquals(QuestionPromptStatus.PENDING, mergedNew.promptStatus)
        assertEquals("쉬운 문제 위주로", mergedNew.prompt)
    }

    @Test
    fun `이미 적용된 같은 프롬프트로 되돌리면 다시 대기로 돌리지 않는다`() {
        val marker = QuestionAppliedMarker(
            childId = "c1",
            promptHash = QuestionPromptHash.of("쉬운 문제 위주로"),
            appliedAtMs = 300L, matchedCount = 12, fallbackUsed = false, fallbackCount = 0,
            requestedCount = 5, servedCount = 5, summary = "난이도 쉬움 위주",
        )
        val current = QuestionSettings(
            prompt = "어려운 문제 위주로",
            rules = QuestionPromptParser.parse("어려운 문제 위주로", catalog),
            promptStatus = QuestionPromptStatus.APPLIED,
            promptAppliedAtMs = 200L,
            promptMatchedCount = 8,
        )
        val reverted = QuestionSettingsComposer.withPrompt(
            current, "쉬운 문제 위주로", catalog, nowMs = 600L, appliedMarker = marker,
        )
        assertEquals(QuestionPromptStatus.APPLIED, reverted.promptStatus)
        assertEquals(12, reverted.promptMatchedCount)
        assertEquals(300L, reverted.promptAppliedAtMs)
    }

    @Test
    fun `도전문제가 꺼져 있으면 보너스 입력 비활성과 안내를 표시한다`() {
        assertFalse(ChallengeBonusSetting.isInputEnabled(false))
        assertTrue(ChallengeBonusSetting.isInputEnabled(true))
        assertEquals("도전문제를 켜야 적용됩니다", ChallengeBonusSetting.hintText(false))
        assertEquals(ChallengeBonusSetting.DISABLED_HINT, ChallengeBonusSetting.hintText(false))
        assertEquals("꺼짐", ChallengeBonusSetting.VALUE_OFF_LABEL)

        assertEquals(0, ChallengeBonusSetting.effectiveBonusMinutes(false, 30))
        assertEquals(30, ChallengeBonusSetting.effectiveBonusMinutes(true, 30))
        assertEquals(0, ChallengeBonusSetting.effectiveBonusMinutes(true, -5))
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

    private fun sampleQuestions(count: Int): List<Question> =
        (1..count).map { i ->
            question("s$i", 2, 1, "덧셈과 뺄셈", "2-1-03", "쉬움")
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
