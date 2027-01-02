package com.kimsh5725.studyreward.domain

/**
 * Hybrid structured logging, pure part (v0.10.32).
 *
 * The schema is a fixed whitelist on purpose: an event name from
 * [EVENTS], a role, an optional error [code] shaped like
 * PERMISSION_DENIED, and optional numbers. There is no free-text
 * field, so answers, tokens, names and other personal data cannot
 * enter the log even by accident. Lines are JSONL; the on-device
 * ring buffer keeps at most [MAX_BYTES] of the newest lines.
 */
object AppLog {

    const val MAX_BYTES = 200_000

    val EVENTS: Set<String> = setOf(
        "app_start", "app_resume", "crash",
        "sync_ok", "sync_fail",
        "heartbeat_ok", "heartbeat_fail",
        "ledger_fetch_ok", "ledger_fetch_fail",
        "diag_upload_ok", "diag_upload_fail",
        "quiz_finish", "lock_on", "lock_off",
        "screen_off_pause", "screen_on_resume",
        "lesson_voice_fail", "swipe_fail",
        "ssot_shadow", "ssot_derived",
        // v0.10.220: message send/receive/reply and RTDB hint
        // publish/receive. The rtdb_signal_*_fail names were
        // already logged by RtdbSignal but never whitelisted, so
        // encode() silently dropped every one of them.
        "message_send_ok", "message_send_fail",
        "message_recv_ok", "message_reply_ok", "message_reply_fail",
        "message_reply_recv_ok",
        "rtdb_signal_publish_ok", "rtdb_signal_publish_fail",
        "rtdb_signal_recv", "rtdb_signal_listen_fail",
        "rtdb_signal_unavailable", "rtdb_signal_mirror_fail",
    )

    private val ROLES = setOf("parent", "child", "unknown")
    private val CODE_PATTERN = Regex("[A-Z0-9_]{1,40}")

    fun isError(event: String): Boolean =
        event.endsWith("_fail") || event == "crash"

    /**
     * One JSONL line, or null when [event] is not whitelisted.
     * A [code] that is not shaped like an error code is dropped,
     * never written raw.
     */
    fun encode(
        tsMs: Long,
        event: String,
        role: String = "unknown",
        code: String? = null,
        count: Int? = null,
        minutes: Int? = null,
        score: Int? = null,
        // SSOT derivation (#15): derived vs legacy seconds.
        // Numbers only, like every other field here.
        derivedSec: Int? = null,
        legacySec: Int? = null,
        diffSec: Int? = null,
    ): String? {
        if (event !in EVENTS) return null
        val safeRole = if (role in ROLES) role else "unknown"
        val safeCode = code?.uppercase()?.takeIf { CODE_PATTERN.matches(it) }
        return buildString {
            append("{\"ts\":").append(tsMs)
            append(",\"event\":\"").append(event).append('"')
            append(",\"role\":\"").append(safeRole).append('"')
            safeCode?.let { append(",\"code\":\"").append(it).append('"') }
            count?.let { append(",\"count\":").append(it.coerceIn(0, 100_000)) }
            minutes?.let { append(",\"minutes\":").append(it.coerceIn(0, 100_000)) }
            score?.let { append(",\"score\":").append(it.coerceIn(0, 100)) }
            derivedSec?.let {
                append(",\"derived\":").append(it.coerceIn(0, 100_000))
            }
            legacySec?.let {
                append(",\"legacy\":").append(it.coerceIn(0, 100_000))
            }
            diffSec?.let {
                append(",\"diff\":").append(it.coerceIn(-100_000, 100_000))
            }
            append('}')
        }
    }

    /** Newest lines that fit in [maxBytes] (UTF-8, newline included). */
    fun trim(lines: List<String>, maxBytes: Int = MAX_BYTES): List<String> {
        var total = 0
        val kept = mutableListOf<String>()
        for (line in lines.asReversed()) {
            val size = line.toByteArray(Charsets.UTF_8).size + 1
            if (total + size > maxBytes) break
            total += size
            kept.add(line)
        }
        return kept.asReversed()
    }

    /** Tail of the log for a diagnostics summary upload / copy. */
    fun summary(lines: List<String>, maxChars: Int = 8_000): String {
        val tail = mutableListOf<String>()
        var total = 0
        for (line in lines.asReversed()) {
            if (total + line.length + 1 > maxChars) break
            total += line.length + 1
            tail.add(line)
        }
        return tail.asReversed().joinToString("\n")
    }
}
