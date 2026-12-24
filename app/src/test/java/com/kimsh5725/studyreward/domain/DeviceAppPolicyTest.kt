package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceAppPolicyTest {

    @Test
    fun `allowed list is pruned to apps installed on that device`() {
        val policy = DeviceAppPolicy(
            installedApps = listOf(
                InstalledApp("카메라", "com.example.camera"),
                InstalledApp("전화", "com.example.phone"),
            ),
            allowedPackages = setOf("com.example.camera", "com.example.removed"),
        )
        assertEquals(setOf("com.example.camera"), policy.prunedToInstalled().allowedPackages)
    }

    @Test
    fun `empty installed list keeps policy until device publishes`() {
        val policy = DeviceAppPolicy(allowedPackages = setOf("com.example.camera"))
        assertEquals(policy, policy.prunedToInstalled())
    }

    @Test
    fun `toggling allowed stamps policy time`() {
        val policy = DeviceAppPolicy().withAllowed("com.example.camera", true, nowMs = 123L)
        assertEquals(setOf("com.example.camera"), policy.allowedPackages)
        assertEquals(123L, policy.policyUpdatedAtMs)
        val off = policy.withAllowed("com.example.camera", false, nowMs = 456L)
        assertTrue(off.allowedPackages.isEmpty())
        assertEquals(456L, off.policyUpdatedAtMs)
    }

    @Test
    fun `installed list excludes own app and duplicates`() {
        val apps = DeviceAppPolicy.normalizeInstalled(
            listOf(
                InstalledApp("다풀고", "com.kimsh5725.studyreward"),
                InstalledApp("카메라", "com.example.camera"),
                InstalledApp("카메라2", "com.example.camera"),
                InstalledApp("", "com.example.phone"),
            ),
            ownPackage = "com.kimsh5725.studyreward",
        )
        assertEquals(
            listOf("com.example.phone", "com.example.camera"),
            apps.map { it.packageName },
        )
    }
}
