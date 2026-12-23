package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSnapshotTest {

    private fun family(): FamilyAdminState = FamilyAdminState(
        children = listOf(
            ManagedChild(
                "child-1", "민서", 2, 3, "coral",
                listOf(25, 25, 25, 25, 40, 60, 60),
            ),
            ManagedChild(
                "child-2", "서연", 1, 1, "mint",
                listOf(20, 20, 20, 20, 30, 60, 60),
            ),
        ),
    )

    private fun wallet(): TimeWalletState = TimeWalletState(
        children = listOf(
            ChildWallet(
                childId = "child-1", dayKey = "2026-12-23",
                baseRemainingSec = 20 * 60, baseGrantedSec = 25 * 60,
                carriedRemainingSec = 5 * 60, settlementMigrated = true,
            ),
            ChildWallet(
                childId = "child-2", dayKey = "2026-12-23",
                baseRemainingSec = 8 * 60, baseGrantedSec = 20 * 60,
                settlementMigrated = true,
            ),
        ),
    )

    @Test
    fun sharedDeviceWithoutSelectionAsksProfile() {
        val state = WidgetSnapshot.childWidget(
            family(), wallet(), RewardLedger(),
            activeChildId = null, sharedDevice = true,
            dayKey = "2026-12-23",
        )
        assertNull(state.remainingSec)
        assertTrue(state.needsProfileSelect)
    }

    @Test
    fun sharedDeviceShowsExplicitlySelectedChild() {
        val state = WidgetSnapshot.childWidget(
            family(), wallet(), RewardLedger(),
            activeChildId = "child-1", sharedDevice = true,
            dayKey = "2026-12-23",
        )
        assertEquals("child-1", state.childId)
        assertEquals(25 * 60, state.remainingSec)
        assertTrue(!state.needsProfileSelect)
    }

    @Test
    fun personalDeviceShowsActiveChildOnly() {
        val state = WidgetSnapshot.childWidget(
            family(), wallet(), RewardLedger(),
            activeChildId = "child-2", sharedDevice = false,
            dayKey = "2026-12-23",
        )
        assertEquals("child-2", state.childId)
        assertEquals(8 * 60, state.remainingSec)
        assertTrue(state.lowTime)
    }

    @Test
    fun gaugeUsesGrantedAsDenominatorFloor() {
        val state = WidgetSnapshot.childWidget(
            family(), wallet(), RewardLedger(),
            activeChildId = "child-1", sharedDevice = false,
            dayKey = "2026-12-23",
        )
        // Remaining 25분 (base 20 + carried 5), granted 25분 -> 100%.
        assertEquals(25 * 60, state.remainingSec)
        assertEquals(100, state.gaugePercent)
    }

    @Test
    fun parentRowsScopeAndOverflow() {
        val many = FamilyAdminState(
            children = (1..5).map {
                ManagedChild(
                    "child-$it", "아이$it", 2, 1, "coral",
                    listOf(20, 20, 20, 20, 20, 20, 20),
                )
            },
        )
        val state = WidgetSnapshot.parentWidget(
            many, TimeWalletState(), RewardLedger(),
            dayKey = "2026-12-23", pendingCount = 2,
            heartbeatStatus = HeartbeatStatus.NORMAL,
            lastHeartbeatLabel = "09:00",
        )
        assertEquals(3, state.rows.size)
        assertEquals(2, state.overflowCount)
        assertEquals(2, state.pendingCount)
        assertNull(state.unverifiableLabel)
    }

    @Test
    fun parentSelectedChildrenCapAtThreeAndFilterDeleted() {
        val many = FamilyAdminState(
            children = (1..5).map {
                ManagedChild(
                    "child-$it", "아이$it", 2, 1, "coral",
                    listOf(20, 20, 20, 20, 20, 20, 20),
                )
            },
        )
        val picked = WidgetSnapshot.parentWidget(
            many, TimeWalletState(), RewardLedger(),
            dayKey = "2026-12-23", pendingCount = 0,
            heartbeatStatus = HeartbeatStatus.NORMAL,
            lastHeartbeatLabel = "09:00",
            selectedChildIds = listOf("child-5", "child-3", "gone", "child-1", "child-2"),
        )
        assertEquals(
            listOf("child-5", "child-3", "child-1"),
            picked.rows.map { it.childId },
        )
        assertEquals(2, picked.overflowCount)
        val allGone = WidgetSnapshot.parentWidget(
            many, TimeWalletState(), RewardLedger(),
            dayKey = "2026-12-23", pendingCount = 0,
            heartbeatStatus = HeartbeatStatus.NORMAL,
            lastHeartbeatLabel = "09:00",
            selectedChildIds = listOf("gone"),
        )
        assertEquals(3, allGone.rows.size)
    }

    @Test
    fun parentSingleChildPinAndUnverifiableLabel() {
        val state = WidgetSnapshot.parentWidget(
            family(), wallet(), RewardLedger(),
            dayKey = "2026-12-23", pendingCount = 0,
            heartbeatStatus = HeartbeatStatus.UNVERIFIABLE,
            lastHeartbeatLabel = "08:30",
            onlyChildId = "child-2",
        )
        assertEquals(1, state.rows.size)
        assertEquals("child-2", state.rows[0].childId)
        assertEquals("확인 불가 · 마지막 확인 08:30", state.unverifiableLabel)
    }
}