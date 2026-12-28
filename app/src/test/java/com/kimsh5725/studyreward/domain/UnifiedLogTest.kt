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
        assertEquals(UnifiedLog.Category.SYNC, fail.category)
        assertEquals("동기화 실패", fail.title)
        // 행위자는 detail이 아니라 actor 필드로 분리됐다(v0.10.116).
        assertEquals("자녀 기기", fail.actor)
        assertEquals("오류", fail.status)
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
    fun lockErrorsKeepLockCategoryAndMatchErrorFilter() {
        val entry = UnifiedLog.fromLockEvent(
            LockEvent(seq = 1, atMs = 1L, type = LockEventType.PERM_REVOKED),
        )
        // 원래 종류(잠금)를 유지하고 오류 필터는 isError로 걸린다.
        assertEquals(UnifiedLog.Category.LOCK, entry.category)
        assertTrue(entry.isError)
        assertEquals(
            1,
            UnifiedLog.filter(
                listOf(entry), UnifiedLog.Category.ERROR, "",
            ).size,
        )
        assertEquals(
            1,
            UnifiedLog.filter(
                listOf(entry), UnifiedLog.Category.LOCK, "",
            ).size,
        )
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
        // 동기화 실패도 동기화 종류에 남는다.
        assertEquals(
            1,
            UnifiedLog.filter(entries, UnifiedLog.Category.SYNC, "").size,
        )
    }

    @Test
    fun actorAndStatusFilters() {
        val audit = listOf(
            """{"ts":100,"actor":"아빠","category":"앱","title":"부모 홈 메뉴","detail":"","status":"정상"}""",
            """{"ts":200,"actor":"엄마","category":"활동","title":"부모 PIN 확인 실패","detail":"","status":"차단"}""",
            """{"ts":300,"actor":"나은","category":"활동","title":"문제 풀이 완료","detail":"90점","status":"정상"}""",
        ).joinToString("\n")
        val entries = UnifiedLog.merge("", emptyList(), auditText = audit)
        assertEquals(listOf("나은", "엄마", "아빠"), UnifiedLog.actors(entries))
        assertEquals(
            1,
            UnifiedLog.filter(
                entries, UnifiedLog.Category.ALL, "", actor = "엄마",
            ).size,
        )
        assertEquals(
            1,
            UnifiedLog.filter(
                entries, UnifiedLog.Category.ALL, "", status = "차단",
            ).size,
        )
        assertEquals(
            2,
            UnifiedLog.filter(
                entries, UnifiedLog.Category.ALL, "", status = "정상",
            ).size,
        )
        // 차단 기록도 원래 종류(활동)를 유지하고 오류 필터에 걸린다.
        assertEquals(
            UnifiedLog.Category.ACTIVITY,
            entries.first { it.status == "차단" }.category,
        )
        assertEquals(
            1,
            UnifiedLog.filter(entries, UnifiedLog.Category.ERROR, "").size,
        )
        // 깨진 감사 줄은 버린다.
        assertNull(UnifiedLog.parseAuditLine("nope"))
    }

    @Test
    fun ledgerEntryNamesActor() {
        val bonus = RewardEntry(
            sessionId = "bonus-1", childId = "child-1",
            creditedMinutes = 10, computedMinutes = 10,
            score = 0, totalQuestions = 0, firstCorrect = 0,
            retryCorrect = 0, practice = false,
            createdAtMs = 100L, dayKey = "2026-12-28",
            actorName = "아빠",
        )
        val entry = UnifiedLog.fromLedgerEntry(bonus, "나은")
        assertEquals("아빠", entry.actor)
        assertEquals("부모 보너스 지급", entry.title)
        assertEquals(UnifiedLog.Category.ACTIVITY, entry.category)
        assertTrue(entry.detail.contains("나은"))
        assertTrue(entry.detail.contains("+10분"))

        val quiz = bonus.copy(
            sessionId = "quiz-1", actorName = "",
            score = 90, totalQuestions = 10,
        )
        assertEquals("나은", UnifiedLog.fromLedgerEntry(quiz, "나은").actor)
    }
}
