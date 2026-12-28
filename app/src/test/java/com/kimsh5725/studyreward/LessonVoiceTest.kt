package com.kimsh5725.studyreward

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LessonVoiceTest {

    @Test
    fun keyMatchesManifestExamples() {
        // 피클 manifest 스펙 예시 (2026-12-28).
        assertEquals("a037409af536", LessonVoiceKey.keyFor("천"))
        assertEquals(
            "29a0df872718",
            LessonVoiceKey.keyFor(
                "백이 아홉 개면 구백! 여기에 백을 하나 더하면 천! " +
                    "구백에 백을 더하면 천이에요!",
            ),
        )
    }

    @Test
    fun parseCanonicalManifest() {
        val parsed = LessonVoiceManifest.parse(
            """
            {"entries":{"a037409af536":{},"29a0df872718":{}},
             "lessons":{"g2s2_u1_l1":["a037409af536"]}}
            """.trimIndent(),
        )!!
        assertEquals(
            setOf("a037409af536", "29a0df872718"),
            parsed.keys,
        )
        assertEquals(
            listOf("a037409af536"),
            parsed.lessonKeys["g2s2_u1_l1"],
        )
    }

    @Test
    fun parseManifestVariants() {
        // entries 배열(문자열·객체·파일명) 형태.
        val arrayEntries = LessonVoiceManifest.parse(
            """
            {"entries":["a037409af536",
              {"key":"29a0df872718"},
              {"file":"dapulgo/0123456789ab.mp3"}]}
            """.trimIndent(),
        )!!
        assertEquals(
            setOf("a037409af536", "29a0df872718", "0123456789ab"),
            arrayEntries.keys,
        )
        // 루트 자체가 키 맵인 형태 + lessons 객체 값.
        val rootMap = LessonVoiceManifest.parse(
            """
            {"a037409af536":{},
             "lessons":{"g2s2_u1_l1":{"keys":["a037409af536"]}}}
            """.trimIndent(),
        )!!
        assertTrue("a037409af536" in rootMap.keys)
        assertEquals(
            listOf("a037409af536"),
            rootMap.lessonKeys["g2s2_u1_l1"],
        )
    }

    @Test
    fun parseRejectsErrorBodyAndEmptyManifest() {
        // Storage 403 응답 본문이 캐시에 남아도 키로 오인하지
        // 않는다.
        assertNull(
            LessonVoiceManifest.parse(
                "{\"error\":{\"code\":403," +
                    "\"message\":\"Permission denied.\"}}",
            ),
        )
        assertNull(LessonVoiceManifest.parse("""{"entries":{}}"""))
        assertNull(LessonVoiceManifest.parse("not json"))
    }

    @Test
    fun normalizeCollapsesWhitespace() {
        assertEquals(
            LessonVoiceKey.keyFor("천 원"),
            LessonVoiceKey.keyFor("  천   원  "),
        )
        assertEquals("천 원", LessonVoiceKey.normalize(" 천\n원 "))
    }
}
