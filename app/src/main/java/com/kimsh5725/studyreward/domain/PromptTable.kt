package com.kimsh5725.studyreward.domain

/**
 * A survey table embedded in a question prompt (2026-12-27 user report).
 *
 * Problem packs store table questions as plain prompt text only, e.g.
 * "화단에 핀 꽃을 조사한 표입니다. 해바라기 2송이, 국화 9송이, … .
 * 표에서 알 수 없는 것은 어느 것일까요?" — there is no table field in
 * the pack schema, so the numbers were rendered as a sentence and no
 * actual table was drawn. This parser recovers the table from the two
 * regular phrasings used in the packs so the UI can draw a real
 * label/value grid and drop the duplicated number list from the text:
 *
 *  A. "…을 조사한 표입니다. 항목 N단위, 항목 N단위, … . 질문"
 *     (the period after the list is sometimes missing, and extra
 *     sentences such as "다른 날에는 …" may precede the question;
 *     everything after the list is kept verbatim in [after].)
 *  B. "표에 …이 항목 N단위, …으로 나타나 있습니다. 질문"
 *
 * Anything else returns null and the prompt renders as plain text,
 * exactly as before. Generic enumerations without the word 표 are
 * deliberately not converted.
 */
data class PromptTable(
    /** Text before the table, e.g. "화단에 핀 꽃을 조사한 표입니다." */
    val before: String,
    /** (label, value) cells in prompt order, e.g. "해바라기" to "2송이". */
    val entries: List<Pair<String, String>>,
    /** Text after the table (extra conditions + the question). */
    val after: String,
) {
    companion object {
        private const val ENTRY = """([가-힣]+) (\d+|□)(명|송이|권|대|개)"""
        // Non-capturing twin so the outer patterns keep group 3 = after.
        private const val ENTRY_NC = """[가-힣]+ (?:\d+|□)(?:명|송이|권|대|개)"""
        private const val ENTRIES = """$ENTRY_NC(?:, $ENTRY_NC){2,}"""

        private val SURVEY_TABLE = Regex(
            """^(.+?조사한 표입니다\.)\s*($ENTRIES)\.?\s*(.+)$""",
            RegexOption.DOT_MATCHES_ALL,
        )
        private val SHOWN_IN_TABLE = Regex(
            """^(표에 .+?[이가])\s+($ENTRIES)(?:으)?로 나타나 있습니다\.\s*(.+)$""",
            RegexOption.DOT_MATCHES_ALL,
        )
        private val ENTRY_REGEX = Regex(ENTRY)

        fun parse(prompt: String): PromptTable? {
            SURVEY_TABLE.matchEntire(prompt.trim())?.let { match ->
                return build(match.groupValues[1], match.groupValues[2], match.groupValues[3])
            }
            SHOWN_IN_TABLE.matchEntire(prompt.trim())?.let { match ->
                return build(
                    match.groupValues[1] + " 나타나 있습니다.",
                    match.groupValues[2],
                    match.groupValues[3],
                )
            }
            return null
        }

        private fun build(before: String, listText: String, after: String): PromptTable? {
            val found = ENTRY_REGEX.findAll(listText).toList()
            if (found.size < 3) return null
            // The whole list must be entries and separators only; a
            // partial match would silently drop prompt text.
            val rebuilt = found.joinToString(", ") { it.value }
            if (rebuilt != listText) return null
            val labels = found.map { it.groupValues[1] }
            if (labels.distinct().size != labels.size) return null
            val units = found.map { it.groupValues[3] }.distinct()
            if (units.size != 1) return null
            if (after.isBlank()) return null
            return PromptTable(
                before = before.trim(),
                entries = found.map {
                    it.groupValues[1] to (it.groupValues[2] + it.groupValues[3])
                },
                after = after.trim(),
            )
        }
    }
}
