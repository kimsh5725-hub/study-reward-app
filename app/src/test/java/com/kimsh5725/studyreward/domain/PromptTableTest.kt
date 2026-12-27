package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PromptTableTest {

    @Test
    fun surveyTablePromptParsesIntoCells() {
        val table = PromptTable.parse(
            "화단에 핀 꽃을 조사한 표입니다. 해바라기 2송이, 국화 9송이, " +
                "진달래 4송이, 개나리 10송이.표에서 알 수 없는 것은 어느 것일까요?",
        )
        assertEquals("화단에 핀 꽃을 조사한 표입니다.", table?.before)
        assertEquals(
            listOf(
                "해바라기" to "2송이",
                "국화" to "9송이",
                "진달래" to "4송이",
                "개나리" to "10송이",
            ),
            table?.entries,
        )
        assertEquals("표에서 알 수 없는 것은 어느 것일까요?", table?.after)
    }

    @Test
    fun blankCellAndMissingPeriodAreKept() {
        val blank = PromptTable.parse(
            "키우고 싶은 동물을 조사한 표입니다. 물고기 8명, 강아지 □명, " +
                "햄스터 7명, 토끼 9명. 전체가 30명일 때 □에 알맞은 수는 얼마일까요?",
        )
        assertEquals("□명", blank?.entries?.get(1)?.second)

        val noPeriod = PromptTable.parse(
            "좋아하는 운동을 조사한 표입니다. 줄넘기 10명, 수영 □명, 축구 6명, " +
                "배드민턴 7명 모두 28명일 때 □에 알맞은 수는 얼마일까요?",
        )
        assertEquals(4, noPeriod?.entries?.size)
        assertEquals(
            "모두 28명일 때 □에 알맞은 수는 얼마일까요?",
            noPeriod?.after,
        )
    }

    @Test
    fun extraSentenceAfterTableStaysInAfter() {
        val table = PromptTable.parse(
            "좋아하는 운동을 조사한 표입니다. 야구 7명, 수영 10명, 줄넘기 9명. " +
                "다른 날에는 야구 4명이었습니다. 이틀 동안 야구는 모두 몇 명일까요?",
        )
        assertEquals(3, table?.entries?.size)
        assertEquals(
            "다른 날에는 야구 4명이었습니다. 이틀 동안 야구는 모두 몇 명일까요?",
            table?.after,
        )
    }

    @Test
    fun shownInTablePhrasingParses() {
        val table = PromptTable.parse(
            "표에 좋아하는 과일이 체리 8명, 배 3명, 딸기 7명으로 나타나 있습니다. " +
                "가장 좋아하는 학생이 많은 과일은 어느 것일까요?",
        )
        assertEquals("표에 좋아하는 과일이 나타나 있습니다.", table?.before)
        assertEquals(
            listOf("체리" to "8명", "배" to "3명", "딸기" to "7명"),
            table?.entries,
        )
    }

    @Test
    fun nonTablePromptsStayPlainText() {
        assertNull(PromptTable.parse("253을 바르게 읽은 것은 어느 것일까요?"))
        assertNull(
            PromptTable.parse(
                "서준은 우표를 2장 가지고 있습니다. 지호는 우표를 몇 장 가지고 있을까요?",
            ),
        )
        // Enumeration without the word 표 is not converted.
        assertNull(
            PromptTable.parse(
                "좋아하는 과일을 조사했습니다. 딸기 7명, 복숭아 3명, 배 6명일 때 " +
                    "가장 많은 학생이 좋아하는 과일은 어느 것일까요?",
            ),
        )
    }
}
