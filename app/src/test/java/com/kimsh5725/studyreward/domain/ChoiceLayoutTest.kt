package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ChoiceLayoutTest {

    @Test
    fun shortChoicesUseTwoColumns() {
        assertEquals(2, ChoiceLayout.columnsFor(listOf("3", "4", "5", "6")))
        assertEquals(2, ChoiceLayout.columnsFor(listOf("사과", "배", "포도")))
        assertEquals(
            2,
            ChoiceLayout.columnsFor(listOf("1234567890", "2", "3", "4")),
        )
    }

    @Test
    fun longOrSentenceChoicesStaySingleColumn() {
        assertEquals(
            1,
            ChoiceLayout.columnsFor(
                listOf("아주 긴 문장으로 된 보기입니다", "2", "3", "4"),
            ),
        )
        assertEquals(1, ChoiceLayout.columnsFor(listOf("줄\n바꿈", "2", "3", "4")))
    }

    @Test
    fun countsOutsideThreeToFourStaySingleColumn() {
        assertEquals(1, ChoiceLayout.columnsFor(listOf("1", "2")))
        assertEquals(1, ChoiceLayout.columnsFor(listOf("1", "2", "3", "4", "5")))
        assertEquals(1, ChoiceLayout.columnsFor(emptyList()))
    }
}
