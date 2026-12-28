package com.kimsh5725.studyreward

import java.security.MessageDigest

/**
 * Pure manifest key rule, split from LessonVoice so JVM unit tests
 * never initialize the Android player object (CI #247-#250).
 */
internal object LessonVoiceKey {

    /** 앞뒤 공백 제거 + 연속 공백 1칸 (피클 manifest 키 규칙). */
    fun normalize(text: String): String =
        text.trim().replace(Regex("\\s+"), " ")

    fun keyFor(text: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest(normalize(text).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
            .take(12)
    }
}
