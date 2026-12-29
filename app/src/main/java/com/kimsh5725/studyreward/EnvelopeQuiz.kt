package com.kimsh5725.studyreward

import com.kimsh5725.studyreward.domain.EnvelopePolicy
import com.kimsh5725.studyreward.domain.Question
import com.kimsh5725.studyreward.domain.QuestionCatalog
import com.kimsh5725.studyreward.domain.QuestionPicker
import com.kimsh5725.studyreward.domain.QuestionPickerContext
import com.kimsh5725.studyreward.domain.QuestionSelection
import com.kimsh5725.studyreward.domain.Subject

/**
 * 3종 봉투 출제 연결 (2026-12-30): startQuiz가 봉투를 뽑아
 * 과목 풀을 나누고, draft가 살아 있는 동안 봉투는 고정된다.
 * 기준 점수 미달이면 pending 봉투가 남아 다음 출제에서 같은
 * 봉투로 재도전하고, 통과 정산 때만 가중치가 감쇠한다.
 */

private fun envelopeWeightsKey(childId: String) =
    "envelope_weights_$childId"

private fun envelopePendingKey(childId: String) =
    "envelope_pending_$childId"

internal fun MainActivity.loadEnvelopeWeights(
    childId: String,
): Map<EnvelopePolicy.Envelope, Double> =
    EnvelopePolicy.deserialize(
        prefs().getString(envelopeWeightsKey(childId), null),
    )

/** 미달 재도전용으로 남아 있는 봉투. 없으면 null. */
internal fun MainActivity.pendingEnvelope(
    childId: String,
): EnvelopePolicy.Envelope? {
    val raw = prefs().getString(
        envelopePendingKey(childId), null,
    ) ?: return null
    return EnvelopePolicy.Envelope.entries.firstOrNull {
        it.name == raw.substringBefore('|')
    }
}

internal fun MainActivity.pickEnvelopeQuiz(
    count: Int,
): Pair<List<Question>, String?> {
    val childId = activeChildId
    val settings = loadQuestionSettings(childId)
    val reported = reportedQuestionIds(childId)
    val recent = loadStudyHistory().recentQuestionIds(childId)
    val mathPool = questions.filter {
        it.subject == Subject.MATH
    }
    val englishPool = questions.filter {
        it.subject == Subject.ENGLISH
    }

    fun pickFrom(
        pool: List<Question>,
        wanted: Int,
        mathSettings: Boolean,
    ): List<Question> {
        if (wanted <= 0 || pool.isEmpty()) return emptyList()
        val result = QuestionPicker.pick(
            pool = pool,
            count = wanted,
            context = QuestionPickerContext(
                checkedUnits = if (mathSettings) {
                    settings.checkedUnits
                } else {
                    emptySet()
                },
                difficultyTags = settings.difficultyTags,
                rules = settings.rules,
                excludedIds = reported,
            ),
            recentIds = recent,
        )
        if (result.questions.isNotEmpty()) {
            return result.questions
        }
        val safePool = pool.filter { q ->
            q.id !in reported &&
                (!mathSettings ||
                    settings.checkedUnits.isEmpty() ||
                    QuestionCatalog.unitKeyOf(q) in
                    settings.checkedUnits)
        }
        return QuestionSelection.pick(
            safePool, wanted, emptyList(),
        )
    }

    // 영어 풀이 없으면 봉투 없이 기존 수학 출제 그대로.
    if (englishPool.isEmpty()) {
        return pickFrom(mathPool, count, true) to null
    }
    val envelope = pendingEnvelope(childId)
        ?: EnvelopePolicy.pick(loadEnvelopeWeights(childId))
    val picked = when (envelope) {
        EnvelopePolicy.Envelope.MATH ->
            pickFrom(mathPool, count, true)
        EnvelopePolicy.Envelope.ENGLISH ->
            pickFrom(englishPool, count, false)
        EnvelopePolicy.Envelope.MIXED -> {
            val mathCount =
                EnvelopePolicy.mixedMathCount(count)
            (pickFrom(mathPool, mathCount, true) +
                pickFrom(
                    englishPool,
                    count - mathCount,
                    false,
                )).shuffled()
        }
    }
    if (picked.isEmpty()) {
        return emptyList<Question>() to
            "체크한 문항 범위에 출제할 문제가 없어요."
    }
    // draft 고정: 통과 정산 전까지 봉투를 pending으로 남긴다.
    // 부모 미리보기는 자녀 가중치·pending을 건드리지 않는다.
    if (previewChildId == null) {
        prefs().edit().putString(
            envelopePendingKey(childId),
            envelope.name,
        ).apply()
    }
    return picked to null
}

/**
 * 결과 정산: 기준 점수 통과 때만 뽑힌 봉투를 감쇠하고
 * pending을 지운다. 미달이면 pending이 남아 같은 봉투로
 * 재도전한다. 같은 세션 재진입에도 한 번만 적용된다
 * (pending이 지워진 뒤에는 다시 적용되지 않음).
 */
internal fun MainActivity.settleEnvelope(
    score: Int,
    thresholdScore: Int?,
) {
    if (previewChildId != null) return
    val childId = activeChildId
    val envelope = pendingEnvelope(childId) ?: return
    val threshold = thresholdScore ?: 70
    if (score < threshold) return
    val settled = EnvelopePolicy.settle(
        loadEnvelopeWeights(childId),
        envelope,
    )
    prefs().edit()
        .putString(
            envelopeWeightsKey(childId),
            EnvelopePolicy.serialize(settled),
        )
        .remove(envelopePendingKey(childId))
        .apply()
}
