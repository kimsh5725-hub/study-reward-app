package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestionTest {

    private fun templateQuestion(
        lifecycle: QuestionLifecycle = QuestionLifecycle.ACTIVE,
        verified: Boolean = true,
        solutionSteps: List<String> = listOf("3 + 4 = 7"),
    ) = Question(
        id = "math-add-001",
        subject = Subject.MATH,
        grade = 2,
        unit = "addition",
        difficulty = 2,
        prompt = "3 + 4 = ?",
        choices = listOf("6", "7", "8"),
        answer = "7",
        solutionSteps = solutionSteps,
        source = QuestionSource.TEMPLATE,
        lifecycle = lifecycle,
        independentlyVerified = verified,
    )

    @Test
    fun `active verified template question is reward eligible`() {
        assertTrue(templateQuestion().isRewardEligible)
    }

    @Test
    fun `unverified or non-active question is practice only`() {
        assertFalse(templateQuestion(verified = false).isRewardEligible)
        assertFalse(
            templateQuestion(lifecycle = QuestionLifecycle.DRAFT).isRewardEligible,
        )
        assertFalse(
            templateQuestion(lifecycle = QuestionLifecycle.RETIRED).isRewardEligible,
        )
    }

    @Test
    fun `solution not ending at answer blocks reward use`() {
        assertFalse(
            templateQuestion(solutionSteps = listOf("3 + 4 = 8")).isRewardEligible,
        )
    }

    @Test
    fun `external question needs confirmed rights`() {
        val pending = templateQuestion().copy(
            source = QuestionSource.EXTERNAL_LICENSED,
            rightsStatus = RightsStatus.PENDING,
        )
        assertFalse(pending.isRewardEligible)
        assertTrue(
            pending.copy(rightsStatus = RightsStatus.CONFIRMED).isRewardEligible,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `duplicate choices are rejected`() {
        templateQuestion().copy(choices = listOf("7", "7", "8"))
    }

    @Test
    fun `ai inspired question needs no rights confirmation`() {
        val inspired = templateQuestion().copy(source = QuestionSource.AI_INSPIRED)
        assertTrue(inspired.isRewardEligible)
        assertTrue(QuestionSource.AI_INSPIRED.wireName == "ai_inspired")
        assertTrue(QuestionSource.EXTERNAL_LICENSED.wireName == "external_licensed")
        assertTrue(QuestionSource.TEMPLATE.wireName == "template")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `external question without rights status is rejected`() {
        templateQuestion().copy(source = QuestionSource.EXTERNAL_LICENSED)
    }
}
