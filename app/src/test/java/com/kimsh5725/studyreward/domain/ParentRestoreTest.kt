package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #193 parent roster restore merge / cleanup candidates. */
class ParentRestoreTest {

    private fun remoteChild(
        id: String,
        name: String = "민서",
        archived: Boolean = false,
        base: List<Int> = listOf(30, 30, 30, 30, 40, 70, 70),
    ) = ParentRestore.RemoteChild(
        id = id, name = name, grade = 3, level = 2, colorName = "mint",
        baseMinutesByWeekday = base, archived = archived,
    )

    private fun remoteDevice(
        id: String,
        childIds: List<String>,
        paired: Boolean = true,
        archived: Boolean = false,
    ) = ParentRestore.RemoteDevice(
        id = id, name = "민서 폰", deviceType = "phone",
        childIds = childIds, paired = paired, archived = archived,
    )

    @Test
    fun emptyLocalRestoresServerChildrenAndPairedDevices() {
        val result = ParentRestore.merge(
            FamilyAdminState(),
            listOf(remoteChild("child-a")),
            listOf(remoteDevice("device-a", listOf("child-a"))),
            nowMs = 1_000L,
        )
        assertEquals(listOf("child-a"), result.restoredChildIds)
        assertEquals(listOf("device-a"), result.restoredDeviceIds)
        val child = result.state.child("child-a")!!
        assertEquals("민서", child.name)
        assertEquals(3, child.grade)
        assertEquals(listOf(30, 30, 30, 30, 40, 70, 70), child.baseMinutesByWeekday)
        // Paired on the server: no re-pairing needed after restore.
        assertTrue(result.state.device("device-a")!!.isPaired)
    }

    @Test
    fun localEditWinsOverServerCopyAndLocalOnlyChildSurvives() {
        val local = FamilyAdminState()
            .addChild("child-a", "민서(수정)", 4, 3)
            .addChild("child-local", "서연", 1, 1)
        val result = ParentRestore.merge(
            local,
            listOf(remoteChild("child-a")),
            emptyList(),
            nowMs = 1_000L,
        )
        assertTrue(result.restoredChildIds.isEmpty())
        assertEquals("민서(수정)", result.state.child("child-a")!!.name)
        assertEquals(4, result.state.child("child-a")!!.grade)
        assertEquals(
            listOf("child-a", "child-local"),
            result.state.children.map { it.id },
        )
    }

    @Test
    fun archivedServerChildIsNotRestoredAndStaleLocalCopyIsRemoved() {
        val local = FamilyAdminState()
            .addChild("child-old", "민서", 2, 1)
            .addChild("child-a", "서연", 1, 1)
            .addDevice(
                ManagedDevice(
                    "device-old", "옛 폰", "phone", listOf("child-old"),
                    pairedAtMs = 5L,
                ),
            )
        val result = ParentRestore.merge(
            local,
            listOf(
                remoteChild("child-old", archived = true),
                remoteChild("child-a", name = "서연"),
            ),
            listOf(remoteDevice("device-old", listOf("child-old"))),
            nowMs = 1_000L,
        )
        assertEquals(listOf("child-old"), result.removedArchivedChildIds)
        assertEquals(listOf("child-a"), result.state.children.map { it.id })
        // Device linked only to the archived child drops out too.
        assertTrue(result.state.devices.isEmpty())
    }

    @Test
    fun orphanRemoteDeviceIsSkippedAndExistingDeviceKeepsLocalBonus() {
        val local = FamilyAdminState()
            .addChild("child-a", "민서", 3, 2)
            .addDevice(
                ManagedDevice(
                    "device-a", "민서 폰", "phone", listOf("child-a"),
                    bonusRemainingSec = 600,
                ),
            )
        val result = ParentRestore.merge(
            local,
            listOf(remoteChild("child-a")),
            listOf(
                remoteDevice("device-a", listOf("child-a")),
                remoteDevice("device-orphan", listOf("child-gone")),
                remoteDevice("device-arch", listOf("child-a"), archived = true),
            ),
            nowMs = 2_000L,
        )
        assertEquals(listOf("device-a"), result.state.devices.map { it.id })
        val device = result.state.device("device-a")!!
        assertEquals(600, device.bonusRemainingSec)
        assertTrue(device.isPaired)
        assertTrue(result.restoredDeviceIds.isEmpty())
    }

    @Test
    fun malformedRemoteChildFallsBackToDefaults() {
        val result = ParentRestore.merge(
            FamilyAdminState(),
            listOf(
                remoteChild("child-a", base = listOf(10, 20)).copy(
                    grade = 99, level = 0, colorName = "",
                ),
            ),
            emptyList(),
            nowMs = 1_000L,
        )
        val child = result.state.child("child-a")!!
        assertEquals(6, child.grade)
        assertEquals(1, child.level)
        assertEquals("coral", child.colorName)
        assertEquals(
            FamilyAdminState.DEFAULT_BASE_MINUTES,
            child.baseMinutesByWeekday,
        )
    }

    @Test
    fun sameNameGuardIgnoresSpacesAndCase() {
        val children = FamilyAdminState()
            .addChild("child-a", "Min Seo", 2, 1).children
        assertEquals(
            listOf("child-a"),
            ParentRestore.sameNameChildren(children, " minseo ")
                .map { it.id },
        )
        assertTrue(ParentRestore.sameNameChildren(children, "서연").isEmpty())
        assertTrue(ParentRestore.sameNameChildren(children, "  ").isEmpty())
    }

    @Test
    fun cleanupCandidatesFlagOrphansAndDuplicatesOnly() {
        val candidates = ParentRestore.cleanupCandidates(
            listOf(
                remoteChild("child-a"),
                remoteChild("child-b"), // same name, no device
                remoteChild("child-c", name = "서연"),
                remoteChild("child-d", name = "민서", archived = true),
            ),
            listOf(remoteDevice("device-a", listOf("child-a", "child-c"))),
        )
        // Archived children are not candidates.
        assertEquals(3, candidates.size)
        val byId = candidates.associateBy { it.child.id }
        assertTrue(byId.getValue("child-a").duplicateName)
        assertFalse(byId.getValue("child-a").orphan)
        assertTrue(byId.getValue("child-b").orphan)
        assertTrue(byId.getValue("child-b").needsReview)
        assertFalse(byId.getValue("child-c").needsReview)
        // Review candidates sort first.
        assertTrue(candidates.first().needsReview)
        assertFalse(candidates.last().needsReview)
    }
}
