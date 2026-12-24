package com.kimsh5725.studyreward.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseNotesTest {

    private fun versionParts(version: String): List<Int> =
        version.split(".").map { it.toInt() }

    @Test
    fun entriesAreNewestFirstAndUnique() {
        val versions = ReleaseNotes.entries.map { it.version }
        assertTrue(versions.isNotEmpty())
        assertEquals(versions.size, versions.toSet().size)
        val sorted = versions.sortedWith { a, b ->
            val left = versionParts(a)
            val right = versionParts(b)
            var result = 0
            for (i in 0 until maxOf(left.size, right.size)) {
                result = (right.getOrElse(i) { 0 }).compareTo(left.getOrElse(i) { 0 })
                if (result != 0) break
            }
            result
        }
        assertEquals(sorted, versions)
    }

    @Test
    fun everyEntryHasItems() {
        for (entry in ReleaseNotes.entries) {
            assertTrue(entry.version.isNotBlank())
            assertTrue(entry.items.isNotEmpty())
            assertTrue(entry.items.all { it.isNotBlank() })
        }
    }
}
