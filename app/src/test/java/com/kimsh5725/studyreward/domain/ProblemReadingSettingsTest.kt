package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProblemReadingSettingsTest {

    @Test
    fun defaultIsSpeakerButton() {
        val settings = ProblemReadingSettings()
        assertTrue(settings.buttonVisible)
        assertFalse(settings.autoReadOnShow)
    }

    @Test
    fun buttonOnlyRegardlessOfSpeechRate() {
        val settings = ProblemReadingSettings(speechRate = 0.8f)
        assertTrue(settings.buttonVisible)
        assertFalse(settings.autoReadOnShow)
    }

    @Test
    fun mathSymbolsAreSpokenAsWords() {
        assertEquals(
            "3 곱하기 4 는 얼마인가요?",
            ProblemReadingSettings.spokenText("3×4=얼마인가요?"),
        )
        assertEquals(
            "10 나누기 2 빼기 1",
            ProblemReadingSettings.spokenText("10÷2-1"),
        )
        assertEquals(
            "4분의 3 더하기 2분의 1",
            ProblemReadingSettings.spokenText("3/4+1/2"),
        )
    }
}