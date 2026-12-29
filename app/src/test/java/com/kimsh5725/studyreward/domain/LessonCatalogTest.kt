package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LessonCatalogTest {

    @Test
    fun catalogHasSixUnitsWithFiveLessonsEach() {
        assertEquals(6, LessonCatalog.units.size)
        assertEquals(44, LessonCatalog.lessons.size)
        assertEquals("네 자리 수", LessonCatalog.units[0].title)
        assertEquals("규칙 찾기", LessonCatalog.units[5].title)
        assertEquals("g2s2_u1_l1", LessonCatalog.lessons.first().id)
        assertEquals("eng_g2_u2_l8", LessonCatalog.lessons.last().id)
        assertEquals(2, LessonCatalog.englishUnits.size)
        assertEquals(14, LessonCatalog.englishLessons.size)
    }

    @Test
    fun everyLessonCarriesItsSubject() {
        // #248: 영어 확장 시 과목 접두·표시명을 한곳에서 바꾼다.
        assertTrue(
            LessonCatalog.lessons.all {
                it.id.startsWith(it.subject.idPrefix + "_")
            },
        )
        assertEquals("2학년 2학기 수학", LessonCatalog.Subject.MATH.label)
    }

    @Test
    fun unlockFollowsWholeOrderAcrossUnits() {
        val lessons = LessonCatalog.lessons
        assertTrue(LessonCatalog.isUnlocked(lessons[0], emptySet()))
        assertFalse(LessonCatalog.isUnlocked(lessons[1], emptySet()))
        val firstDone = setOf(lessons[0].id)
        assertTrue(LessonCatalog.isUnlocked(lessons[1], firstDone))
        assertFalse(LessonCatalog.isUnlocked(lessons[2], firstDone))
        // 단원 경계: 1단원 기본 3편을 끝내면 심화 l4를 안 해도
        // 2단원 1편이 열린다(기존 진도 재잠금 금지).
        val unit1Done = setOf("g2s2_u1_l1", "g2s2_u1_l2", "g2s2_u1_l3")
        assertTrue(
            LessonCatalog.isUnlocked(
                LessonCatalog.lesson("g2s2_u2_l1")!!, unit1Done,
            ),
        )
        // 심화 체인: l4는 같은 단원 l3, l5는 l4 완료 시 열린다.
        assertTrue(
            LessonCatalog.isUnlocked(
                LessonCatalog.lesson("g2s2_u1_l4")!!, unit1Done,
            ),
        )
        assertFalse(
            LessonCatalog.isUnlocked(
                LessonCatalog.lesson("g2s2_u1_l5")!!, unit1Done,
            ),
        )
        assertTrue(
            LessonCatalog.isUnlocked(
                LessonCatalog.lesson("g2s2_u1_l5")!!,
                unit1Done + "g2s2_u1_l4",
            ),
        )
        // 추천 순서는 기본 18편 먼저, 심화 12편 뒤.
        val recommended = LessonCatalog.recommendedOrder()
        assertEquals(44, recommended.size)
        assertEquals("g2s2_u6_l3", recommended[17].id)
        assertEquals("g2s2_u1_l4", recommended[18].id)
        // 영어 체인은 수학과 분리돼 순차로 열린다.
        assertTrue(
            LessonCatalog.isUnlocked(
                LessonCatalog.lesson("eng_g2_u1_l1")!!, emptySet(),
            ),
        )
        assertFalse(
            LessonCatalog.isUnlocked(
                LessonCatalog.lesson("eng_g2_u1_l2")!!, emptySet(),
            ),
        )
        assertTrue(
            LessonCatalog.isUnlocked(
                LessonCatalog.lesson("eng_g2_u1_l2")!!,
                setOf("eng_g2_u1_l1"),
            ),
        )
        // 완료한 레슨은 다시 볼 수 있다.
        assertTrue(LessonCatalog.isUnlocked(lessons[0], unit1Done))
    }

    @Test
    fun normalizeAcceptsHyphenVariantAndRejectsUnknown() {
        assertEquals("g2s2_u4_l2", LessonCatalog.normalizeLessonId("g2s2_u4_l2"))
        assertEquals("g2s2_u4_l2", LessonCatalog.normalizeLessonId("g2s2-u4-l2"))
        assertNull(LessonCatalog.normalizeLessonId("g2s2_u9_l1"))
        assertNull(LessonCatalog.normalizeLessonId(null))
        assertNull(LessonCatalog.normalizeLessonId(""))
    }

    @Test
    fun completedIdsComeFromLedgerPerChild() {
        val ledger = RewardLedger().let { base ->
            val first = base.credit(
                sessionId = LessonCatalog.completionEntryId("child-a", "g2s2_u1_l1"),
                childId = "child-a", computedMinutes = 10, score = 100,
                totalQuestions = 1, firstCorrect = 1, retryCorrect = 0,
                practice = false, createdAtMs = 1L, dayKey = "2026-12-27",
            )
            (first as RewardLedger.CreditResult.Credited).ledger
        }
        assertEquals(
            setOf("g2s2_u1_l1"),
            LessonCatalog.completedLessonIds(ledger, "child-a"),
        )
        assertTrue(LessonCatalog.completedLessonIds(ledger, "child-b").isEmpty())
        // 같은 레슨 재완료는 원장에서 중복으로 걸러진다 (보상 1회).
        val again = ledger.credit(
            sessionId = LessonCatalog.completionEntryId("child-a", "g2s2_u1_l1"),
            childId = "child-a", computedMinutes = 10, score = 100,
            totalQuestions = 1, firstCorrect = 1, retryCorrect = 0,
            practice = false, createdAtMs = 2L, dayKey = "2026-12-27",
        )
        assertTrue(again is RewardLedger.CreditResult.Duplicate)
    }

    @Test
    fun indexJsonOverridesTitleAndFile() {
        val units = LessonCatalog.withIndexJson(
            """{"lessons":[{"id":"g2s2_u1_l1","title":"천의 자리",""" +
                """"file":"dapulgo-g2s2-u1-l1.html"}]}""",
        )
        val lesson = units[0].lessons[0]
        assertEquals("천의 자리", lesson.title)
        assertEquals("lessons/dapulgo-g2s2-u1-l1.html", lesson.assetPath)
        // 목록에 없는 레슨은 기본 규칙 유지.
        assertEquals("lessons/g2s2_u1_l2.html", units[0].lessons[1].assetPath)
        assertEquals(
            LessonCatalog.units, LessonCatalog.withIndexJson("not json"),
        )
        assertEquals(LessonCatalog.units, LessonCatalog.withIndexJson(null))
    }
}
