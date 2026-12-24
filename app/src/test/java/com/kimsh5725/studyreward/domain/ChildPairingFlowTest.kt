package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ChildPairingFlowTest {

    @Test
    fun newChildContinuesToPairingScreenAndEditStays() {
        assertEquals(ChildSaveNext.PAIRING_SCREEN, ChildPairingFlow.nextAfterSave(isNewChild = true))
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
}
