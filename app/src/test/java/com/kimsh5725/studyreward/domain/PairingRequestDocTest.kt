package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingRequestDocTest {

    private val now = 1_800_000_000_000L

    @Test
    fun missingDocumentIsMissing() {
        assertEquals(PairingRequestDoc.State.MISSING, PairingRequestDoc.parse(null, now).state)
    }

    @Test
    fun pendingRequestStaysPendingUntilItExpires() {
        val raw = mapOf(
            "status" to "pending",
            "authUid" to "uid-1",
            "expiresAtMs" to now + 60_000L,
        )
        assertEquals(PairingRequestDoc.State.PENDING, PairingRequestDoc.parse(raw, now).state)
        assertEquals(
            PairingRequestDoc.State.EXPIRED,
            PairingRequestDoc.parse(raw, now + 60_000L).state,
        )
    }

    @Test
    fun approvedRequestCarriesFamilyDeviceAndProfiles() {
        val raw = mapOf(
            "status" to "approved",
            "familyId" to "family-1",
            "deviceId" to "device-1",
            "childIds" to listOf("child-a", " ", "child-b"),
            "childProfiles" to listOf(
                mapOf(
                    "id" to "child-a",
                    "name" to "나은",
                    "grade" to 2L,
                    "level" to 3L,
                    "colorName" to "mint",
                    "baseMinutesByWeekday" to listOf(60, 60, 60, 60, 90, 120, 120),
                ),
                // Invalid profile (no name) is skipped, not fatal.
                mapOf("id" to "child-x", "name" to " "),
                // Missing optionals fall back to the defaults.
                mapOf("id" to "child-b", "name" to "나연"),
            ),
        )
        val parsed = PairingRequestDoc.parse(raw, now)
        assertEquals(PairingRequestDoc.State.APPROVED, parsed.state)
        assertEquals("family-1", parsed.familyId)
        assertEquals("device-1", parsed.deviceId)
        assertEquals(listOf("child-a", "child-b"), parsed.childIds)
        assertEquals(2, parsed.profiles.size)

        val first = parsed.profiles[0]
        assertEquals("나은", first.name)
        assertEquals(2, first.grade)
        assertEquals(3, first.level)
        assertEquals("mint", first.colorName)
        assertEquals(listOf(60, 60, 60, 60, 90, 120, 120), first.baseMinutesByWeekday)

        val second = parsed.profiles[1]
        assertEquals(1, second.grade)
        assertEquals(1, second.level)
        assertEquals("coral", second.colorName)
        assertEquals(listOf(20, 20, 20, 20, 30, 60, 60), second.baseMinutesByWeekday)
    }

    @Test
    fun approvedWithoutChildProfilesStillApprovesForOlderParentBuilds() {
        val raw = mapOf(
            "status" to "approved",
            "familyId" to "family-1",
            "deviceId" to "device-1",
            "childIds" to listOf("child-a"),
        )
        val parsed = PairingRequestDoc.parse(raw, now)
        assertEquals(PairingRequestDoc.State.APPROVED, parsed.state)
        assertTrue(parsed.profiles.isEmpty())
        assertEquals(listOf("child-a"), parsed.childIds)
    }

    @Test
    fun approvedWithoutBindingIdsIsIncomplete() {
        val missingFamily = mapOf(
            "status" to "approved",
            "familyId" to "",
            "deviceId" to "device-1",
        )
        assertEquals(
            PairingRequestDoc.State.INCOMPLETE,
            PairingRequestDoc.parse(missingFamily, now).state,
        )
        val missingDevice = mapOf(
            "status" to "approved",
            "familyId" to "family-1",
        )
        assertEquals(
            PairingRequestDoc.State.INCOMPLETE,
            PairingRequestDoc.parse(missingDevice, now).state,
        )
    }

    @Test
    fun profileValuesAreClampedAndBadBaseFallsBack() {
        val raw = mapOf(
            "status" to "approved",
            "familyId" to "family-1",
            "deviceId" to "device-1",
            "childIds" to listOf("child-a"),
            "childProfiles" to listOf(
                mapOf(
                    "id" to "child-a",
                    "name" to "나은",
                    "grade" to 99,
                    "level" to -1,
                    "colorName" to "",
                    "baseMinutesByWeekday" to listOf(30, 30, 30), // wrong length
                ),
            ),
        )
        val profile = PairingRequestDoc.parse(raw, now).profiles.single()
        assertEquals(6, profile.grade)
        assertEquals(1, profile.level)
        assertEquals("coral", profile.colorName)
        assertEquals(listOf(20, 20, 20, 20, 30, 60, 60), profile.baseMinutesByWeekday)
    }

    @Test
    fun approvalWinsOverExpiry() {
        // The parent can approve only an unexpired request; if the
        // child's clock drifted past expiresAtMs an approved document
        // must still complete pairing.
        val raw = mapOf(
            "status" to "approved",
            "familyId" to "family-1",
            "deviceId" to "device-1",
            "childIds" to listOf("child-a"),
            "expiresAtMs" to now - 1_000L,
        )
        assertEquals(PairingRequestDoc.State.APPROVED, PairingRequestDoc.parse(raw, now).state)
    }
}
