package com.kimsh5725.studyreward.domain

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Local study history (v0.10.5): one record per finished session so the
 * child home "오늘의 공부" card, today's history and the wrong-question
 * view survive an app restart. The reward ledger keeps balances; this
 * keeps what was actually answered. Parent preview sessions are never
 * recorded (caller decides). Idempotent by sessionId, append-only.
 */
data class StudyRecord(
    val sessionId: String,
    val childId: String,
    val dayKey: String,
    val createdAtMs: Long,
    val score: Int,
    val totalQuestions: Int,
    val firstCorrect: Int,
    val retryCorrect: Int,
    val creditedMinutes: Int,
    val allowanceWon: Int,
    val perfectBonusMinutes: Int,
    val perfectBonusWon: Int,
    /** Questions wrong on the first pass, in quiz order. */
    val wrongQuestionIds: List<String>,
    val firstAnswers: Map<String, String>,
    val retryAnswers: Map<String, String>,
    /** Every question of the session in quiz order (v0.10.26).
     *  Empty on records written before 문항별 상세 existed. */
    val questionIds: List<String> = emptyList(),
    /** 풀이노트 strokes per question id, [SolutionNote] wire form. */
    val noteStrokes: Map<String, String> = emptyMap(),
    /** Active solving time of this session in seconds (v0.10.29).
     *  0 on records written before 소요시간 existed. */
    val durationSeconds: Long = 0L,
    /** Questions a parent marked correct after the fact (v0.10.81).
     *  The reward delta rides a separate ledger entry
     *  (parent-correct-<sessionId>-<questionId>) so it syncs and is
     *  idempotent; this list is the local display copy. */
    val parentCorrectQuestionIds: List<String> = emptyList(),
    /** Questions a parent reported as broken (v0.10.81); excluded
     *  from later 출제. Synced via a parent-report-<questionId>
     *  ledger marker entry. */
    val reportedQuestionIds: List<String> = emptyList(),
) {
    init {
        require(sessionId.isNotBlank() && '|' !in sessionId && '\n' !in sessionId) { "bad sessionId" }
        require(childId.isNotBlank() && '|' !in childId && '\n' !in childId) { "bad childId" }
        require(score in 0..100) { "score out of range" }
    }

    val perfect: Boolean get() = totalQuestions > 0 && firstCorrect == totalQuestions

    /** "3분 20초" / "45초" / "1시간 2분", null when unknown (old records). */
    val durationText: String?
        get() {
            if (durationSeconds <= 0L) return null
            val h = durationSeconds / 3600
            val m = (durationSeconds % 3600) / 60
            val sec = durationSeconds % 60
            return when {
                h > 0 -> if (m > 0) "${h}시간 ${m}분" else "${h}시간"
                m > 0 -> if (sec > 0) "${m}분 ${sec}초" else "${m}분"
                else -> "${sec}초"
            }
        }
}

data class StudyHistory(val records: List<StudyRecord> = emptyList()) {

    /** Append once per session; re-entering the result screen is a no-op. */
    fun add(record: StudyRecord): StudyHistory =
        if (records.any { it.sessionId == record.sessionId }) this
        else copy(records = records + record)

    /**
     * Merge records downloaded from Firestore (#7 P1-3): append-only
     * union by sessionId, existing local record wins. Returns the newly
     * merged history and how many records were added.
     */
    fun mergedWith(remote: List<StudyRecord>): Pair<StudyHistory, Int> {
        val known = records.map { it.sessionId }.toSet()
        val fresh = remote.filter { it.sessionId !in known }
            .distinctBy { it.sessionId }
        // Parent marks (정답 처리/신고) union in from either side so a
        // mark made on the parent phone shows on the child phone too.
        // 풀이노트·문항 순서·소요시간도 같은 방식으로 채운다 (#204):
        // 부모 기기가 노트 없는 기록을 먼저 받아 두면, 나중에 노트가
        // 담긴 같은 세션이 와도 로컬이 이겨 노트가 영영 안 보였다.
        // 빈 칸만 원격 값으로 채우고, 있는 값은 로컬을 유지한다.
        val remoteById = remote.associateBy { it.sessionId }
        var marksChanged = 0
        val upgraded = records.map { record ->
            val other = remoteById[record.sessionId] ?: return@map record
            val correct = (record.parentCorrectQuestionIds +
                other.parentCorrectQuestionIds).distinct()
            val reported = (record.reportedQuestionIds +
                other.reportedQuestionIds).distinct()
            val notes = other.noteStrokes + record.noteStrokes
            val firstAnswers = other.firstAnswers + record.firstAnswers
            val retryAnswers = other.retryAnswers + record.retryAnswers
            val questionIds = record.questionIds.ifEmpty {
                other.questionIds
            }
            val wrongIds = record.wrongQuestionIds.ifEmpty {
                other.wrongQuestionIds
            }
            val duration = if (record.durationSeconds > 0L) {
                record.durationSeconds
            } else {
                other.durationSeconds
            }
            if (correct == record.parentCorrectQuestionIds &&
                reported == record.reportedQuestionIds &&
                notes == record.noteStrokes &&
                firstAnswers == record.firstAnswers &&
                retryAnswers == record.retryAnswers &&
                questionIds == record.questionIds &&
                wrongIds == record.wrongQuestionIds &&
                duration == record.durationSeconds
            ) {
                record
            } else {
                marksChanged += 1
                record.copy(
                    parentCorrectQuestionIds = correct,
                    reportedQuestionIds = reported,
                    noteStrokes = notes,
                    firstAnswers = firstAnswers,
                    retryAnswers = retryAnswers,
                    questionIds = questionIds,
                    wrongQuestionIds = wrongIds,
                    durationSeconds = duration,
                )
            }
        }
        if (fresh.isEmpty() && marksChanged == 0) return this to 0
        return copy(
            records = (upgraded + fresh).sortedBy { it.createdAtMs },
        ) to (fresh.size + marksChanged)
    }

