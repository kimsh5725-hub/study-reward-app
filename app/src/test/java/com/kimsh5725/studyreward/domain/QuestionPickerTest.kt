package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class QuestionPickerTest {

    private val catalog = QuestionCatalog.GRADE2_SEED_UNITS

    private fun key(semester: Int, unit: String) = QuestionCatalog.unitKey(2, semester, unit)

    private fun q(
        id: String,
        semester: Int = 1,
        unit: String = "덧셈과 뺄셈",
        tag: String = "쉬움",
        kind: QuestionKind = QuestionKind.SHORT,
        level: Int = 1,
        grade: Int = 2,
        prompt: String = "문제 $id",
        tags: List<String> = emptyList(),
    ): Question {
        val choices = if (kind == QuestionKind.CHOICE) listOf("1", "2") else emptyList()
        val unitFields = if (kind == QuestionKind.UNIT_SPLIT) {
            listOf(UnitField("시간", "1"), UnitField("분", "0"))
        } else {
            emptyList()
        }
        return Question(
            id = id,
            subject = Subject.MATH,
            grade = grade,
            unit = unit,
            difficulty = 2,
            prompt = prompt,
            choices = choices,
            answer = "1",
            solutionSteps = listOf("풀이 → 답: 1"),
            source = QuestionSource.TEMPLATE,
            level = level,
            kind = kind,
            unitFields = unitFields,
            semester = semester,
            difficultyTag = tag,
            tags = tags,
        )
    }

    @Test
    fun `단원을 체크하면 그 단원 문항만 고른다`() {
        val pool = listOf(
            q("a1"), q("a2"), q("a3"),
            q("b1", unit = "곱셈구구", semester = 2),
            q("b2", unit = "곱셈구구", semester = 2),
        )
        val result = QuestionPicker.pick(
            pool, 3,
            QuestionPickerContext(checkedUnits = setOf(key(1, "덧셈과 뺄셈"))),
            random = Random(1),
        )
        assertEquals(3, result.questions.size)
        assertTrue(result.questions.all { it.unit == "덧셈과 뺄셈" })
        assertTrue(result.questions.all { it.id.startsWith("a") })
        assertFalse(result.usedFallback)
        assertTrue(result.fallbackReasons.isEmpty())
    }

    @Test
    fun `난이도를 체크하면 그 난이도만 고른다`() {
        val pool = listOf(
            q("easy1", tag = "쉬움"), q("easy2", tag = "쉬움"),
            q("mid1", tag = "보통"), q("hard1", tag = "어려움"),
        )
        val result = QuestionPicker.pick(
            pool, 1,
            QuestionPickerContext(difficultyTags = setOf("보통")),
            random = Random(2),
        )
        assertEquals(listOf("mid1"), result.questions.map { it.id })
        assertFalse(result.usedFallback)
    }

    @Test
    fun `체크한 단원에 문항이 없으면 체크 밖으로 넘어가지 않고 0문항을 돌려준다`() {
        val pool = listOf(q("a1"), q("a2"), q("b1", unit = "곱셈구구", semester = 2))
        val result = QuestionPicker.pick(
            pool, 3,
            QuestionPickerContext(checkedUnits = setOf(key(1, "없는 단원"))),
            random = Random(3),
        )
        assertTrue(result.questions.isEmpty())
        assertEquals(3, result.requestedCount)
        assertEquals(3, result.shortfallCount)
        assertTrue(result.usedFallback)
        assertTrue(result.fallbackReasons.any { it.contains("체크한 단원") })
    }

    @Test
    fun `체크한 난이도에 문항이 없으면 다른 난이도로 넘어가지 않고 0문항`() {
        val pool = listOf(q("a1", tag = "쉬움"), q("a2", tag = "보통"))
        val result = QuestionPicker.pick(
            pool, 2,
            QuestionPickerContext(difficultyTags = setOf("어려움")),
            random = Random(4),
        )
        assertTrue(result.questions.isEmpty())
        assertTrue(result.usedFallback)
        assertTrue(result.fallbackReasons.any { it.contains("난이도") })
    }

    @Test
    fun `프롬프트 규칙의 학년 학기 단원을 문제팩에 적용한다`() {
        val pool = listOf(
            q("a1", semester = 1, unit = "덧셈과 뺄셈"),
            q("a2", semester = 1, unit = "덧셈과 뺄셈"),
            q("b1", semester = 2, unit = "덧셈과 뺄셈"),
            q("c1", semester = 1, unit = "곱셈"),
        )
        val rules = QuestionPromptParser.parse("초2 1학기 덧셈과 뺄셈 위주로", catalog)
        val result = QuestionPicker.pick(
            pool, 2,
            QuestionPickerContext(rules = rules),
            random = Random(5),
        )
        assertEquals(setOf("a1", "a2"), result.questions.map { it.id }.toSet())
        assertEquals(2, result.ruleMatchedCount)
        assertFalse(result.usedFallback)
    }

    @Test
    fun `프롬프트 규칙에 맞는 문항이 없으면 전체 풀로 폴백한다`() {
        val pool = listOf(
            q("a1", semester = 1, unit = "덧셈과 뺄셈"),
            q("a2", semester = 1, unit = "덧셈과 뺄셈"),
        )
        val rules = QuestionPromptParser.parse("분류하기 위주로", catalog)
        val result = QuestionPicker.pick(
            pool, 2,
            QuestionPickerContext(rules = rules),
            random = Random(6),
        )
        assertEquals(2, result.questions.size)
        assertEquals(0, result.ruleMatchedCount)
        assertTrue(result.usedFallback)
        assertTrue(result.fallbackReasons.any { it.contains("프롬프트 규칙") })
    }

    @Test
    fun `난이도 가중치는 높은 가중치 문항을 먼저 고른다`() {
        val pool = listOf(
            q("easy", tag = "쉬움", level = 1),
            q("mid", tag = "보통", level = 3),
            q("hard1", tag = "어려움", level = 4),
            q("hard2", tag = "어려움", level = 5),
        )
        val rules = QuestionPromptParser.parse("초2 어려운 문제 위주로", catalog)
        val result = QuestionPicker.pick(
            pool, 2,
            QuestionPickerContext(rules = rules),
            random = Random(7),
        )
        assertEquals(setOf("hard1", "hard2"), result.questions.map { it.id }.toSet())
    }

    @Test
    fun `유형 선호 가중치는 선호 유형을 먼저 고른다`() {
        val pool = listOf(
            q("short1", kind = QuestionKind.SHORT),
            q("choice1", kind = QuestionKind.CHOICE),
            q("choice2", kind = QuestionKind.CHOICE),
            q("split1", kind = QuestionKind.UNIT_SPLIT),
        )
        val rules = QuestionPromptParser.parse("객관식 위주로", catalog)
        val result = QuestionPicker.pick(
            pool, 2,
            QuestionPickerContext(rules = rules),
            random = Random(8),
        )
        assertTrue(result.questions.all { it.kind == QuestionKind.CHOICE })
    }

    @Test
    fun `키워드가 문제 문장에 있는 문항을 먼저 고른다`() {
        val pool = listOf(
            q("plain1", prompt = "42 + 17을 계산해 보세요"),
            q("plain2", prompt = "63 + 28을 계산해 보세요"),
            q("carry1", prompt = "받아올림이 있는 47 + 35를 계산해 보세요"),
            q("carry2", prompt = "받아올림이 있는 58 + 26을 계산해 보세요"),
        )
        val rules = QuestionPromptParser.parse("받아올림이 있는 덧셈과 뺄셈 문제", catalog)
        val result = QuestionPicker.pick(
            pool, 2,
            QuestionPickerContext(rules = rules),
            random = Random(9),
        )
        assertEquals(setOf("carry1", "carry2"), result.questions.map { it.id }.toSet())
    }

    @Test
    fun `후보가 부족하면 체크 밖으로 넘어가지 않고 가능한 만큼만 적게 출제한다`() {
        val pool = listOf(
            q("a1"), q("a2"),
            q("b1", unit = "곱셈구구", semester = 2),
            q("b2", unit = "곱셈구구", semester = 2),
            q("b3", unit = "곱셈구구", semester = 2),
        )
        val result = QuestionPicker.pick(
            pool, 4,
            QuestionPickerContext(checkedUnits = setOf(key(1, "덧셈과 뺄셈"))),
            random = Random(10),
        )
        assertEquals(setOf("a1", "a2"), result.questions.map { it.id }.toSet())
        assertEquals(4, result.requestedCount)
        assertEquals(2, result.shortfallCount)
        assertTrue(result.usedFallback)
        assertTrue(result.fallbackReasons.any { it.contains("적게 출제") })
        assertFalse(result.questions.any { it.unit == "곱셈구구" })
    }

    @Test
    fun `난이도 체크 범위가 부족해도 체크 밖 난이도로 보충하지 않는다`() {
        val pool = listOf(
            q("e1", tag = "쉬움"), q("e2", tag = "쉬움"),
            q("m1", tag = "보통"), q("h1", tag = "어려움"),
        )
        val result = QuestionPicker.pick(
            pool, 3,
            QuestionPickerContext(difficultyTags = setOf("쉬움")),
            random = Random(101),
        )
        assertEquals(setOf("e1", "e2"), result.questions.map { it.id }.toSet())
        assertEquals(1, result.shortfallCount)
        assertTrue(result.fallbackReasons.any { it.contains("적게 출제") })
    }

    @Test
    fun `프롬프트 excludeUnits는 보충으로도 되살아나지 않는다`() {
        val pool = listOf(
            q("a1"), q("a2"),
            q("b1", unit = "곱셈구구", semester = 2),
            q("b2", unit = "곱셈구구", semester = 2),
        )
        val rules = QuestionPromptParser.parse("곱셈구구 빼고", catalog)
        val result = QuestionPicker.pick(
            pool, 5,
            QuestionPickerContext(rules = rules),
            random = Random(102),
        )
        assertEquals(setOf("a1", "a2"), result.questions.map { it.id }.toSet())
        assertFalse(result.questions.any { it.unit == "곱셈구구" })
        assertTrue(result.usedFallback)
        assertTrue(result.fallbackReasons.any { it.contains("적게 출제") })
    }

    @Test
    fun `객관식 말고 단답형은 키워드가 맞는 객관식도 절대 뽑지 않는다`() {
        val pool = listOf(
            // 키워드 '받아올림'이 문장에 있어 점수만 보면 +50을 받을 객관식.
            q("choiceCarry", kind = QuestionKind.CHOICE, prompt = "받아올림이 있는 47 + 35를 고르세요"),
            q("short1", kind = QuestionKind.SHORT, prompt = "42 + 17을 계산해 보세요"),
            q("short2", kind = QuestionKind.SHORT, prompt = "63 + 28을 계산해 보세요"),
        )
        val rules = QuestionPromptParser.parse("받아올림이 있는 문제, 객관식 말고 단답형", catalog)
        assertEquals(setOf(QuestionKind.CHOICE), rules.excludedKinds)
        assertEquals(listOf("받아올림"), rules.keywords)
        // 1문항만 골라도 키워드 점수의 객관식이 아니라 단답형이 나온다.
        val one = QuestionPicker.pick(
            pool, 1,
            QuestionPickerContext(rules = rules),
            random = Random(201),
        )
        assertEquals(1, one.questions.size)
        assertEquals(QuestionKind.SHORT, one.questions.single().kind)
        // 요청(3)이 단답형 후보(2)보다 많아 보충이 일어나도 객관식은 되살아나지 않는다.
        val result = QuestionPicker.pick(
            pool, 3,
            QuestionPickerContext(rules = rules),
            random = Random(201),
        )
        assertEquals(setOf("short1", "short2"), result.questions.map { it.id }.toSet())
        assertFalse(result.questions.any { it.kind == QuestionKind.CHOICE })
        assertEquals(1, result.shortfallCount)
        assertTrue(result.usedFallback)
        assertTrue(result.fallbackReasons.any { it.contains("적게 출제") })
    }

    @Test
    fun `어렵지 않게는 후보가 부족해도 어려움 난이도를 되살리지 않는다`() {
        val pool = listOf(
            q("easy1", tag = "쉬움", prompt = "받아올림이 있는 47 + 35"),
            q("mid1", tag = "보통", prompt = "63 + 28"),
            q("hard1", tag = "어려움", prompt = "받아올림이 있는 99 + 88"),
            q("hard2", tag = "어려움", prompt = "받아올림이 있는 77 + 66"),
        )
        val rules = QuestionPromptParser.parse("받아올림이 있는 문제, 어렵지 않게", catalog)
        assertEquals(setOf("어려움"), rules.excludedDifficulties)
        assertTrue(rules.summary(catalog).contains("어려움 제외"))
        // 키워드가 맞는 어려움 문항이 2개 있어도 보충·점수 경로로 들어오지 않는다.
        val result = QuestionPicker.pick(
            pool, 4,
            QuestionPickerContext(rules = rules),
            random = Random(202),
        )
        assertEquals(setOf("easy1", "mid1"), result.questions.map { it.id }.toSet())
        assertFalse(result.questions.any { QuestionCatalog.difficultyTagOf(it) == "어려움" })
        assertEquals(2, result.shortfallCount)
        assertTrue(result.usedFallback)

        // 어려움만 있는 풀에서는 다른 난이도로 넘어가지 않고 0문항.
        val hardOnly = listOf(q("hardA", tag = "어려움"), q("hardB", tag = "어려움"))
        val none = QuestionPicker.pick(
            hardOnly, 2,
            QuestionPickerContext(rules = rules),
            random = Random(203),
        )
        assertTrue(none.questions.isEmpty())
        assertTrue(none.usedFallback)
        assertTrue(none.fallbackReasons.any { it.contains("제외한 난이도") })
    }

    @Test
    fun `난이도 체크가 프롬프트 제외와 충돌하면 다른 난이도로 넘어가지 않고 0문항`() {
        val pool = listOf(q("e1", tag = "쉬움"), q("h1", tag = "어려움"))
        val rules = QuestionPromptParser.parse("어렵지 않게", catalog)
        val result = QuestionPicker.pick(
            pool, 2,
            QuestionPickerContext(difficultyTags = setOf("어려움"), rules = rules),
            random = Random(204),
        )
        assertTrue(result.questions.isEmpty())
        assertTrue(result.usedFallback)
        assertTrue(result.fallbackReasons.any { it.contains("난이도") })
    }

    @Test
    fun `하드 규칙 판정은 제외된 유형과 난이도를 통과시키지 않는다`() {
        val rules = QuestionPromptParser.parse("객관식 말고, 어렵지 않게", catalog)
        val choiceEasy = q("c1", kind = QuestionKind.CHOICE, tag = "쉬움")
        val shortHard = q("s1", kind = QuestionKind.SHORT, tag = "어려움")
        val shortEasy = q("s2", kind = QuestionKind.SHORT, tag = "쉬움")
        assertFalse(QuestionPicker.matchesHardRules(choiceEasy, rules))
        assertFalse(QuestionPicker.matchesHardRules(shortHard, rules))
        assertTrue(QuestionPicker.matchesHardRules(shortEasy, rules))
    }

    @Test
    fun `프롬프트 규칙 후보가 부족하면 체크 범위 안에서만 보충하고 수를 낱낱이 기록한다`() {
        val pool = listOf(
            q("a1", semester = 1, unit = "덧셈과 뺄셈"),
            q("a2", semester = 1, unit = "덧셈과 뺄셈"),
            q("c1", semester = 1, unit = "곱셈"),
        )
        val rules = QuestionPromptParser.parse("1학기 덧셈과 뺄셈 위주로", catalog)
        val result = QuestionPicker.pick(
            pool, 3,
            QuestionPickerContext(rules = rules),
            random = Random(103),
        )
        assertEquals(3, result.questions.size)
        assertEquals(2, result.ruleMatchedCount)
        assertEquals(2, result.strictPickedCount)
        assertEquals(1, result.fallbackPickedCount)
        assertEquals(0, result.shortfallCount)
        assertTrue(result.usedFallback)
        assertEquals("c1", result.questions.last().id)
    }

    @Test
    fun `모든 문항이 신고돼도 전체 풀에서 되살리지 않는다`() {
        val pool = listOf(q("a1"), q("a2"), q("a3"))
        val result = QuestionPicker.pick(
            pool, 2,
            QuestionPickerContext(excludedIds = setOf("a1", "a2", "a3")),
            random = Random(104),
        )
        assertTrue(result.questions.isEmpty())
        assertTrue(result.usedFallback)
        assertTrue(result.fallbackReasons.any { it.contains("신고") })
    }

    @Test
    fun `서술형 선호는 생활 문장제 문항을 먼저 고른다`() {
        val wordProblem = q(
            "w1", kind = QuestionKind.SHORT, prompt = "주차장에 자동차가 12대 있었습니다. 5대가 나갔습니다. 남은 자동차는 몇 대일까요?",
        ).copy(source = QuestionSource.AI_INSPIRED, sourceNote = "생활 문장제")
        val plain = q("p1", kind = QuestionKind.SHORT, prompt = "12 - 5를 계산하세요.")
        val rules = QuestionPromptParser.parse("서술형 위주로", catalog)
        val result = QuestionPicker.pick(
            listOf(wordProblem, plain), 1,
            QuestionPickerContext(rules = rules),
            random = Random(105),
        )
        assertEquals(listOf("w1"), result.questions.map { it.id })
        assertTrue(QuestionCatalog.isWordProblem(wordProblem))
        assertFalse(QuestionCatalog.isWordProblem(plain))
    }

    @Test
    fun `신고된 문항은 출제에서 빠진다`() {
        val pool = listOf(q("a1"), q("a2"), q("a3"))
        val result = QuestionPicker.pick(
            pool, 3,
            QuestionPickerContext(excludedIds = setOf("a1")),
            random = Random(11),
        )
        assertEquals(setOf("a2", "a3"), result.questions.map { it.id }.toSet())
        assertFalse(result.questions.any { it.id == "a1" })
    }

    @Test
    fun `같은 점수면 최근 푼 문제는 뒤로 밀린다`() {
        val pool = (1..10).map { q("q$it") }
        val result = QuestionPicker.pick(
            pool, 5,
            QuestionPickerContext(),
            recentIds = listOf("q1", "q2", "q3"),
            random = Random(12),
        )
        assertEquals(5, result.questions.size)
        assertTrue(result.questions.none { it.id in setOf("q1", "q2", "q3") })
    }

    @Test
    fun `단원 체크는 프롬프트보다 우선이라 체크 밖 단원으로 확장하지 않는다`() {
        val pool = listOf(
            q("a1", semester = 1, unit = "덧셈과 뺄셈"),
            q("a2", semester = 1, unit = "덧셈과 뺄셈"),
            q("b1", semester = 2, unit = "곱셈구구"),
            q("b2", semester = 2, unit = "곱셈구구"),
        )
        val rules = QuestionPromptParser.parse("곱셈구구 위주로", catalog)
        val result = QuestionPicker.pick(
            pool, 2,
            QuestionPickerContext(
                checkedUnits = setOf(key(1, "덧셈과 뺄셈")),
                rules = rules,
            ),
            random = Random(13),
        )
        assertEquals(setOf("a1", "a2"), result.questions.map { it.id }.toSet())
        assertEquals(0, result.ruleMatchedCount)
        assertTrue(result.usedFallback)
    }

    @Test
    fun `규칙이 없으면 전체 풀에서 개수만큼 고른다`() {
        val pool = (1..6).map { q("q$it") }
        val result = QuestionPicker.pick(
            pool, 3, QuestionPickerContext(), random = Random(14),
        )
        assertEquals(3, result.questions.size)
        assertEquals(3, result.questions.map { it.id }.distinct().size)
        assertFalse(result.usedFallback)
        assertEquals(0, result.ruleMatchedCount)
    }

    @Test
    fun `선정 결과는 문제팩의 고정 ID를 그대로 돌려준다`() {
        val pool = listOf(
            q("math-g2-1000-0001", semester = 1, unit = "세 자리 수"),
            q("math-g2-1000-0501", semester = 2, unit = "시각과 시간"),
        )
        val result = QuestionPicker.pick(
            pool, 1,
            QuestionPickerContext(checkedUnits = setOf(key(2, "시각과 시간"))),
            random = Random(15),
        )
        assertEquals(listOf("math-g2-1000-0501"), result.questions.map { it.id })
    }

    @Test
    fun `레거시 문항은 단원 체크가 없을 때만 출제된다`() {
        val legacy = q("legacy", semester = 0, unit = "세 자리 수 덧셈·뺄셈")
        val tagged = q("tagged", semester = 1, unit = "덧셈과 뺄셈")
        val pool = listOf(legacy, tagged)

        val withFilter = QuestionPicker.pick(
            pool, 1,
            QuestionPickerContext(checkedUnits = setOf(key(1, "덧셈과 뺄셈"))),
            random = Random(16),
        )
        assertEquals(listOf("tagged"), withFilter.questions.map { it.id })

        val noFilter = QuestionPicker.pick(
            pool, 2, QuestionPickerContext(), random = Random(16),
        )
        assertEquals(setOf("legacy", "tagged"), noFilter.questions.map { it.id }.toSet())
    }

    @Test
    fun `제외 키워드가 든 문항은 보충으로도 되살아나지 않는다`() {
        val pool = listOf(
            q("frac1", prompt = "분수 1/2의 분자는 무엇인가요"),
            q("frac2", prompt = "분모가 4인 분수를 쓰세요"),
            q("add1", prompt = "42 + 17을 계산해 보세요"),
            q("add2", prompt = "63 + 28을 계산해 보세요"),
        )
        val rules = QuestionPromptParser.parse("분수·분자·분모 제외해줘", catalog)
        val result = QuestionPicker.pick(
            pool, 4,
            QuestionPickerContext(rules = rules),
            random = Random(301),
        )
        assertEquals(setOf("add1", "add2"), result.questions.map { it.id }.toSet())
        assertFalse(
            QuestionPicker.matchesHardRules(pool[0], rules),
        )
    }
}
