package com.kimsh5725.studyreward.data

import android.content.Context
import com.kimsh5725.studyreward.domain.GradingPolicy
import com.kimsh5725.studyreward.domain.Question
import com.kimsh5725.studyreward.domain.QuestionKind
import com.kimsh5725.studyreward.domain.QuestionLifecycle
import com.kimsh5725.studyreward.domain.QuestionSource
import com.kimsh5725.studyreward.domain.RightsStatus
import com.kimsh5725.studyreward.domain.Subject
import com.kimsh5725.studyreward.domain.UnitField
import org.json.JSONArray
import org.json.JSONObject

/**
 * Loads a local JSON problem pack from assets (Firebase comes later, once
 * the schema settles). Pack files are tried in order; the first one that
 * exists and parses wins, so dropping `pack-math-g2-01.json` into assets
 * replaces the bundled sample pack without a code change.
 *
 * Schema (see docs/PROBLEM_PACK_SCHEMA.md):
 * id, packId, level(1..5), grade, topic, kind(choice|short|unit_split),
 * prompt, choices?, answer, unitFields?, solutionSteps, source_type,
 * source_note. The top level may be a bare array or {"questions": [...]}.
 * A top-level "gradingPolicy" object (allowEquivalentCarry, carryHint,
 * trimLeadingZeros, allBlankAction, singleBlankAsZero) applies to every
 * question in the pack; a per-question "gradingPolicy" overrides it.
 *
 * A pack bundled in assets counts as parent-reviewed, so questions default
 * to ACTIVE + independently verified unless the JSON says otherwise
 * ("lifecycle" / "independentlyVerified" fields). Reward eligibility still
 * requires the solution to end at the answer and, for external_licensed,
 * confirmed rights.
 */
object ProblemPackLoader {

    private val PACK_FILES = listOf("pack-math-g2-01.json", "pack-sample.json")

    fun load(context: Context): List<Question> {
        for (fileName in PACK_FILES) {
            val json = try {
                context.assets.open(fileName).bufferedReader().use { it.readText() }
            } catch (e: Exception) {
                null
            } ?: continue
            val questions = parse(json)
            if (questions.isNotEmpty()) return questions
        }
        return emptyList()
    }

