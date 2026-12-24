package com.kimsh5725.studyreward.domain

/**
 * 풀이노트 (2026-12-24): handwriting kept as normalized stroke
 * coordinates, never a bitmap, so a session's notes stay small
 * enough to sync on the Spark plan. Coordinates are 0..1000 on
 * both axes relative to the note canvas.
 *
 * Wire form: strokes joined by "|", points by ";", each point
 * "x,y". Malformed input decodes to whatever points survive.
 */
object SolutionNote {

    const val MAX_POINTS_PER_QUESTION = 4000

    fun encode(strokes: List<List<Pair<Int, Int>>>): String {
        var remaining = MAX_POINTS_PER_QUESTION
        val parts = mutableListOf<String>()
        for (stroke in strokes) {
            if (remaining <= 0) break
            val points = stroke.take(remaining)
            remaining -= points.size
            if (points.isEmpty()) continue
            parts += points.joinToString(";") { (x, y) ->
                "${x.coerceIn(0, 1000)},${y.coerceIn(0, 1000)}"
            }
        }
        return parts.joinToString("|")
    }

    fun decode(raw: String?): List<List<Pair<Int, Int>>> {
        if (raw.isNullOrBlank()) return emptyList()
        var remaining = MAX_POINTS_PER_QUESTION
        val strokes = mutableListOf<List<Pair<Int, Int>>>()
        for (strokeRaw in raw.split("|")) {
            if (remaining <= 0) break
            val points = strokeRaw.split(";").mapNotNull { point ->
                val xy = point.split(",")
                if (xy.size != 2) return@mapNotNull null
                val x = xy[0].trim().toIntOrNull() ?: return@mapNotNull null
                val y = xy[1].trim().toIntOrNull() ?: return@mapNotNull null
                x.coerceIn(0, 1000) to y.coerceIn(0, 1000)
            }.take(remaining)
            remaining -= points.size
            if (points.isNotEmpty()) strokes += points
        }
        return strokes
    }

    fun pointCount(raw: String?): Int = decode(raw).sumOf { it.size }
}
