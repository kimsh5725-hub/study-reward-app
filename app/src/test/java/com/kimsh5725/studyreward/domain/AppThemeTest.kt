package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AppThemeTest {

    @Test
    fun defaultAndUnknownValuesFallBackToCream() {
        assertEquals(AppTheme.CREAM, AppTheme.parse(null))
        assertEquals(AppTheme.CREAM, AppTheme.parse(""))
        assertEquals(AppTheme.CREAM, AppTheme.parse("nope"))
        assertEquals(AppTheme.TOSS, AppTheme.parse("TOSS"))
        assertEquals(AppTheme.KIDS, AppTheme.parse("KIDS"))
    }

    @Test
    fun parentAndChildKeepSeparateStorageKeys() {
        assertNotEquals(
            AppTheme.storageKey(parentRole = true),
            AppTheme.storageKey(parentRole = false),
        )
    }

    @Test
    fun mockupTokenValues() {
        val cream = AppTheme.CREAM.tokens(childRole = false)
        assertEquals(0xFFFFF7EE.toInt(), cream.bg)
        assertEquals(0xFFFF7E5F.toInt(), cream.primary)
        assertEquals(20, cream.cardRadiusDp)

        val toss = AppTheme.TOSS.tokens(childRole = false)
        assertEquals(0xFFF2F4F6.toInt(), toss.bg)
        assertEquals(0xFF3182F6.toInt(), toss.primary)
        assertEquals(0xFF191F28.toInt(), toss.ink)

        // 3안: parent teal, child coral action.
        assertEquals(
            0xFF148F84.toInt(),
            AppTheme.KIDS.tokens(childRole = false).primary,
        )
        assertEquals(
            0xFFFF7E5F.toInt(),
            AppTheme.KIDS.tokens(childRole = true).primary,
        )
    }

    @Test
    fun everyThemeDefinesOnPrimary() {
        for (theme in AppTheme.entries) {
            assertNotEquals(0, theme.tokens(childRole = false).onPrimary)
            assertNotEquals(0, theme.tokens(childRole = true).onPrimary)
        }
    }
}
