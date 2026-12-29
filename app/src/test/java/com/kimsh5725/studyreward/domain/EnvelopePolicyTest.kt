package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class EnvelopePolicyTest {

    @Test
    fun `시작 가중치는 각 3분의 1 확률이다`() {
        val probs = EnvelopePolicy.probabilities(
            EnvelopePolicy.initialWeights(),
        )
        probs.values.forEach {
            assertEquals(1.0 / 3.0, it, 0.0001)
        }
    }

    @Test
    fun `뽑힌 봉투는 감쇠하고 나머지는 회복한다`() {
        val settled = EnvelopePolicy.settle(
            mapOf(
                EnvelopePolicy.Envelope.MATH to 0.5,
                EnvelopePolicy.Envelope.ENGLISH to 0.5,
                EnvelopePolicy.Envelope.MIXED to 1.0,
            ),
            EnvelopePolicy.Envelope.MATH,
        )
        assertEquals(
            0.4,
            settled.getValue(EnvelopePolicy.Envelope.MATH),
            0.0001,
        )
        assertEquals(
            0.6,
            settled.getValue(EnvelopePolicy.Envelope.ENGLISH),
            0.0001,
        )
        assertEquals(
            1.0,
            settled.getValue(EnvelopePolicy.Envelope.MIXED),
            0.0001,
        )
    }

    @Test
    fun `섞어서 배분은 양쪽 최소 1문제다`() {
        repeat(200) {
            val math = EnvelopePolicy.mixedMathCount(
                10, Random(it),
            )
            assertTrue(math in 1..9)
        }
        assertEquals(1, EnvelopePolicy.mixedMathCount(1))
    }

    @Test
    fun `가중치 직렬화가 왕복한다`() {
        val weights = EnvelopePolicy.settle(
            EnvelopePolicy.initialWeights(),
            EnvelopePolicy.Envelope.ENGLISH,
        )
        assertEquals(
            weights,
            EnvelopePolicy.deserialize(
                EnvelopePolicy.serialize(weights),
            ),
        )
        assertEquals(
            EnvelopePolicy.initialWeights(),
            EnvelopePolicy.deserialize("깨진값"),
        )
    }
}
