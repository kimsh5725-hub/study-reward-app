package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * v0.10.46 P0: a paired child device kept the sample children
 * (민서/서연) next to the real child, and the active child reset
 * to the sample child-1 on every process start.
 */
class SampleChildCleanupTest {

    private fun realChild(id: String = "child-real01") = ManagedChild(
        id, "나은", 3, 2, "sky", FamilyAdminState.DEFAULT_BASE_MINUTES,
    )

    private fun pairedDevice(childIds: List<String>) = ManagedDevice(
        "device-real01", "자녀 기기", "phone", childIds, pairedAtMs = 1L,
    )

    /** The reported install: sample 2 + real 1, sample devices + real 1. */
    private fun polluted(): FamilyAdminState {
        val sample = FamilyAdminState.sample()
        return sample.copy(
            children = sample.children + realChild(),
            devices = sample.devices + pairedDevice(listOf("child-real01")),
            history = listOf(
                PolicyHistoryEntry("child-1", "부모님", 1L, "sample"),
                PolicyHistoryEntry("child-real01", "부모님", 2L, "real"),
            ),
        )
    }

    @Test
    fun `sample ids match the built-in sample family`() {
        val sample = FamilyAdminState.sample()
        assertEquals(
            FamilyAdminState.SAMPLE_CHILD_IDS,
            sample.children.map { it.id }.toSet(),
        )
        assertEquals(
            FamilyAdminState.SAMPLE_DEVICE_IDS,
            sample.devices.map { it.id }.toSet(),
        )
    }

    @Test
    fun `pairing adoption drops samples before adding the real child`() {
        // Fresh pairing starts from the untouched sample state.
        val stripped = FamilyAdminState.sample().withoutSampleFamily()
        assertEquals(emptyList<ManagedChild>(), stripped.children)
        assertEquals(emptyList<ManagedDevice>(), stripped.devices)
    }

    @Test
    fun `existing polluted install heals to one child and one device`() {
        val healed = polluted()
            .withoutSampleFamily(setOf("child-real01"))
            .pairedOnly(listOf("child-real01"), "device-real01")
        assertEquals(listOf("child-real01"), healed.children.map { it.id })
        assertEquals(listOf("device-real01"), healed.devices.map { it.id })
        assertEquals(listOf("child-real01"), healed.devices[0].childIds)
        assertEquals(listOf("real"), healed.history.map { it.summary })
    }

    @Test
    fun `pairedOnly alone also prunes samples and siblings`() {
        val state = polluted().copy(
            children = polluted().children + realChild("child-sibling"),
        )
        val healed = state.pairedOnly(listOf("child-real01"), "device-real01")
        assertEquals(listOf("child-real01"), healed.children.map { it.id })
        assertEquals(listOf("device-real01"), healed.devices.map { it.id })
    }

    @Test
    fun `shared device keeps both paired children`() {
        val sample = FamilyAdminState.sample()
        val state = sample.copy(
            children = sample.children +
                realChild("child-real01") + realChild("child-real02"),
            devices = sample.devices + pairedDevice(
                listOf("child-real01", "child-real02"),
            ),
        )
        val healed = state
            .withoutSampleFamily(setOf("child-real01", "child-real02"))
            .pairedOnly(
                listOf("child-real01", "child-real02"), "device-real01",
            )
        assertEquals(
            listOf("child-real01", "child-real02"),
            healed.children.map { it.id },
        )
        assertEquals(1, healed.devices.size)
        assertEquals(
            listOf("child-real01", "child-real02"),
            healed.devices[0].childIds,
        )
    }

    @Test
    fun `pairedOnly does not wipe when paired child is missing locally`() {
        val state = polluted()
        assertEquals(
            state,
            state.pairedOnly(listOf("child-missing"), "device-real01"),
        )
        assertEquals(state, state.pairedOnly(emptyList(), "device-real01"))
    }

    @Test
    fun `real device linked to sample and real keeps only the real link`() {
        val state = FamilyAdminState.sample().copy(
            children = FamilyAdminState.sample().children + realChild(),
            devices = listOf(
                ManagedDevice(
                    "device-real01", "자녀 기기", "tablet",
                    listOf("child-1", "child-real01"),
                ),
            ),
        )
        val stripped = state.withoutSampleFamily()
        assertEquals(listOf("child-real01"), stripped.children.map { it.id })
        assertEquals(listOf("child-real01"), stripped.devices[0].childIds)
    }

    @Test
    fun `restart restores the paired child instead of sample child-1`() {
        val state = polluted()
        // Process start: current resets to the sample default,
        // the stored profile holds the paired child.
        assertEquals(
            "child-real01",
            state.resolveActiveChildId(
                currentId = "child-1",
                storedId = "child-real01",
                pairedChildIds = listOf("child-real01"),
            ),
        )
        // No stored profile yet: first paired child wins.
        assertEquals(
            "child-real01",
            state.resolveActiveChildId(
                currentId = "child-1",
                storedId = null,
                pairedChildIds = listOf("child-real01"),
            ),
        )
    }

    @Test
    fun `unpaired child can never become active on a paired device`() {
        val state = polluted().copy(
            children = polluted().children + realChild("child-sibling"),
        )
        assertEquals(
            "child-real01",
            state.resolveActiveChildId(
                currentId = "child-sibling",
                storedId = "child-2",
                pairedChildIds = listOf("child-real01"),
            ),
        )
    }

    @Test
    fun `shared device profile pick is not overridden by stored profile`() {
        val state = FamilyAdminState(
            children = listOf(realChild("child-real01"), realChild("child-real02")),
        )
        assertEquals(
            "child-real02",
            state.resolveActiveChildId(
                currentId = "child-real02",
                storedId = "child-real01",
                pairedChildIds = listOf("child-real01", "child-real02"),
            ),
        )
    }

    @Test
    fun `paired child missing locally resolves to null not a sample`() {
        assertNull(
            FamilyAdminState.sample().resolveActiveChildId(
                currentId = "child-1",
                storedId = "child-1",
                pairedChildIds = listOf("child-real01"),
            ),
        )
    }

    @Test
    fun `without pairing the previous fallback order applies`() {
        val state = FamilyAdminState.sample()
        assertEquals(
            "child-2",
            state.resolveActiveChildId("child-2", "child-1", emptyList()),
        )
        assertEquals(
            "child-2",
            state.resolveActiveChildId("child-gone", "child-2", emptyList()),
        )
        assertEquals(
            "child-1",
            state.resolveActiveChildId(null, null, emptyList()),
        )
    }
}
