package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class RemotePolicyTest {

    private fun family() = FamilyAdminState(
        children = listOf(
            ManagedChild("c1", "아이", 2, 3, "coral", listOf(60, 60, 60, 60, 90, 120, 120)),
        ),
    )

    @Test
    fun appliesParentPolicyAndClampsToFullDay() {
        val before = family()
        val carry = CarryoverConfig(enabled = true, ratioPercent = 50, minScorePercent = 70)
        val after = before.withRemotePolicy(
            "c1",
            listOf(2000, 60, 60, 60, 90, 120, 120),
            carry,
        )
        val child = after.child("c1")!!
        assertEquals(1439, child.baseMinutesByWeekday[0])
        assertEquals(carry, child.carryoverConfig)
        assertEquals(before.policyVersion + 1, after.policyVersion)
    }

    @Test
    fun samePolicyIsNoOp() {
        val before = family()
        val same = before.withRemotePolicy(
            "c1",
            before.child("c1")!!.baseMinutesByWeekday,
            before.child("c1")!!.carryoverConfig,
        )
        assertSame(before, same)
    }
}