    /** Replace one record in place (parent 정답 처리/신고, v0.10.81). */
    fun replace(record: StudyRecord): StudyHistory =
        copy(records = records.map {
            if (it.sessionId == record.sessionId) record else it
        })

    /** Every question id a parent reported for [childId]. */
    fun reportedQuestionIds(childId: String): Set<String> =
        records.filter { it.childId == childId }
            .flatMap { it.reportedQuestionIds }.toSet()

    /** Drop every record for one child (#197 real delete, local side). */
    fun withoutChild(childId: String): StudyHistory =
        copy(records = records.filterNot { it.childId == childId })

    fun today(childId: String, dayKey: String): List<StudyRecord> =
        records.filter { it.childId == childId && it.dayKey == dayKey }
            .sortedBy { it.createdAtMs }

    /**
     * Recently solved question ids for [childId], newest session
     * first and de-duplicated, for 최근 문제 회피 출제. Old records
     * without question order fall back to their answer keys.
     */
    fun recentQuestionIds(childId: String, maxIds: Int = 60): List<String> =
        records.filter { it.childId == childId }
            .sortedByDescending { it.createdAtMs }
            .flatMap { record ->
                record.questionIds.ifEmpty { record.firstAnswers.keys.toList() }
            }
            .distinct()
            .take(maxIds.coerceAtLeast(0))

    fun todayWrongCount(childId: String, dayKey: String): Int =
        today(childId, dayKey).sumOf { it.wrongQuestionIds.size }

    /** Allowance balance accrued locally for one child (all days). */
    fun allowanceBalanceWon(childId: String): Int =
        records.filter { it.childId == childId }.sumOf { it.allowanceWon }

    fun allowanceAccruedOn(childId: String, dayKey: String): Int =
        today(childId, dayKey).sumOf { it.allowanceWon }

    fun serialize(): String = records.joinToString("\n") { r ->
        listOf(
            r.sessionId, r.childId, r.dayKey, r.createdAtMs, r.score,
            r.totalQuestions, r.firstCorrect, r.retryCorrect,
            r.creditedMinutes, r.allowanceWon, r.perfectBonusMinutes,
            r.perfectBonusWon, r.wrongQuestionIds.joinToString(","),
            encodeAnswers(r.firstAnswers), encodeAnswers(r.retryAnswers),
            r.questionIds.joinToString(","),
            encodeAnswers(r.noteStrokes),
            r.durationSeconds,
            r.parentCorrectQuestionIds.joinToString(","),
            r.reportedQuestionIds.joinToString(","),
        ).joinToString("|")
    }

    companion object {
        private fun encodeAnswers(answers: Map<String, String>): String =
            answers.entries.joinToString(";") { (id, answer) ->
                "$id=${URLEncoder.encode(answer, "UTF-8")}"
            }

        private fun decodeAnswers(raw: String): Map<String, String> {
            if (raw.isBlank()) return emptyMap()
            return raw.split(";").mapNotNull { entry ->
                val eq = entry.indexOf('=')
                if (eq <= 0) null
                else entry.substring(0, eq) to
                    URLDecoder.decode(entry.substring(eq + 1), "UTF-8")
            }.toMap()
        }

        /** Malformed lines are skipped, never fatal. */
        fun deserialize(raw: String?): StudyHistory {
            if (raw.isNullOrBlank()) return StudyHistory()
            val parsed = raw.lineSequence().mapNotNull { line ->
                val p = line.split("|")
                // 15 fields: pre-v0.10.26 (no question order/notes).
                // 17 fields: pre-v0.10.29 (no duration).
                // 20 fields: v0.10.81 parent marks appended.
                if (p.size != 15 && p.size != 17 && p.size != 18 && p.size != 19 &&
                    p.size != 20
                ) {
                    return@mapNotNull null
                }
                try {
                    StudyRecord(
                        sessionId = p[0], childId = p[1], dayKey = p[2],
                        createdAtMs = p[3].toLong(), score = p[4].toInt(),
                        totalQuestions = p[5].toInt(), firstCorrect = p[6].toInt(),
                        retryCorrect = p[7].toInt(), creditedMinutes = p[8].toInt(),
                        allowanceWon = p[9].toInt(), perfectBonusMinutes = p[10].toInt(),
                        perfectBonusWon = p[11].toInt(),
                        wrongQuestionIds = p[12].split(",").filter { it.isNotBlank() },
                        firstAnswers = decodeAnswers(p[13]),
                        retryAnswers = decodeAnswers(p[14]),
                        questionIds = if (p.size >= 17) {
                            p[15].split(",").filter { it.isNotBlank() }
                        } else {
                            emptyList()
                        },
                        noteStrokes = if (p.size >= 17) {
                            decodeAnswers(p[16])
                        } else {
                            emptyMap()
                        },
                        durationSeconds = if (p.size >= 18) {
                            p[17].toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                        } else {
                            0L
                        },
                        parentCorrectQuestionIds = if (p.size >= 19) {
                            p[18].split(",").filter { it.isNotBlank() }
                        } else {
                            emptyList()
                        },
                        reportedQuestionIds = if (p.size == 20) {
                            p[19].split(",").filter { it.isNotBlank() }
                        } else {
                            emptyList()
                        },
                    )
                } catch (e: Exception) {
                    null
                }
            }.toList()
            return StudyHistory(parsed.distinctBy { it.sessionId })
        }
    }
}