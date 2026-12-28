package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedLogTest {

    @Test
    fun parseDiagLineLabelsAndCategories() {
        val fail = UnifiedLog.parseDiagLine(
            AppLog.encode(
                100L, "sync_fail", role = "child",
                code = "PERMISSION_DENIED",
            )!!,
        )!!
        assertEquals(UnifiedLog.Category.ERROR, fail.category)
        assertEquals("동기화 실패", fail.title)
        assertTrue(fail.detail.contains("자녀 기기"))
        assertTrue(fail.detail.contains("PERMISSION_DENIED"))
        assertTrue(fail.isError)

        val ok = UnifiedLog.parseDiagLine(
            AppLog.encode(200L, "heartbeat_ok", role = "parent")!!,
        )!!
        assertEquals(UnifiedLog.Category.SYNC, ok.category)

        val quiz = UnifiedLog.parseDiagLine(
            AppLog.encode(
                300L, "quiz_finish", count = 10, minutes = 15, score = 90,
            )!!,
        )!!
        assertEquals(UnifiedLog.Category.APP, quiz.category)
        assertTrue(quiz.detail.contains("15분"))

        // 깨진 줄과 화이트리스트 밖 이벤트는 버린다.
        assertNull(UnifiedLog.parseDiagLine("not json"))
        assertNull(
            UnifiedLog.parseDiagLine(
                """{"ts":1,"event":"free_text","role":"child"}""",
            ),
        )
    }

    @Test
    fun mergeIsNewestFirstAndDropsLockHeartbeats() {
        val diag = listOf(
            AppLog.encode(100L, "app_start", role = "parent")!!,
            AppLog.encode(300L, "sync_ok", role = "child")!!,
        ).joinToString("\n")
        val lock = listOf(
            LockEvent(seq = 1, atMs = 200L, type = LockEventType.LOCK_ON),
            LockEvent(seq = 2, atMs = 400L, type = LockEventType.HEARTBEAT),
            LockEvent(
                seq = 3, atMs = 500L,
                type = LockEventType.BLOCKED_APP, pkg = "com.example.game",
            ),
        )
        val merged = UnifiedLog.merge(diag, lock)
        assertEquals(listOf(500L, 300L, 200L, 100L), merged.map { it.atMs })
        assertEquals("앱 차단", merged[0].title)
        assertEquals(UnifiedLog.Category.LOCK, merged[0].category)
        assertTrue(merged[0].detail.contains("com.example.game"))
    }

    @Test
    fun lockErrorsLandInErrorCategory() {
        val entry = UnifiedLog.fromLockEvent(
            LockEvent(seq = 1, atMs = 1L, type = LockEventType.PERM_REVOKED),
        )
        assertEquals(UnifiedLog.Category.ERROR, entry.category)
        assertTrue(entry.isError)
    }

    @Test
    fun filterByCategoryAndQuery() {
        val entries = UnifiedLog.merge(
            listOf(
                AppLog.encode(100L, "app_start")!!,
                AppLog.encode(200L, "sync_fail", code = "UNAVAILABLE")!!,
            ).joinToString("\n"),
            listOf(
                LockEvent(seq = 1, atMs = 300L, type = LockEventType.LOCK_OFF),
            ),
        )
        assertEquals(
            1,
            UnifiedLog.filter(entries, UnifiedLog.Category.ERROR, "").size,
        )
        assertEquals(
            1,
            UnifiedLog.filter(entries, UnifiedLog.Category.ALL, "unavailable")
                .size,
        )
        assertEquals(
            1,
            UnifiedLog.filter(entries, UnifiedLog.Category.LOCK, "잠금").size,
        )
        assertEquals(
            0,
            UnifiedLog.filter(entries, UnifiedLog.Category.SYNC, "").size,
        )
    }
}
