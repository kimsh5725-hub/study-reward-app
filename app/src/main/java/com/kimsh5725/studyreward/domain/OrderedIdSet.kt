package com.kimsh5725.studyreward.domain

/**
 * Ordered, append-only id set for one-time claims such as applied bonus
 * requests (#11 P1-7, full review 2026-12-24).
 *
 * SharedPreferences StringSet has no iteration order, so the old
 * `.toList().takeLast(200)` dropped an arbitrary id once 200 requests
 * accumulated — an evicted granted request could be paid a second time.
 * This keeps insertion order in a newline string and never evicts: ids
 * are one per request, so the list stays small and every claim stays
 * permanent.
 */
object OrderedIdSet {
    fun parse(raw: String?): List<String> =
        raw?.split('\n')?.filter { it.isNotBlank() }?.distinct() ?: emptyList()

    /** Returns the new ordered list and whether [id] was newly added. */
    fun add(existing: List<String>, id: String): Pair<List<String>, Boolean> =
        if (id in existing) existing to false else (existing + id) to true

    fun encode(ids: List<String>): String = ids.joinToString("\n")
}