    fun parse(json: String): List<Question> {
        val trimmed = json.trim()
        var packPolicy = GradingPolicy()
        val array: JSONArray = if (trimmed.startsWith("[")) {
            JSONArray(trimmed)
        } else {
            val root = JSONObject(trimmed)
            packPolicy = parseGradingPolicy(root.optJSONObject("gradingPolicy"), packPolicy)
            root.optJSONArray("questions") ?: JSONArray()
        }
        val questions = mutableListOf<Question>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            parseQuestion(obj, packPolicy)?.let { questions.add(it) }
        }
        return questions
    }

    /** Reads a gradingPolicy object over [base]; missing keys keep base values. */
    private fun parseGradingPolicy(obj: JSONObject?, base: GradingPolicy): GradingPolicy {
        if (obj == null) return base
        return GradingPolicy(
            allowEquivalentCarry = obj.optBoolean(
                "allowEquivalentCarry",
                base.allowEquivalentCarry,
            ),
            carryHint = obj.optBoolean("carryHint", base.carryHint),
            trimLeadingZeros = obj.optBoolean("trimLeadingZeros", base.trimLeadingZeros),
            allBlankAction = obj.optString("allBlankAction", base.allBlankAction)
                .trim().lowercase().ifEmpty { base.allBlankAction },
            singleBlankAsZero = obj.optBoolean("singleBlankAsZero", base.singleBlankAsZero),
        )
    }

    private fun parseQuestion(obj: JSONObject, packPolicy: GradingPolicy): Question? {
        val id = obj.optString("id").trim()
        val prompt = obj.optString("prompt").trim()
        val answer = obj.optString("answer").trim()
        if (id.isEmpty() || prompt.isEmpty() || answer.isEmpty()) return null

        val choices = obj.optJSONArray("choices").toStringList()
        val kind = when (obj.optString("kind").trim().lowercase()) {
            "choice" -> QuestionKind.CHOICE
            "unit_split" -> QuestionKind.UNIT_SPLIT
            "short" -> QuestionKind.SHORT
            else -> if (choices.isNotEmpty()) QuestionKind.CHOICE else QuestionKind.SHORT
        }
        val source = when (obj.optString("source_type").trim().lowercase()) {
            "external_licensed" -> QuestionSource.EXTERNAL_LICENSED
            "ai_inspired" -> QuestionSource.AI_INSPIRED
            else -> QuestionSource.TEMPLATE
        }
        val rightsStatus = when (obj.optString("rights_status").trim().lowercase()) {
            "pending" -> RightsStatus.PENDING
            "confirmed" -> RightsStatus.CONFIRMED
            "rejected" -> RightsStatus.REJECTED
            else -> if (source == QuestionSource.EXTERNAL_LICENSED) {
                // No rights record yet: keep it practice-only, never reward.
                RightsStatus.PENDING
            } else {
                RightsStatus.NOT_APPLICABLE
            }
        }
        val lifecycle = when (obj.optString("lifecycle").trim().lowercase()) {
            "draft" -> QuestionLifecycle.DRAFT
            "auto_verified" -> QuestionLifecycle.AUTO_VERIFIED
            "reviewed" -> QuestionLifecycle.REVIEWED
            "retired" -> QuestionLifecycle.RETIRED
            else -> QuestionLifecycle.ACTIVE
        }
        val solutionSteps = obj.optJSONArray("solutionSteps").toStringList()
            .ifEmpty { listOf(obj.optString("solution").trim()).filter { it.isNotEmpty() } }
            .ifEmpty { listOf("정답은 $answer") }

        return try {
            Question(
                id = id,
                subject = if (obj.optString("subject").trim().lowercase() == "english") {
                    Subject.ENGLISH
                } else {
                    Subject.MATH
                },
                grade = obj.optInt("grade", 2).coerceIn(1, 12),
                unit = obj.optString("topic", obj.optString("unit")).trim(),
                difficulty = obj.optInt("difficulty", obj.optInt("level", 1) * 2)
                    .coerceIn(1, 10),
                prompt = prompt,
                choices = choices,
                answer = answer,
                solutionSteps = solutionSteps,
                source = source,
                rightsStatus = rightsStatus,
                lifecycle = lifecycle,
                independentlyVerified = obj.optBoolean(
                    "independentlyVerified",
                    obj.optBoolean("verified", true),
                ),
                packId = obj.optString("packId").trim(),
                level = obj.optInt("level", 1).coerceIn(1, 5),
                kind = kind,
                unitFields = parseUnitFields(obj.optJSONArray("unitFields")),
                sourceNote = obj.optString("source_note").trim().ifEmpty { null },
                gradingPolicy = parseGradingPolicy(
                    obj.optJSONObject("gradingPolicy"),
                    packPolicy,
                ),
            )
        } catch (e: IllegalArgumentException) {
            // One malformed question must not sink the whole pack.
            null
        }
    }

    /**
     * Accepts both [{"label":"시간","answer":"15"}, ...] and plain label
     * lists ["시간","분"] paired with a parallel "unitAnswers" array.
     */
    private fun parseUnitFields(array: JSONArray?): List<UnitField> {
        if (array == null) return emptyList()
        val fields = mutableListOf<UnitField>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i)
            if (item != null) {
                val label = item.optString("label", item.optString("unit")).trim()
                val answer = item.optString("answer", item.optString("value")).trim()
                if (label.isNotEmpty() && answer.isNotEmpty()) {
                    fields.add(UnitField(label, answer))
                }
            }
        }
        return fields
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        val values = mutableListOf<String>()
        for (i in 0 until length()) {
            val value = optString(i).trim()
            if (value.isNotEmpty()) values.add(value)
        }
        return values
    }
}
