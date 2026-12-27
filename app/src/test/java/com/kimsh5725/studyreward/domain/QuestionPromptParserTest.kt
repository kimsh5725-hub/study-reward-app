package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestionPromptParserTest {

    private val catalog = QuestionCatalog.GRADE2_SEED_UNITS

    private fun key(semester: Int, unit: String) =
        QuestionCatalog.unitKey(2, semester, unit)

    @Test
    fun `빈 문장은 빈 규칙`() {
        val rules = QuestionPromptParser.parse("   ", catalog)
        assertTrue(rules.isEmpty)
        assertEquals("해석된 규칙이 없어요", rules.summary(catalog))
    }

    @Test
    fun `학년 학기 난이도 쉬움을 읽는다`() {
        val rules = QuestionPromptParser.parse("초2 1학기 배운 단원 위주로 쉬운 문제", catalog)
        assertEquals(2, rules.grade)
        assertEquals(1, rules.semester)
        assertEquals(4, rules.difficultyWeightOf("쉬움"))
        assertTrue(rules.difficultyWeightOf("쉬움") > rules.difficultyWeightOf("어려움"))
        assertTrue(rules.includeUnits.isEmpty())
        assertTrue(rules.keywords.isEmpty())
    }

    @Test
    fun `2학년 표현도 학년으로 읽는다`() {
        assertEquals(2, QuestionPromptParser.parse("2학년 문제", catalog).grade)
    }

    @Test
    fun `단원 별칭은 가장 긴 이름부터 매칭해 곱셈구구를 곱셈으로 세지 않는다`() {
        val rules = QuestionPromptParser.parse("덧셈과 뺄셈이랑 곱셈구구 위주로", catalog)
        assertEquals(
            listOf(key(1, "덧셈과 뺄셈"), key(2, "곱셈구구")),
            rules.includeUnits,
        )
        assertFalse(rules.includeUnits.contains(key(1, "곱셈")))
        assertTrue(rules.excludeUnits.isEmpty())
    }

    @Test
    fun `빼고 제외 말고는 제외 단원으로 읽는다`() {
        val excluded = QuestionPromptParser.parse("곱셈구구 빼고 어려운 문제", catalog)
        assertEquals(listOf(key(2, "곱셈구구")), excluded.excludeUnits)
        assertTrue(excluded.includeUnits.isEmpty())
        assertEquals(4, excluded.difficultyWeightOf("어려움"))

        val excluded2 = QuestionPromptParser.parse("시각과 시간 제외", catalog)
        assertEquals(listOf(key(2, "시각과 시간")), excluded2.excludeUnits)
        assertTrue(excluded2.includeUnits.isEmpty())
    }

    @Test
    fun `보통과 골고루 난이도`() {
        val medium = QuestionPromptParser.parse("보통 난이도 문제", catalog)
        assertEquals(4, medium.difficultyWeightOf("보통"))

        val uniform = QuestionPromptParser.parse("난이도는 골고루 섞어서", catalog)
        assertEquals(3, uniform.difficultyWeights.size)
        assertEquals(
            setOf(1),
            uniform.difficultyWeights.values.toSet(),
        )
        assertTrue(uniform.keywords.isEmpty())
    }

    @Test
    fun `유형 선호를 읽는다`() {
        val rules = QuestionPromptParser.parse("객관식이랑 단위칸 문제 위주로", catalog)
        assertEquals(3, rules.kindWeightOf(QuestionKind.CHOICE))
        assertEquals(3, rules.kindWeightOf(QuestionKind.UNIT_SPLIT))
        assertEquals(1, rules.kindWeightOf(QuestionKind.SHORT))
        assertTrue(rules.summary(catalog).contains("객관식"))
    }

    @Test
    fun `붙은 조사를 떼어 키워드를 뽑는다`() {
        val rules = QuestionPromptParser.parse("받아올림이 있는 덧셈과 뺄셈 문제", catalog)
        assertEquals(listOf(key(1, "덧셈과 뺄셈")), rules.includeUnits)
        assertTrue(rules.keywords.contains("받아올림"))
        assertFalse(rules.keywords.contains("문제"))
        assertFalse(rules.keywords.contains("있는"))
    }

    @Test
    fun `길이 재기는 학기를 명시하면 그 학기만 고른다`() {
        val both = QuestionPromptParser.parse("길이 재기", catalog)
        assertEquals(
            setOf(key(1, "길이 재기"), key(2, "길이 재기")),
            both.includeUnits.toSet(),
        )

        val second = QuestionPromptParser.parse("2학기 길이 재기", catalog)
        assertEquals(listOf(key(2, "길이 재기")), second.includeUnits)
        assertEquals(2, second.semester)

        val first = QuestionPromptParser.parse("1학기 길이 재기", catalog)
        assertEquals(listOf(key(1, "길이 재기")), first.includeUnits)
        assertEquals(1, first.semester)
    }

    @Test
    fun `같은 문장은 언제나 같은 규칙`() {
        val prompt = "초2 1학기 덧셈과 뺄셈, 곱셈구구 위주로 어려운 문제와 문장제를 조금"
        assertEquals(
            QuestionPromptParser.parse(prompt, catalog),
            QuestionPromptParser.parse(prompt, catalog),
        )
    }

    @Test
    fun `학년이 없는 문장은 학년 조건 없음`() {
        val rules = QuestionPromptParser.parse("어려운 문제", catalog)
        assertNull(rules.grade)
        assertNull(rules.semester)
    }

    @Test
    fun `객관식 말고 단답형은 객관식을 하드 제외하고 단답형을 선호한다`() {
        val rules = QuestionPromptParser.parse("객관식 말고 단답형", catalog)
        assertEquals(0, rules.kindWeightOf(QuestionKind.CHOICE))
        assertEquals(setOf(QuestionKind.CHOICE), rules.excludedKinds)
        assertEquals(3, rules.kindWeightOf(QuestionKind.SHORT))
        assertTrue(rules.summary(catalog).contains("객관식 제외"))
        assertTrue(rules.summary(catalog).contains("단답형 선호"))
        // 부정만 있는 문장
        val onlyChoice = QuestionPromptParser.parse("객관식 말고", catalog)
        assertEquals(0, onlyChoice.kindWeightOf(QuestionKind.CHOICE))
        assertEquals(setOf(QuestionKind.CHOICE), onlyChoice.excludedKinds)
        assertEquals(1, onlyChoice.kindWeightOf(QuestionKind.SHORT))
        assertTrue(onlyChoice.summary(catalog).contains("객관식 제외"))
    }

    @Test
    fun `어렵지 않게는 어려움을 하드 제외하고 긍정 가중치로 세지 않는다`() {
        val rules = QuestionPromptParser.parse("어렵지 않게", catalog)
        assertEquals(0, rules.difficultyWeightOf("어려움"))
        assertEquals(setOf("어려움"), rules.excludedDifficulties)
        assertTrue(rules.difficultyWeightOf("쉬움") > 0)
        assertTrue(rules.difficultyWeightOf("보통") > 0)
        assertTrue(rules.summary(catalog).contains("어려움 제외"))
        // 부정 표현("않게")은 키워드로 뽑히지 않는다.
        assertFalse(rules.keywords.contains("않게"))
    }

    @Test
    fun `쉬운 건 빼고는 쉬움을 하드 제외한다`() {
        val rules = QuestionPromptParser.parse("쉬운 건 빼고", catalog)
        assertEquals(0, rules.difficultyWeightOf("쉬움"))
        assertEquals(setOf("쉬움"), rules.excludedDifficulties)
        assertTrue(rules.difficultyWeightOf("보통") > 0)
        assertTrue(rules.difficultyWeightOf("어려움") > 0)
        assertTrue(rules.summary(catalog).contains("쉬움 제외"))
    }

    @Test
    fun `부정으로 제외한 유형과 난이도는 직렬화 왕복 뒤에도 하드 제외로 남는다`() {
        val rules = QuestionPromptParser.parse("객관식 말고, 어렵지 않게", catalog)
        val restored = QuestionPromptRules.deserialize(rules.serialize())
        assertEquals(setOf(QuestionKind.CHOICE), restored.excludedKinds)
        assertEquals(setOf("어려움"), restored.excludedDifficulties)
        assertEquals(rules, restored)
        assertEquals(rules.summary(catalog), restored.summary(catalog))
    }

    @Test
    fun `절마다 학기가 바뀌면 단원마다 그 절의 학기를 적용한다`() {
        val rules = QuestionPromptParser.parse("1학기 덧셈, 2학기 곱셈구구", catalog)
        assertEquals(
            setOf(key(1, "덧셈과 뺄셈"), key(2, "곱셈구구")),
            rules.includeUnits.toSet(),
        )
        assertTrue(rules.excludeUnits.isEmpty())
        // 학기가 섞였으므로 전체 학기 하드 조건은 두지 않는다(포함 단원 키가 학기를 포함).
        assertNull(rules.semester)
    }

    @Test
    fun `서술형은 단답형 선호가 아니라 문장제 선호로 읽는다`() {
        val rules = QuestionPromptParser.parse("서술형 문제 위주로", catalog)
        assertEquals(3, rules.wordProblemWeight)
        assertTrue(rules.kindWeights.isEmpty())
        assertEquals(1, rules.kindWeightOf(QuestionKind.SHORT))
        assertEquals(1, rules.kindWeightOf(QuestionKind.CHOICE))
        assertTrue(rules.summary(catalog).contains("문장제(서술형) 선호"))

        val negated = QuestionPromptParser.parse("서술형 말고", catalog)
        assertEquals(0, negated.wordProblemWeight)
    }

    @Test
    fun `분수 분자 분모 제외는 일반 키워드가 아니라 제외 키워드다`() {
        val rules = QuestionPromptParser.parse("분수·분자·분모 제외해줘", catalog)
        assertEquals(listOf("분수", "분자", "분모"), rules.excludeKeywords)
        assertTrue(rules.keywords.isEmpty())
        assertTrue(rules.summary(catalog).contains("제외 키워드 분수"))
        val restored = QuestionPromptRules.deserialize(rules.serialize())
        assertEquals(rules, restored)
    }

    @Test
    fun `제외 키워드와 긍정 키워드를 섞어 읽는다`() {
        val rules = QuestionPromptParser.parse(
            "받아올림이 있는 문제, 분수 문제 빼고", catalog,
        )
        assertEquals(listOf("분수"), rules.excludeKeywords)
        assertEquals(listOf("받아올림"), rules.keywords)
    }

    @Test
    fun `쉼표로 나열한 제외 키워드도 전부 제외된다`() {
        val rules = QuestionPromptParser.parse("분수, 분자, 분모 제외해줘", catalog)
        assertEquals(listOf("분수", "분자", "분모"), rules.excludeKeywords)
        assertTrue(rules.keywords.isEmpty())
    }

    @Test
    fun `부정 어휘는 일반 키워드에 남지 않는다`() {
        val rules = QuestionPromptParser.parse("분수 빼줘", catalog)
        assertEquals(listOf("분수"), rules.excludeKeywords)
        assertTrue(rules.keywords.isEmpty())
        val noShow = QuestionPromptParser.parse("분수 나오지 않게 해줘", catalog)
        assertEquals(listOf("분수"), noShow.excludeKeywords)
        assertTrue(noShow.keywords.isEmpty())
    }

    @Test
    fun `나오는 문제 제외에서 나오는 제외 키워드가 아니다`() {
        // 2026-12-27 실기기: "나오는"에서 조사만 떼어진 "나오"가 제외 키워드로
        // 잡혀 "나오"가 든 문항까지 빠질 뻔했다.
        val rules = QuestionPromptParser.parse("분수, 분모, 분자 나오는 문제 제외", catalog)
        assertEquals(listOf("분수", "분모", "분자"), rules.excludeKeywords)
        assertTrue(rules.keywords.isEmpty())
        for (prompt in listOf(
            "분수 들어간 문제 제외해줘",
            "분수 포함된 문제 빼고",
            "분수 관련 문제 제외",
            "분수, 분모, 분자 문제 제외해줘",
        )) {
            val parsed = QuestionPromptParser.parse(prompt, catalog)
            assertTrue(prompt, parsed.excludeKeywords.contains("분수"))
            assertTrue(prompt, parsed.excludeKeywords.none {
                it in listOf("들어가", "들어간", "포함된", "관련", "나오")
            })
            assertTrue(prompt, parsed.keywords.isEmpty())
        }
    }

    @Test
    fun `저장된 규칙의 서술어 오추출 토큰은 읽을 때 걸러진다`() {
        val settings = QuestionSettings(
            prompt = "분수, 분모, 분자 나오는 문제 제외",
            rules = QuestionPromptRules(
                excludeKeywords = listOf("분수", "분모", "분자", "나오"),
            ),
            promptStatus = QuestionPromptStatus.PENDING,
        )
        val restored = QuestionSettings.deserialize(settings.serialize())
        assertEquals(listOf("분수", "분모", "분자"), restored.rules.excludeKeywords)
    }

    @Test
    fun `구버전 반영 대기 규칙은 프롬프트 원문으로 다시 해석한다`() {
        val oldRules = QuestionPromptRules(
            keywords = listOf("분수", "제외해줘", "분자", "분모"),
        )
        val settings = QuestionSettings(
            prompt = "분수·분자·분모 제외해줘",
            rules = oldRules,
            promptStatus = QuestionPromptStatus.PENDING,
        )
        val restored = QuestionSettings.deserialize(settings.serialize())
        assertEquals(listOf("분수", "분자", "분모"), restored.rules.excludeKeywords)
        assertTrue(restored.rules.keywords.isEmpty())
    }
}
