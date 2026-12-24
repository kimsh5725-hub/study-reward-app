package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
}
