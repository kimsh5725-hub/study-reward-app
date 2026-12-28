package com.kimsh5725.studyreward

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure manifest parser, split from [LessonVoice] so JVM unit tests
 * never initialize the Android player object (same reason as
 * [LessonVoiceKey]).
 *
 * The canonical schema is `{entries: {<key>: ...}, lessons:
 * {<lessonId>: [<key>, ...]}}` where a key is the first 12 hex
 * chars of sha1(normalized line). The live manifest could not be
 * read while diagnosing the 2026-12-29 "natural voice never plays"
 * report (the public Storage URL answered 403), so this parser also
 * accepts the plausible variants instead of silently returning
 * null for everything except the canonical shape:
 * - `entries` as an array of key strings or of objects carrying
 *   the key in `key`/`id`/`file`/`name`/`path` (`<key>.mp3` and
 *   full paths are normalized to the bare key),
 * - a top-level `keys`/`files`/`items`/`audio` collection,
 * - the root object itself as a `{<key>: ...}` map,
 * - `lessons` values as arrays of key objects, or objects with a
 *   `keys`/`entries` array.
 * Only 12-hex candidates are collected, so lesson ids and other
 * metadata can never pollute the key set. An error body such as
 * `{"error": {"code": 403, ...}}` still parses to null.
 */
internal object LessonVoiceManifest {

    data class Manifest(
        val keys: Set<String>,
        val lessonKeys: Map<String, List<String>>,
    )

    private val KEY_PATTERN = Regex("[0-9a-f]{12}")

    fun parse(json: String): Manifest? {
        val root = try {
            JSONObject(json)
        } catch (e: Exception) {
            return null
        }
        val keys = linkedSetOf<String>()
        collectKeys(root.opt("entries"), keys)
        if (keys.isEmpty()) {
            for (name in listOf("keys", "files", "items", "audio")) {
                collectKeys(root.opt(name), keys)
                if (keys.isNotEmpty()) break
            }
        }
        if (keys.isEmpty()) {
            // Root itself is the key map: {<key>: {...}, ...}.
            collectKeys(root, keys)
        }
        if (keys.isEmpty()) return null
        return Manifest(keys, parseLessons(root.optJSONObject("lessons"), keys))
    }

    private fun parseLessons(
        lessons: JSONObject?,
        keys: Set<String>,
    ): Map<String, List<String>> {
        if (lessons == null) return emptyMap()
        val lessonKeys = mutableMapOf<String, List<String>>()
        val lessonNames = lessons.keys()
        while (lessonNames.hasNext()) {
            val lessonId = lessonNames.next()
            val found = linkedSetOf<String>()
            when (val value = lessons.opt(lessonId)) {
                is JSONArray -> collectKeys(value, found)
                is JSONObject -> {
                    collectKeys(value.opt("keys"), found)
                    if (found.isEmpty()) {
                        collectKeys(value.opt("entries"), found)
                    }
                }
            }
            val list = found.filter { it in keys }
            if (list.isNotEmpty()) lessonKeys[lessonId] = list
        }
        return lessonKeys
    }

    private fun collectKeys(value: Any?, out: MutableSet<String>) {
        when (value) {
            is JSONObject -> {
                val names = value.keys()
                while (names.hasNext()) {
                    val name = names.next()
                    if (!addCandidate(name, out)) {
                        // e.g. entries grouped by lesson:
                        // {<lessonId>: [<key>, ...]}.
                        collectKeys(value.opt(name), out)
                    }
                }
            }
            is JSONArray -> {
                for (i in 0 until value.length()) {
                    when (val item = value.opt(i)) {
                        is String -> addCandidate(item, out)
                        is JSONObject -> {
                            for (field in KEY_FIELDS) {
                                val raw = item.optString(field)
                                if (raw.isNotEmpty() &&
                                    addCandidate(raw, out)
                                ) {
                                    break
                                }
                            }
                        }
                    }
                }
            }
            is String -> addCandidate(value, out)
        }
    }

    /** Adds [raw] if it normalizes to a 12-hex key. */
    private fun addCandidate(
        raw: String,
        out: MutableSet<String>,
    ): Boolean {
        val candidate = raw.trim()
            .substringAfterLast('/')
            .removeSuffix(".mp3")
            .lowercase()
        if (!KEY_PATTERN.matches(candidate)) return false
        out += candidate
        return true
    }

    private val KEY_FIELDS =
        listOf("key", "id", "file", "name", "path")
}
