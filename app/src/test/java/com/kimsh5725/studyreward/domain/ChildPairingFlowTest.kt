package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChildPairingFlowTest {

    @Test
    fun newChildContinuesToPairingCodeDialogAndEditStays() {
        assertEquals(ChildSaveNext.PAIRING_CODE_DIALOG, ChildPairingFlow.nextAfterSave(isNewChild = true))
        assertEquals(ChildSaveNext.STAY_IN_SETTINGS, ChildPairingFlow.nextAfterSave(isNewChild = false))
    }

    @Test
    fun suggestedDeviceNameUsesChildNameAndFitsTheFormCap() {
        assertEquals("나은 기기", ChildPairingFlow.suggestedDeviceName("나은"))
        assertEquals("나은 기기", ChildPairingFlow.suggestedDeviceName("  나은  "))
        assertEquals("", ChildPairingFlow.suggestedDeviceName("   "))
        val longName = ChildPairingFlow.suggestedDeviceName("가나다라마바사아자차카타파하")
        assertEquals(ChildPairingFlow.DEVICE_NAME_MAX, longName.length)
        assertEquals(longName.take(ChildPairingFlow.DEVICE_NAME_MAX), longName)
    }

    @Test
    fun suggestedDeviceNameKeepsTheSuffixWhenTheChildNameIsLong() {
        // v0.10.37 review LOW 5: trim the child name, never the " 기기" suffix.
        val longName = ChildPairingFlow.suggestedDeviceName("가나다라마바사아자차카타파하")
        assertTrue(longName.endsWith(ChildPairingFlow.DEVICE_NAME_SUFFIX))
        assertEquals("가나다라마바사아자차카타파 기기", longName)
        assertEquals(ChildPairingFlow.DEVICE_NAME_MAX, longName.length)
        // A 13-character name exactly fills the base part (16 - " 기기".length).
        val exact = ChildPairingFlow.suggestedDeviceName("가나다라마바사아자차카타파")
        assertEquals("가나다라마바사아자차카타파 기기", exact)
        assertEquals(ChildPairingFlow.DEVICE_NAME_MAX, exact.length)
        // A trailing space at the cut point is trimmed before the suffix.
        assertEquals("가나다라마바사아자차카타 기기", ChildPairingFlow.suggestedDeviceName("가나다라마바사아자차카타 파하"))
    }

    @Test
    fun registeredOnlyDeviceIsNotPairedUntilApprovalOrHeartbeat() {
        val registered = ManagedDevice(
            "d1", "나은 기기", "tablet", listOf("c1"),
            pairingCode = "123456", pairingExpiresAtMs = 999L,
        )
        val approved = registered.copy(
            id = "d2", pairingCode = null, pairingExpiresAtMs = 0L,
            pairedAtMs = 100L,
        )
        val legacyApproved = registered.copy(id = "d3")
        val otherChild = approved.copy(id = "d4", childIds = listOf("c2"))
        val paired = ChildPairingFlow.pairedDevices(
            listOf(registered, approved, legacyApproved, otherChild),
            childId = "c1",
            heartbeatDeviceIds = setOf("d3"),
        )
        assertEquals(listOf("d2", "d3"), paired.map { it.id })
    }

    @Test
    fun pairedAtMsSurvivesSerializeRoundTripAndOldFormatStillLoads() {
        val state = FamilyAdminState(
            children = listOf(
                ManagedChild("c1", "나은", 1, 1, "coral", FamilyAdminState.DEFAULT_BASE_MINUTES),
            ),
            devices = listOf(
                ManagedDevice("d1", "나은 기기", "phone", listOf("c1"), pairedAtMs = 12345L),
            ),
        )
        val loaded = FamilyAdminState.deserialize(state.serialize())
        assertEquals(12345L, loaded.devices.single().pairedAtMs)
        // Pre-v0.10.38 device line (9 fields) still loads, unpaired.
        val old = FamilyAdminState.deserialize(
            "F|우리 가족|부모님|1\n" +
                "C|c1|나은|1|1|coral|60,60,60,60,90,120,120|0|0\n" +
                "D|d1|나은 기기|phone|c1|0|123456|999|0",
        )
        assertEquals(0L, old.devices.single().pairedAtMs)
        assertEquals("123456", old.devices.single().pairingCode)
    }
}
