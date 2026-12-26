package com.kimsh5725.studyreward.domain

import kotlin.random.Random

/**
 * 최근 문제 회피 출제 (2026-12-26): just-solved questions go to
 * the back of the queue instead of being banned outright, so a
 * small pool still fills a run. [recentIds] is newest first; the
 * newer a question was solved, the larger its penalty. Fresh
 * questions keep their shuffled order among themselves.
 */
object QuestionSelection {

    fun pick(
        pool: List<Question>,
        count: Int,
        recentIds: List<String>,
        random: Random = Random.Default,
    ): List<Question> {
        if (pool.isEmpty() || count <= 0) return emptyList()
        val recentRank = recentIds.distinct()
            .withIndex().associate { (index, id) -> id to index }
        return pool.shuffled(random)
            .sortedBy { question ->
                val rank = recentRank[question.id]
                if (rank == null) 0 else recentRank.size - rank
            }
            .take(count.coerceAtMost(pool.size))
    }
}
