package com.kimsh5725.studyreward.domain

/**
 * Unified log (user request 2026-12-28): one chronological list
 * merging the two on-device log sources the developer settings
 * already keep — the structured diagnostics log ([AppLog] JSONL)
 * and the hash-chained lock events ([LockEvent]). Pure parsing /
 * labelling / filtering so the page in UnifiedLogPage.kt stays a
 * thin renderer and the merge rules are unit-tested.
 */
object UnifiedLog {

    enum class Category(val label: String) {
        ALL("전체"),
        ERROR("오류"),
        SYNC("동기화"),
        LOCK("잠금"),
        APP("앱"),
    }

    data class Entry(
        val atMs: Long,
        val category: Category,
        val title: String,
        val detail: String,
        val isError: Boolean,
    ) {
        /** One plain-text line for copy/share from the log page. */
        fun toLine(timeText: String): String =
            if (detail.isBlank()) {
                "$timeText [${category.label}] $title"
            } else {
                "$timeText [${category.label}] $title · $detail"
            }
    }

    private val TS = Regex(""""ts":(\d+)""")
    private val EVENT = Regex(""""event":"([a-z_]+)"""")
    private val ROLE = Regex(""""role":"([a-z]+)"""")
    private val CODE = Regex(""""code":"([A-Z0-9_]+)"""")
    private val COUNT = Regex(""""count":(\d+)""")
    private val MINUTES = Regex(""""minutes":(\d+)""")
    private val SCORE = Regex(""""score":(\d+)"""")

    /** Korean label per whitelisted [AppLog.EVENTS] name. */
    fun diagTitle(event: String): String = when (event) {
        "app_start" -> "앱 시작"
        "app_resume" -> "앱 복귀"
        "crash" -> "앱 비정상 종료"
        "sync_ok" -> "동기화 성공"
        "sync_fail" -> "동기화 실패"
        "heartbeat_ok" -> "하트비트 성공"
        "heartbeat_fail" -> "하트비트 실패"
        "ledger_fetch_ok" -> "원장 수신 성공"
        "ledger_fetch_fail" -> "원장 수신 실패"
        "diag_upload_ok" -> "진단 요약 업로드 성공"
        "diag_upload_fail" -> "진단 요약 업로드 실패"
        "quiz_finish" -> "문제 풀이 완료"
        "lock_on" -> "잠금 켜짐"
        "lock_off" -> "잠금 꺼짐"
        "screen_off_pause" -> "화면 꺼짐(차감 일시정지)"
        "screen_on_resume" -> "화면 켜짐(차감 재개)"
        else -> event
    }

    fun diagCategory(event: String): Category = when {
        AppLog.isError(event) -> Category.ERROR
        event.startsWith("sync_") || event.startsWith("heartbeat_") ||
            event.startsWith("ledger_fetch_") ||
            event.startsWith("diag_upload_") -> Category.SYNC
        event == "lock_on" || event == "lock_off" -> Category.LOCK
        else -> Category.APP
    }

    /** Parse one [AppLog] JSONL line; null for anything malformed. */
    fun parseDiagLine(line: String): Entry? {
        val atMs = TS.find(line)?.groupValues?.get(1)?.toLongOrNull()
            ?: return null
        val event = EVENT.find(line)?.groupValues?.get(1) ?: return null
        if (event !in AppLog.EVENTS) return null
        val parts = mutableListOf<String>()
        when (ROLE.find(line)?.groupValues?.get(1)) {
            "parent" -> parts.add("부모 기기")
            "child" -> parts.add("자녀 기기")
        }
        CODE.find(line)?.groupValues?.get(1)?.let { parts.add(it) }
        COUNT.find(line)?.groupValues?.get(1)?.let { parts.add("${it}건") }
        MINUTES.find(line)?.groupValues?.get(1)?.let { parts.add("${it}분") }
        SCORE.find(line)?.groupValues?.get(1)?.let { parts.add("${it}점") }
        return Entry(
            atMs = atMs,
            category = diagCategory(event),
            title = diagTitle(event),
            detail = parts.joinToString(" · "),
            isError = AppLog.isError(event),
        )
    }

    fun lockTitle(type: LockEventType): String = when (type) {
        LockEventType.LOCK_ON -> "잠금 켜짐"
        LockEventType.LOCK_OFF -> "잠금 꺼짐"
        LockEventType.GUARD_ESCAPED -> "잠금 이탈 감지"
        LockEventType.BLOCKED_APP -> "앱 차단"
        LockEventType.SETTINGS_ATTEMPT -> "설정 진입 시도"
        LockEventType.PERM_REVOKED -> "권한 해제 감지"
        LockEventType.HEARTBEAT -> "잠금 하트비트"
        LockEventType.CLOCK_JUMP -> "기기 시각 변경 감지"
        LockEventType.UNVERIFIABLE_GAP -> "확인 불가 구간"
        LockEventType.ADMIN_ENABLED -> "삭제 방지 켜짐"
        LockEventType.ADMIN_DISABLED -> "삭제 방지 꺼짐"
    }

    private val LOCK_ERRORS = setOf(
        LockEventType.GUARD_ESCAPED,
        LockEventType.PERM_REVOKED,
        LockEventType.CLOCK_JUMP,
        LockEventType.UNVERIFIABLE_GAP,
        LockEventType.SETTINGS_ATTEMPT,
        LockEventType.ADMIN_DISABLED,
    )

    fun fromLockEvent(event: LockEvent): Entry {
        val isError = event.type in LOCK_ERRORS
        val parts = mutableListOf<String>()
        if (event.pkg.isNotBlank()) parts.add(event.pkg)
        if (event.recoverMs >= 0) {
            parts.add("복구 ${(event.recoverMs / 1000)}초")
        }
        parts.add("#${event.seq}")
        return Entry(
            atMs = event.atMs,
            category = if (isError) Category.ERROR else Category.LOCK,
            title = lockTitle(event.type),
            detail = parts.joinToString(" · "),
            isError = isError,
        )
    }

    /**
     * Merge both sources newest-first. Lock heartbeats are dropped:
     * they fire on a fixed interval and would bury every real event
     * (the heartbeat success/failure diag lines already cover liveness).
     */
    fun merge(diagText: String, lockEvents: List<LockEvent>): List<Entry> {
        val diag = diagText.lines()
            .filter { it.isNotBlank() }
            .mapNotNull { parseDiagLine(it) }
        val lock = lockEvents
            .filter { it.type != LockEventType.HEARTBEAT }
            .map { fromLockEvent(it) }
        return (diag + lock).sortedByDescending { it.atMs }
    }

    fun filter(
        entries: List<Entry>,
        category: Category,
        query: String,
    ): List<Entry> {
        val q = query.trim().lowercase()
        return entries.filter { entry ->
            (category == Category.ALL || entry.category == category) &&
                (q.isEmpty() ||
                    entry.title.lowercase().contains(q) ||
                    entry.detail.lowercase().contains(q) ||
                    entry.category.label.contains(q))
        }
    }
}
