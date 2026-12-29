package com.kimsh5725.studyreward.domain

import kotlin.random.Random

/**
 * 3종 봉투 출제 (2026-12-30 확정): 수학만·영어만·섞어서.
 * 각 봉투 가중치는 1.0에서 시작해 확률로 정규화한다. 뽑힌
 * 봉투는 기준 점수 통과 정산 때만 ×0.8로 감쇠하고, 안 뽑힌
 * 봉투는 1.0을 향해 20% 회복한다. 미달이면 감쇠 없이 같은
 * 봉투로 재도전한다. 섞어서 봉투의 내부 비율은 매번 랜덤이며
 * 각 과목 최소 1문제다.
 */
object EnvelopePolicy {

    enum class Envelope { MATH, ENGLISH, MIXED }

    const val DECAY = 0.8
    const val RECOVER = 0.2

    fun initialWeights(): Map<Envelope, Double> =
        Envelope.entries.associateWith { 1.0 }

    fun probabilities(
        weights: Map<Envelope, Double>,
    ): Map<Envelope, Double> {
        val clean = Envelope.entries.associateWith {
            (weights[it] ?: 1.0).coerceIn(0.01, 1.0)
        }
        val total = clean.values.sum()
        return clean.mapValues { it.value / total }
    }

    fun pick(
        weights: Map<Envelope, Double>,
        random: Random = Random.Default,
    ): Envelope {
        val probs = probabilities(weights)
        var roll = random.nextDouble()
        for (envelope in Envelope.entries) {
            roll -= probs.getValue(envelope)
            if (roll < 0) return envelope
        }
        return Envelope.MIXED
    }

    /** 통과 정산 때만 부른다. 뽑힌 봉투 감쇠, 나머지 회복. */
    fun settle(
        weights: Map<Envelope, Double>,
        picked: Envelope,
    ): Map<Envelope, Double> =
        Envelope.entries.associateWith { envelope ->
            val current = (weights[envelope] ?: 1.0)
                .coerceIn(0.01, 1.0)
            if (envelope == picked) {
                (current * DECAY).coerceAtLeast(0.01)
            } else {
                current + (1.0 - current) * RECOVER
            }
        }

    /**
     * 섞어서 내부 배분: 수학 문제 수. 매번 랜덤, 양쪽 최소 1.
     * 전체가 1문제면 섞을 수 없어 수학 1로 본다.
     */
    fun mixedMathCount(
        total: Int,
        random: Random = Random.Default,
    ): Int {
        if (total <= 1) return total.coerceAtLeast(0)
        return random.nextInt(1, total)
    }

    fun serialize(weights: Map<Envelope, Double>): String =
        Envelope.entries.joinToString(",") {
            (weights[it] ?: 1.0).toString()
        }

    fun deserialize(raw: String?): Map<Envelope, Double> {
        val parts = raw?.split(",")?.mapNotNull {
            it.trim().toDoubleOrNull()
        }.orEmpty()
        if (parts.size != Envelope.entries.size) {
            return initialWeights()
        }
        return Envelope.entries.mapIndexed { index, envelope ->
            envelope to parts[index].coerceIn(0.01, 1.0)
        }.toMap()
    }
}
