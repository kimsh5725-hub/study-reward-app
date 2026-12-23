package com.kimsh5725.studyreward.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseVersionTest {

    @Test
    fun parsesReleaseTag() {
        val version = ReleaseVersion.parseTag("v0.2.0+2")
        assertEquals("0.2.0", version?.versionName)
        assertEquals(2, version?.versionCode)
    }

    @Test
    fun comparesByVersionCodeOnly() {
        val version = ReleaseVersion.parseTag("v0.2.0+2")!!
        assertTrue(version.isNewerThan(1))
        assertFalse(version.isNewerThan(2))
        assertFalse(version.isNewerThan(3))
    }

    @Test
    fun rejectsMalformedTags() {
        assertNull(ReleaseVersion.parseTag("v0.2.0"))
        assertNull(ReleaseVersion.parseTag("v+2"))
        assertNull(ReleaseVersion.parseTag("v0.2.0+"))
        assertNull(ReleaseVersion.parseTag("v0.2.0+abc"))
        assertNull(ReleaseVersion.parseTag(""))
    }
}
