package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLogTest {

    @Test
    fun whitelistBlocksFreeTextEventsAndCodes() {
        // 답안·토큰 같은 자유 텍스트가 들어갈 자리가 없다.
        assertNull(AppLog.encode(1L, "answer_text"))
        assertNull(AppLog.encode(1L, "user typed something"))
        val line = AppLog.encode(
            2L, "sync_fail", role = "child", code = "PERMISSION_DENIED",
        )!!
        assertTrue(line.contains("\"code\":\"PERMISSION_DENIED\""))
        // 코드 모양이 아닌 값은 버려진다.
        val dropped = AppLog.encode(
            3L, "sync_fail", code = "token abc-123",
        )!!
        assertFalse(dropped.contains("token"))
        assertFalse(dropped.contains("\"code\""))
        // 역할도 화이트리스트 밖이면 unknown.
        val role = AppLog.encode(4L, "app_start", role = "someone")!!
        assertTrue(role.contains("\"role\":\"unknown\""))
    }

    @Test
    fun messageAndHintEventsAreWhitelisted() {
        // v0.10.220: RtdbSignal already logged rtdb_signal_*_fail
        // but the whitelist dropped them; message traffic had no
        // events at all. Every name the callers log must encode.
        for (event in listOf(
            "message_send_ok", "message_send_fail",
            "message_recv_ok", "message_reply_ok",
            "message_reply_fail", "message_reply_recv_ok",
            "rtdb_signal_publish_ok", "rtdb_signal_publish_fail",
            "rtdb_signal_recv", "rtdb_signal_listen_fail",
            "rtdb_signal_unavailable", "rtdb_signal_mirror_fail",
        )) {
            assertTrue(event, AppLog.encode(1L, event) != null)
        }
        // 힌트 종류(kind)는 코드로 실린다.
        val hint = AppLog.encode(
            2L, "rtdb_signal_publish_ok", role = "child",
            code = "ledger", count = 7,
        )!!
        assertTrue(hint.contains("\"code\":\"LEDGER\""))
        assertTrue(hint.contains("\"count\":7"))
    }

    @Test
    fun numbersAreClamped() {
        val line = AppLog.encode(
            5L, "quiz_finish", count = -1, minutes = 30, score = 250,
        )!!
        assertTrue(line.contains("\"count\":0"))
        assertTrue(line.contains("\"minutes\":30"))
        assertTrue(line.contains("\"score\":100"))
    }

    @Test
    fun trimKeepsNewestWithinByteCap() {
        val lines = (1..100).map { "line-$it-" + "x".repeat(50) }
        val kept = AppLog.trim(lines, maxBytes = 600)
        assertTrue(kept.isNotEmpty())
        assertEquals(lines.last(), kept.last())
        val bytes = kept.sumOf { it.toByteArray(Charsets.UTF_8).size + 1 }
        assertTrue(bytes <= 600)
        // 순서는 오래된 것부터 유지된다.
        assertEquals(kept.sortedBy { lines.indexOf(it) }, kept)
    }

    @Test
    fun summaryIsTailWithinCharCap() {
        val lines = (1..50).map { "event-$it" }
        val summary = AppLog.summary(lines, maxChars = 40)
        assertTrue(summary.length <= 40)
        assertTrue(summary.endsWith("event-50"))
    }

    @Test
    fun lessonVoiceFailureIsWhitelistedError() {
        // 공부하기 음성 실패(예: manifest 403)가 조용히
        // 사라지지 않게 화이트리스트에 있어야 한다.
        val line = AppLog.encode(
            6L, "lesson_voice_fail", code = "MANIFEST_HTTP_403",
        )!!
        assertTrue(line.contains("\"code\":\"MANIFEST_HTTP_403\""))
        assertTrue(AppLog.isError("lesson_voice_fail"))
    }

    @Test
    fun ssotShadowNumbersAreWhitelistedAndClamped() {
        val line = AppLog.encode(
            7L, "ssot_shadow", code = "USED_DIFF", count = 12,
            minutes = 30, derivedSec = 600, legacySec = 840,
            diffSec = -240,
        )!!
        assertTrue(line.contains("\"derived\":600"))
        assertTrue(line.contains("\"legacy\":840"))
        assertTrue(line.contains("\"diff\":-240"))
        val clamped = AppLog.encode(
            8L, "ssot_shadow", derivedSec = -5, diffSec = -999_999,
        )!!
        assertTrue(clamped.contains("\"derived\":0"))
        assertTrue(clamped.contains("\"diff\":-100000"))
        assertFalse(AppLog.isError("ssot_shadow"))
    }

    @Test
    fun errorEventsFlushImmediately() {
        assertTrue(AppLog.isError("sync_fail"))
        assertTrue(AppLog.isError("crash"))
        assertFalse(AppLog.isError("sync_ok"))
    }
}
