package com.kimsh5725.studyreward.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeSyncPolicyTest {

    @Test
    fun `first entry syncs, quick return does not`() {
        val now = 1_000_000L
        assertTrue(HomeSyncPolicy.shouldSyncOnEntry(now, 0L, false))
        assertFalse(
            HomeSyncPolicy.shouldSyncOnEntry(
                now, now - HomeSyncPolicy.FRESH_WINDOW_MS + 1, false,
            ),
        )
        assertTrue(
            HomeSyncPolicy.shouldSyncOnEntry(
                now, now - HomeSyncPolicy.FRESH_WINDOW_MS, false,
            ),
        )
        // Minutes in the records screen, then back home: sync.
        assertTrue(
            HomeSyncPolicy.shouldSyncOnEntry(now, now - 4 * 60_000L, false),
        )
    }

    @Test
    fun `already syncing never restarts`() {
        val now = 1_000_000L
        assertFalse(HomeSyncPolicy.shouldSyncOnEntry(now, 0L, true))
        assertFalse(
            HomeSyncPolicy.shouldSyncOnResume(now, now - 60_000L, 0L, true),
        )
    }

    @Test
    fun `resume syncs after a long background stay`() {
        val now = 1_000_000L
        assertTrue(
            HomeSyncPolicy.shouldSyncOnResume(
                now, now - HomeSyncPolicy.FRESH_WINDOW_MS, now, false,
            ),
        )
        assertFalse(
            HomeSyncPolicy.shouldSyncOnResume(
                now, now - 3_000L, now - 3_000L, false,
            ),
        )
    }

    @Test
    fun `clock rollback counts as stale`() {
        val now = 1_000_000L
        assertTrue(HomeSyncPolicy.shouldSyncOnEntry(now, now + 60_000L, false))
    }
}
