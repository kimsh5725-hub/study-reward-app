package com.kimsh5725.studyreward.diag

import android.content.Context
import java.io.File

/**
 * Actor audit log (user request 2026-12-28): who did what, when.
 * Several people share this app (two parents, children, several
 * devices), so the unified log needs the acting person, not only
 * the event. Unlike [DiagLog] this file intentionally carries the
 * actor's display name (아빠/엄마/자녀 이름) — the same names the
 * record tab already shows — but never PINs, answers or tokens:
 * callers pass short fixed titles and [sanitize] strips anything
 * quote/newline shaped before it reaches disk.
 *
 * Local JSONL ring buffer; cross-device events (quiz, bonus,
 * penalty, spend) already arrive through the synced reward ledger
 * and are merged into the unified log from there.
 */
object AuditLog {

    private const val MAX_BYTES = 512_000
    private const val DEDUPE_MS = 90_000L

    private val lock = Any()
    private var lastKey: String = ""
    private var lastAtMs: Long = 0L

    /**
     * Append one audit line. Returns its timestamp when the line
     * was recorded, null when deduped/blank — the caller uploads
     * exactly the recorded lines to the shared audit log so the
     * other parent's phone sees them too (2026-12-29).
     */
    fun log(
        context: Context,
        actor: String,
        category: String,
        title: String,
        detail: String = "",
        status: String = "정상",
        dedupe: Boolean = false,
    ): Long? {
        val now = System.currentTimeMillis()
        val safeActor = sanitize(actor).ifBlank { "알 수 없음" }
        val safeTitle = sanitize(title)
        if (safeTitle.isBlank()) return null
        synchronized(lock) {
            val key = "$safeActor|$safeTitle"
            if (dedupe && key == lastKey && now - lastAtMs < DEDUPE_MS) {
                return null
            }
            lastKey = key
            lastAtMs = now
            try {
                val file = logFile(context.applicationContext)
                file.parentFile?.mkdirs()
                val line = buildString {
                    append("{\"ts\":").append(now)
                    append(",\"actor\":\"").append(safeActor).append('"')
                    append(",\"category\":\"")
                        .append(sanitize(category)).append('"')
                    append(",\"title\":\"").append(safeTitle).append('"')
                    append(",\"detail\":\"")
                        .append(sanitize(detail)).append('"')
                    append(",\"status\":\"")
                        .append(sanitize(status)).append('"')
                    append('}')
                }
                file.appendText(line + "\n")
                if (file.length() > MAX_BYTES) {
                    val lines = file.readLines().filter { it.isNotBlank() }
                    var total = 0
                    val kept = mutableListOf<String>()
                    for (l in lines.asReversed()) {
                        val size = l.toByteArray(Charsets.UTF_8).size + 1
                        if (total + size > MAX_BYTES) break
                        total += size
                        kept.add(l)
                    }
                    file.writeText(
                        kept.asReversed().joinToString("\n", postfix = "\n"),
                    )
                }
            } catch (e: Exception) {
                // Logging must never break the app. The shared
                // upload still happens: a local write failure must
                // not hide the activity from the other parent.
            }
        }
        return now
    }

    fun exportText(context: Context): String = synchronized(lock) {
        try {
            val file = logFile(context.applicationContext)
            if (file.exists()) file.readText() else ""
        } catch (e: Exception) {
            ""
        }
    }

    private fun sanitize(value: String): String =
        value.replace('"', ' ').replace('\\', ' ')
            .replace('\n', ' ').replace('\r', ' ')
            .trim().take(120)

    private fun logFile(context: Context): File =
        File(File(context.filesDir, "diag"), "audit-log.jsonl")
}
