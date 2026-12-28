package com.kimsh5725.studyreward

import org.junit.Assert.assertEquals
import org.junit.Test

class LessonVoiceTest {

    @Test
    fun keyMatchesManifestExamples() {
        // 피클 manifest 스펙 예시 (2026-12-28).
        assertEquals("a037409af536", LessonVoice.keyFor("천"))
        assertEquals(
            "29a0df872718",
            LessonVoice.keyFor(
                "백이 아홉 개면 구백! 여기에 백을 하나 더하면 천! " +
                    "구백에 백을 더하면 천이에요!",
            ),
        )
    }

    @Test
    fun normalizeCollapsesWhitespace() {
        assertEquals(
            LessonVoice.keyFor("천 원"),
            LessonVoice.keyFor("  천   원  "),
        )
        assertEquals("천 원", LessonVoice.normalize(" 천\n원 "))
    }
}
