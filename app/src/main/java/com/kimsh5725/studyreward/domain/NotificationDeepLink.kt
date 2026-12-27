package com.kimsh5725.studyreward.domain

/**
 * Parent notification deep links (2026-12-27 user report).
 *
 * [com.kimsh5725.studyreward.location.ParentPlaceAlertService] has
 * always put a `dapulgo://…` URI on its notifications —
 * `quiz-result/<sessionId>` for a finished quiz and
 * `place-event/<eventId>` for a place arrival/departure — but
 * MainActivity never parsed `intent.data`, so tapping a quiz
 * notification just brought the current screen forward (the child
 * preview the parent happened to be looking at) instead of opening
 * that session's 문항별 상세.
 *
 * This is the pure parser; MainActivity maps the result onto its
 * screens. Ids ride URI-encoded (the service uses Uri.encode), so
 * decode exactly one path segment and reject anything blank or
 * carrying separators that could smuggle a second segment.
 */
sealed interface NotificationDeepLink {
    data class QuizResult(val sessionId: String) : NotificationDeepLink
    data class PlaceEvent(val eventId: String) : NotificationDeepLink
}

object NotificationDeepLinks {

    fun parse(uri: String?): NotificationDeepLink? {
        if (uri.isNullOrBlank()) return null
        val prefix = "dapulgo://"
        if (!uri.startsWith(prefix)) return null
        val rest = uri.removePrefix(prefix)
        val slash = rest.indexOf('/')
        if (slash <= 0) return null
        val host = rest.substring(0, slash)
        val rawId = rest.substring(slash + 1)
        if (rawId.isBlank() || '/' in rawId) return null
        val id = decodePercent(rawId) ?: return null
        if (id.isBlank() || '/' in id || '\n' in id) return null
        return when (host) {
            "quiz-result" -> NotificationDeepLink.QuizResult(id)
            "place-event" -> NotificationDeepLink.PlaceEvent(id)
            else -> null
        }
    }

    /** Percent-decode one segment; '+' stays literal (Uri.encode
     *  writes %20 for spaces, so '+' in an id is a real plus). */
    private fun decodePercent(raw: String): String? {
        if ('%' !in raw) return raw
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '%') {
                if (i + 2 >= raw.length) return null
                val hex = raw.substring(i + 1, i + 3)
                val value = hex.toIntOrNull(16) ?: return null
                bytes.write(value)
                i += 3
            } else {
                bytes.write(c.toString().toByteArray(Charsets.UTF_8))
                i += 1
            }
        }
        return bytes.toString("UTF-8")
    }
}
