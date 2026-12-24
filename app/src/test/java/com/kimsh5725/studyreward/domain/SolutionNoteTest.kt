package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SolutionNoteTest {

    @Test
    fun `encode decode roundtrip`() {
        val strokes = listOf(
            listOf(0 to 0, 500 to 500, 1000 to 1000),
            listOf(10 to 20),
        )
        assertEquals(strokes, SolutionNote.decode(SolutionNote.encode(strokes)))
    }

    @Test
    fun `coordinates are clamped and malformed points skipped`() {
        val decoded = SolutionNote.decode("-5,2000;bad;30,40|oops")
        assertEquals(listOf(listOf(0 to 1000, 30 to 40)), decoded)
    }

    @Test
    fun `blank decodes to no strokes`() {
        assertTrue(SolutionNote.decode(null).isEmpty())
        assertTrue(SolutionNote.decode("").isEmpty())
        assertEquals(0, SolutionNote.pointCount(null))
    }
}
