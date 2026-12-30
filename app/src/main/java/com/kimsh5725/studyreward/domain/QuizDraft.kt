package com.kimsh5725.studyreward.domain

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * In-progress quiz draft (임시저장, 2026-12-23 user request): quitting
 * or backgrounding mid-quiz keeps the answered questions and the
 * half-typed current answer so the child can 이어서 풀기 from the
 * child home. Stored per childId in local prefs only; a draft from
 * before the 06:00 reset (different [dayKey]) is discarded, and
 * submitting the result clears it. The sessionId is kept so the
 * reward credit stays idempotent across a resume.
 */
data class QuizDraft(
    val childId: String,
    val sessionId: String,
    val dayKey: String,
    val questionIds: List<String>,
    val queueIds: List<String>,
    val queueIndex: Int,
    val retryPhase: Boolean,
    val firstAnswers: Map<String, String>,
    val retryAnswers: Map<String, String>,
    /** Half-typed answer on the current question ("" when none). */
    val currentInput: String,
    val savedAtMs: Long,
    /** Active solving seconds so far, excluding time away (v0.10.29). */
    val elapsedSeconds: Long = 0L,
    /** Submitted (locked) question ids (v0.10.170). */
    val submittedFirstIds: List<String> = emptyList(),
    val submittedRetryIds: List<String> = emptyList(),
) {
    /** 1-based position for the 이어서 풀기 (n/m) label. */
    val progressLabel: String
        get() = "${(queueIndex + 1).coerceAtMost(queueIds.size)}/${queueIds.size}"

    fun isForToday(todayKey: String): Boolean = dayKey == todayKey

    fun serialize(): String {
        fun enc(value: String): String =
            URLEncoder.encode(value, "UTF-8")
        fun encList(values: List<String>): String =
            values.joinToString(",") { enc(it) }
        fun encMap(values: Map<String, String>): String =
            values.entries.joinToString(",") { "${enc(it.key)}=${enc(it.value)}" }
        return listOf(
            "v1",
            enc(childId),
            enc(sessionId),
            enc(dayKey),
            encList(questionIds),
            encList(queueIds),
            queueIndex.toString(),
            if (retryPhase) "1" else "0",
            encMap(firstAnswers),
            encMap(retryAnswers),
            enc(currentInput),
            savedAtMs.toString(),
            elapsedSeconds.toString(),
            encList(submittedFirstIds),
            encList(submittedRetryIds),
        ).joinToString("\n")
    }

    companion object {
        fun deserialize(raw: String?): QuizDraft? {
            if (raw.isNullOrBlank()) return null
            val lines = raw.split("\n")
            // 12 lines: pre-v0.10.29 (no elapsed), 13: pre-v0.10.170
            // (no submitted locks), 15: current.
            if ((lines.size != 12 && lines.size != 13 &&
                    lines.size != 15) || lines[0] != "v1"
            ) {
                return null
            }
            fun dec(value: String): String = URLDecoder.decode(value, "UTF-8")
            fun decList(value: String): List<String> =
                if (value.isEmpty()) emptyList()
                else value.split(",").map { dec(it) }
            fun decMap(value: String): Map<String, String> =
                if (value.isEmpty()) emptyMap()
                else value.split(",").mapNotNull { entry ->
                    val eq = entry.indexOf('=')
                    if (eq < 0) null
                    else dec(entry.substring(0, eq)) to dec(entry.substring(eq + 1))
                }.toMap()
            val questionIds = decList(lines[4])
            val queueIds = decList(lines[5])
            val queueIndex = lines[6].toIntOrNull() ?: return null
            if (questionIds.isEmpty() || queueIds.isEmpty()) return null
            if (queueIndex !in queueIds.indices) return null
            return QuizDraft(
                childId = dec(lines[1]),
                sessionId = dec(lines[2]),
                dayKey = dec(lines[3]),
                questionIds = questionIds,
                queueIds = queueIds,
                queueIndex = queueIndex,
                retryPhase = lines[7] == "1",
                firstAnswers = decMap(lines[8]),
                retryAnswers = decMap(lines[9]),
                currentInput = dec(lines[10]),
                savedAtMs = lines[11].toLongOrNull() ?: 0L,
                elapsedSeconds = if (lines.size >= 13) {
                    lines[12].toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                } else {
                    0L
                },
                submittedFirstIds = if (lines.size == 15) {
                    decList(lines[13])
                } else {
                    emptyList()
                },
                submittedRetryIds = if (lines.size == 15) {
                    decList(lines[14])
                } else {
                    emptyList()
                },
            )
        }
    }
}
