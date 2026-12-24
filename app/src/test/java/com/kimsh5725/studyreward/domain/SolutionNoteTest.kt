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
        assertEquals(listOf(listOf(0 to 2000, 30 to 40)), decoded)
    }

    @Test
    fun `expanded note y range survives and clamps at MAX_Y`() {
        val decoded = SolutionNote.decode("10,2363;10,9999")
        assertEquals(listOf(listOf(10 to 2363, 10 to SolutionNote.MAX_Y)), decoded)
        assertEquals(SolutionNote.MAX_Y, SolutionNote.maxY("10,2363;10,9999"))
    }

    @Test
    fun `eraseNear drops only strokes under the eraser`() {
        val strokes = listOf(
            listOf(100 to 100, 200 to 100),
            listOf(800 to 900),
        )
        assertEquals(
            listOf(listOf(800 to 900)),
            SolutionNote.eraseNear(strokes, 150, 110, 80, 80),
        )
        assertEquals(strokes, SolutionNote.eraseNear(strokes, 500, 500, 50, 50))
    }

    @Test
    fun `blank decodes to no strokes`() {
        assertTrue(SolutionNote.decode(null).isEmpty())
        assertTrue(SolutionNote.decode("").isEmpty())
        assertEquals(0, SolutionNote.pointCount(null))
    }
}
