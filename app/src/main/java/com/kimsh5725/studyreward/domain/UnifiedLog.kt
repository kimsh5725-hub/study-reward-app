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
        ACTIVITY("활동"),
    }

    data class Entry(
        val atMs: Long,
        val category: Category,
        val title: String,
        val detail: String,
        val isError: Boolean,
        /** Who acted (아빠/엄마/자녀 이름/부모 기기/자녀 기기). */
        val actor: String = "",
        /** 정상 / 오류 / 차단 — the 상태 filter axis. */
        val status: String = if (isError) "오류" else "정상",
    ) {
        /** One plain-text line for copy/share from the log page. */
        fun toLine(timeText: String): String =
            if (detail.isBlank()) {
                "$timeText [${category.label}] $actor $title"
            } else {
                "$timeText [${category.label}] $actor $title · $detail"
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
        "message_send_ok" -> "메시지 전송"
        "message_send_fail" -> "메시지 전송 실패"
        "message_recv_ok" -> "메시지 수신"
        "message_reply_ok" -> "메시지 답장 전송"
        "message_reply_fail" -> "메시지 답장 실패"
        "message_reply_recv_ok" -> "답장 수신"
        "rtdb_signal_publish_ok" -> "실시간 힌트 전송"
        "rtdb_signal_publish_fail" -> "실시간 힌트 전송 실패"
        "rtdb_signal_recv" -> "실시간 힌트 수신"
        "rtdb_signal_listen_fail" -> "실시간 힌트 수신 실패"
        "rtdb_signal_unavailable" -> "실시간 힌트 사용 불가"
        "rtdb_signal_mirror_fail" -> "실시간 힌트 멤버 동기화 실패"
        else -> event
    }

    // Keep the original category even for failures (Gemini review
    // 2026-12-28): a sync failure belongs under 동기화 as well as
    // 오류, and the 오류 filter matches on isError in [filter].
    fun diagCategory(event: String): Category = when {
        event.startsWith("sync_") || event.startsWith("heartbeat_") ||
            event.startsWith("ledger_fetch_") ||
            event.startsWith("diag_upload_") ||
            event.startsWith("rtdb_signal_") -> Category.SYNC
        event.startsWith("message_") -> Category.ACTIVITY
        event == "lock_on" || event == "lock_off" -> Category.LOCK
        AppLog.isError(event) -> Category.ERROR
        else -> Category.APP
    }

    /**
     * Parse one [AppLog] JSONL line; null for anything malformed.
     * [parentActor] is this device's signed-in parent name (아빠/엄마):
     * the diag line only stores role=parent, and labelling it the
     * generic "부모 기기" hid whose phone the sync came from
     * (2026-12-29 user: 엄마 기록이 통합 로그에 안 보인다).
     */
    fun parseDiagLine(
        line: String,
        parentActor: String = "부모 기기",
    ): Entry? {
        val atMs = TS.find(line)?.groupValues?.get(1)?.toLongOrNull()
            ?: return null
        val event = EVENT.find(line)?.groupValues?.get(1) ?: return null
        if (event !in AppLog.EVENTS) return null
        val parts = mutableListOf<String>()
        val actor = when (ROLE.find(line)?.groupValues?.get(1)) {
            "parent" -> parentActor.ifBlank { "부모 기기" }
            "child" -> "자녀 기기"
            else -> ""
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
            actor = actor,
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
            category = Category.LOCK,
            title = lockTitle(event.type),
            detail = parts.joinToString(" · "),
            isError = isError,
            actor = "자녀 기기",
            status = when (event.type) {
                LockEventType.BLOCKED_APP,
                LockEventType.SETTINGS_ATTEMPT -> "차단"
                else -> if (isError) "오류" else "정상"
            },
        )
    }

    /**
     * Merge both sources newest-first. Lock heartbeats are dropped:
     * they fire on a fixed interval and would bury every real event
     * (the heartbeat success/failure diag lines already cover liveness).
     */
    private val ACTOR = Regex(""""actor":"([^"]*)"""")
    private val AUDIT_CATEGORY = Regex(""""category":"([^"]*)"""")
    private val TITLE = Regex(""""title":"([^"]*)"""")
    private val DETAIL = Regex(""""detail":"([^"]*)"""")
    private val STATUS = Regex(""""status":"([^"]*)"""")

    /** Parse one AuditLog JSONL line (actor + menu/event title). */
    fun parseAuditLine(line: String): Entry? {
        val atMs = TS.find(line)?.groupValues?.get(1)?.toLongOrNull()
            ?: return null
        val title = TITLE.find(line)?.groupValues?.get(1)
            ?.takeIf { it.isNotBlank() } ?: return null
        val status = STATUS.find(line)?.groupValues?.get(1)
            ?.takeIf { it in setOf("정상", "오류", "차단") } ?: "정상"
        val category =
            categoryFromLabel(AUDIT_CATEGORY.find(line)?.groupValues?.get(1))
        return Entry(
            atMs = atMs,
            category = category,
            title = title,
            detail = DETAIL.find(line)?.groupValues?.get(1).orEmpty(),
            isError = status != "정상",
            actor = ACTOR.find(line)?.groupValues?.get(1).orEmpty(),
            status = status,
        )
    }

    /**
     * Synced reward-ledger entry as a log line: this is the
     * cross-device part — a bonus a parent granted on their phone
     * and a quiz a child finished on theirs both land here with
     * the actor's name.
     */
    fun fromLedgerEntry(entry: RewardEntry, childName: String): Entry {
        val title = when {
            entry.sessionId.startsWith("lesson-") -> "공부 완료"
            entry.sessionId.startsWith("challenge-") -> "도전문제 완료"
            entry.sessionId.startsWith("settle-") -> "06:00 정산"
            entry.sessionId.startsWith("bonus-") -> "부모 보너스 지급"
            entry.sessionId.startsWith("parent-correct-") -> "부모 정답 처리"
            entry.sessionId.startsWith("parent-report-") -> "문제 신고"
            entry.practice -> "연습 문제 풀이"
            entry.kind == RewardEntryKind.SPEND -> "시간 사용"
            entry.kind == RewardEntryKind.PENALTY -> "벌점 차감"
            else -> "문제풀이 보상"
        }
        val parts = mutableListOf<String>()
        if (childName.isNotBlank()) parts.add(childName)
        val minutes = entry.deltaMinutes
        parts.add(if (minutes >= 0) "+${minutes}분" else "${minutes}분")
        if (entry.totalQuestions > 0) {
            parts.add("${entry.score}점/${entry.totalQuestions}문제")
        }
        return Entry(
            atMs = entry.createdAtMs,
            category = Category.ACTIVITY,
            title = title,
            detail = parts.joinToString(" · "),
            isError = false,
            actor = entry.actorName.ifBlank { childName },
            status = "정상",
        )
    }

    fun categoryFromLabel(label: String?): Category = when (label) {
        "오류" -> Category.ERROR
        "동기화" -> Category.SYNC
        "잠금" -> Category.LOCK
        "활동" -> Category.ACTIVITY
        else -> Category.APP
    }

    /**
     * One shared audit entry downloaded from Firestore
     * (families/{id}/auditLog): a parent phone uploads its own
     * menu/activity/sync audit lines so the other parent's unified
     * log shows them under that parent's name. Before this, audit
     * and diag lines lived only in each phone's local files, so
     * 엄마's registration/sync/menu activity never reached 아빠's
     * phone at all (2026-12-29).
     */
    fun fromSharedAudit(
        atMs: Long,
        actor: String,
        categoryLabel: String,
        title: String,
        detail: String,
        status: String,
    ): Entry? {
        if (atMs <= 0L || title.isBlank()) return null
        val safeStatus = status.takeIf {
            it in setOf("정상", "오류", "차단")
        } ?: "정상"
        return Entry(
            atMs = atMs,
            category = categoryFromLabel(categoryLabel),
            title = title.take(120),
            detail = detail.take(120),
            isError = safeStatus != "정상",
            actor = actor.take(40),
            status = safeStatus,
        )
    }

    /**
     * A registered parent, synthesised from their parentPins
     * record (actorName + updatedAtMs): registrations that happened
     * before shared audit entries existed still show up, so 엄마
     * appears in the log even for the original sign-up.
     */
    fun fromParentRegistration(actorName: String, atMs: Long): Entry? {
        if (atMs <= 0L || actorName.isBlank()) return null
        return Entry(
            atMs = atMs,
            category = Category.ACTIVITY,
            title = "부모 등록",
            detail = "부모 PIN 등록·동기화",
            isError = false,
            actor = actorName.take(40),
            status = "정상",
        )
    }

    fun merge(
        diagText: String,
        lockEvents: List<LockEvent>,
        auditText: String = "",
        ledgerEntries: List<Entry> = emptyList(),
        sharedEntries: List<Entry> = emptyList(),
        parentActor: String = "부모 기기",
    ): List<Entry> {
        val diag = diagText.lines()
            .filter { it.isNotBlank() }
            .mapNotNull { parseDiagLine(it, parentActor) }
        val lock = lockEvents
            .filter { it.type != LockEventType.HEARTBEAT }
            .map { fromLockEvent(it) }
        val audit = auditText.lines()
            .filter { it.isNotBlank() }
            .mapNotNull { parseAuditLine(it) }
        // This phone's own audit lines come back down as shared
        // entries too; the local copy wins so nothing shows twice.
        fun key(e: Entry) = "${e.atMs}|${e.actor}|${e.title}"
        val localKeys = audit.map { key(it) }.toSet()
        val shared = sharedEntries
            .filter { key(it) !in localKeys }
            .distinctBy { key(it) }
        return (diag + lock + audit + ledgerEntries + shared)
            .sortedByDescending { it.atMs }
    }

    fun filter(
        entries: List<Entry>,
        category: Category,
        query: String,
        actor: String = "",
        status: String = "",
    ): List<Entry> {
        val q = query.trim().lowercase()
        return entries.filter { entry ->
            (category == Category.ALL || entry.category == category ||
                (category == Category.ERROR && entry.isError)) &&
                (actor.isEmpty() || entry.actor == actor) &&
                (status.isEmpty() || entry.status == status) &&
                (q.isEmpty() ||
                    entry.title.lowercase().contains(q) ||
                    entry.detail.lowercase().contains(q) ||
                    entry.actor.lowercase().contains(q) ||
                    entry.category.label.contains(q))
        }
    }

    /** Distinct actors present, for the 사용자 filter. */
    fun actors(entries: List<Entry>): List<String> =
        entries.map { it.actor }.filter { it.isNotBlank() }.distinct()
}
