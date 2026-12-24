package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyAdminTest {

    @Test
    fun sampleFamilyMatchesExistingIds() {
        val state = FamilyAdminState.sample()
        assertEquals(listOf("child-1", "child-2"), state.children.map { it.id })
        assertTrue(state.devices.last().isShared)
        // Wednesday (index 2) uses the initial base time (2026-12-24).
        assertEquals(60 * 60, state.children[0].toChildProfile(2).baseRemainingSec)
        assertEquals(60 * 60, state.children[1].toChildProfile(2).baseRemainingSec)
    }

    @Test
    fun addChildAssignsUnusedColourAndInitialBaseTime() {
        val state = FamilyAdminState.sample().addChild("child-3", "하준", 4, 2)
        val added = state.child("child-3")!!
        assertEquals("sky", added.colorName)
        assertEquals(listOf(60, 60, 60, 60, 90, 120, 120), added.baseMinutesByWeekday)
    }

    @Test
    fun chosenColourIsKeptOnAddAndUpdate() {
        val added = FamilyAdminState.sample()
            .addChild("child-3", "하준", 4, 2, colorName = "lavender")
        assertEquals("lavender", added.child("child-3")!!.colorName)
        val updated = added.updateChildBasic(
            "child-3", "하준", 4, 3, colorName = "mint",
        )
        assertEquals("mint", updated.child("child-3")!!.colorName)
        // Omitting or passing an unknown colour keeps the stored one.
        assertEquals(
            "mint",
            updated.updateChildBasic("child-3", "하준", 4, 3)
                .child("child-3")!!.colorName,
        )
        assertEquals(
            "mint",
            updated.updateChildBasic("child-3", "하준", 4, 3, colorName = "nope")
                .child("child-3")!!.colorName,
        )
    }

    @Test
    fun policyUpdateRecordsHistoryAndBumpsVersion() {
        val before = FamilyAdminState.sample()
        val after = before.updateChildPolicy(
            "child-1", listOf(70, 60, 60, 60, 90, 120, 120),
            updatedBy = "엄마", nowMs = 1_000L,
        )
        assertEquals(before.policyVersion + 1, after.policyVersion)
        assertEquals(70, after.child("child-1")!!.baseMinutesOn(0))
        val history = after.historyFor("child-1")
        assertEquals(1, history.size)
        assertTrue(history.single().summary.contains("월 기본 60→70분"))
    }

    @Test
    fun historyKeepsMoreThanTwentyEntriesForHistoryTab() {
        // 이력 탭에서 다 확인하는 기록 (2026-12-24): 기본 한도 100건.
        var state = FamilyAdminState.sample()
        repeat(30) { i ->
            state = state.recordHistory("child-1", "기록 $i", "아빠", i.toLong())
        }
        assertEquals(30, state.historyFor("child-1").size)
        assertEquals("기록 29", state.historyFor("child-1").first().summary)
    }

    @Test
    fun pairingCodeExpiresAndRevokeClearsIt() {
        val issued = FamilyAdminState.sample()
            .issuePairingCode("device-phone", "482913", nowMs = 0L)
        val device = issued.device("device-phone")!!
        assertEquals(PairingState.PENDING, device.pairingState(60_000L))
        assertEquals(PairingState.EXPIRED, device.pairingState(5 * 60 * 1000L))
        val revoked = issued.revokeDevice("device-phone").device("device-phone")!!
        assertEquals(PairingState.REVOKED, revoked.pairingState(0L))
        assertNull(revoked.pairingCode)
    }

    @Test
    fun removingChildUnlinksDevices() {
        val state = FamilyAdminState.sample().removeChild("child-1")
        assertEquals(listOf("child-2"), state.children.map { it.id })
        // Personal phone had only child-1, so it is dropped; tablet stays.
        assertEquals(listOf("device-tablet"), state.devices.map { it.id })
        assertEquals(listOf("child-2"), state.devices.single().childIds)
    }

    @Test
    fun deviceProfileNeverFallsBackToSampleOrOtherChild() {
        val sample = FamilyAdminState.sample()
        // All devices revoked: 0-second placeholder, not the sample tablet (+30분).
        val allRevoked = sample.copy(devices = sample.devices.map { it.copy(revoked = true) })
        val none = allRevoked.deviceProfileFor("child-1", "device-tablet")
        assertEquals("연결된 기기 없음", none.name)
        assertEquals(0, none.bonusRemainingSec)
        // Only child-2's device remains usable: child-1 must not borrow it.
        val onlyOther = sample.copy(
            devices = listOf(
                sample.devices[0].copy(revoked = true),
                sample.devices[1].copy(childIds = listOf("child-2")),
            ),
        )
        assertEquals("연결된 기기 없음", onlyOther.deviceProfileFor("child-1").name)
        assertEquals("device-tablet", onlyOther.deviceProfileFor("child-2").id)
        // Preferred device is honoured only when linked to the child.
        assertEquals("device-phone", sample.deviceProfileFor("child-1", "device-phone").id)
    }

    @Test
    fun serializeRoundTripAndCorruptLinesSkipped() {
        val state = FamilyAdminState.sample()
            .updateChildPolicy("child-2", listOf(20, 20, 30, 20, 30, 60, 60), "아빠", 2_000L)
            .issuePairingCode("device-tablet", "123456", nowMs = 3_000L)
        val restored = FamilyAdminState.deserialize(state.serialize() + "\nX|broken")
        assertEquals(state.children, restored.children)
        assertEquals(state.devices, restored.devices)
        assertEquals(state.history, restored.history)
        assertEquals(state.policyVersion, restored.policyVersion)
        assertEquals(2, FamilyAdminState.deserialize(null).children.size)
    }

    @Test
    fun withPairedDeviceRegistersAndHealsChildDevice() {
        // Pairing adopted profiles only, so the child home fell back
        // to the no-device placeholder (v0.10.34 fix).
        val state = FamilyAdminState(
            children = listOf(
                ManagedChild(
                    "child-1", "민서", 2, 3, "coral",
                    listOf(60, 60, 60, 60, 90, 120, 120),
                ),
            ),
        )
        assertEquals(
            FamilyAdminState.NO_DEVICE.id,
            state.deviceProfileFor("child-1").id,
        )
        val healed = state.withPairedDevice(
            ManagedDevice("dev-1", "거실 태블릿", "tablet", listOf("child-1")),
        )
        assertEquals("거실 태블릿", healed.deviceProfileFor("child-1", "dev-1").name)
        assertEquals("tablet", healed.deviceProfileFor("child-1", "dev-1").deviceType)
        // Re-upsert refreshes identity but keeps local bonus fields.
        val withBonus = healed.copy(
            devices = healed.devices.map { it.copy(bonusRemainingSec = 900) },
        ).withPairedDevice(
            ManagedDevice("dev-1", "나은 태블릿", "tablet", listOf("child-1")),
        )
        assertEquals("나은 태블릿", withBonus.device("dev-1")!!.name)
        assertEquals(900, withBonus.device("dev-1")!!.bonusRemainingSec)
        // Unknown children are dropped; nothing known, nothing stored.
        val unknown = state.withPairedDevice(
            ManagedDevice("dev-2", "폰", "phone", listOf("ghost")),
        )
        assertEquals(null, unknown.device("dev-2"))
    }

    @Test
    fun carryoverConfigRoundTripsAndOldFormatDefaults() {
        val state = FamilyAdminState(
            children = listOf(
                ManagedChild(
                    "child-1", "민서", 2, 3, "coral",
                    listOf(25, 25, 25, 25, 40, 60, 60),
                    carryoverConfig = CarryoverConfig(
                        enabled = true, ratioPercent = 30, minScorePercent = 80,
                    ),
                ),
            ),
        )
        val restored = FamilyAdminState.deserialize(state.serialize())
        assertEquals(
            CarryoverConfig(true, 30, 80),
            restored.child("child-1")!!.carryoverConfig,
        )
        val old = "F|우리 가족|부모님|1\n" +
            "C|child-1|민서|2|3|coral|25,25,25,25,40,60,60|600|0"
        val fromOld = FamilyAdminState.deserialize(old)
        assertEquals(
            CarryoverConfig(),
            fromOld.child("child-1")!!.carryoverConfig,
        )
    }
}
