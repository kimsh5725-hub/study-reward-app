package com.kimsh5725.studyreward

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AllowanceLoadStateTest {

    @Test
    fun firstEmptySnapshotAlwaysRerendersToClearLoading() {
        // 2027-01-01 bug: old callback compared request keys only, so
        // an empty first snapshot ("" == "") never re-rendered and the
        // allowance card stayed on "불러오는 중…".
        val initial = AllowanceLoadState()
        val (next, render) = initial.withSnapshot("")
        assertTrue(render)
        assertTrue(next.loaded)
        assertEquals("", next.requestKey)
        assertFalse(next.failed)
        // The same empty snapshot again must not redraw needlessly.
        val (again, renderAgain) = next.withSnapshot("")
        assertFalse(renderAgain)
        assertEquals(next, again)
    }

    @Test
    fun changedRequestsRerenderAndClearPriorError() {
        val (failed, firstRender) = AllowanceLoadState().withError("network")
        assertTrue(firstRender)
        assertTrue(failed.failed)
        // A list arriving after an error renders and clears the notice.
        val (recovered, render) = failed.withSnapshot("req-1:PENDING")
        assertTrue(render)
        assertFalse(recovered.failed)
        assertTrue(recovered.loaded)
        assertEquals("req-1:PENDING", recovered.requestKey)
        // Identical follow-up key does not redraw.
        val (_, same) = recovered.withSnapshot("req-1:PENDING")
        assertFalse(same)
        // A status change does.
        val (_, changed) = recovered.withSnapshot("req-1:GRANTED")
        assertTrue(changed)
    }

    @Test
    fun listenerErrorRendersOnceWithGuidanceMessage() {
        // Failure while still loading must end loading (so the card
        // shows the accrued total + guidance instead of "불러오는 중…").
        val (failed, render) = AllowanceLoadState().withError("  ")
        assertTrue(render)
        assertTrue(failed.loaded)
        assertTrue(failed.failed)
        assertEquals(
            "용돈 요청 내역을 불러오지 못했어요.",
            failed.errorMessage,
        )
        // Repeating the same error must not loop redraws.
        val (again, rerender) = failed.withError("  ")
        assertFalse(rerender)
        assertEquals(failed, again)
        // A different failure message renders once more.
        val (changed, rerender2) = failed.withError("quota")
        assertTrue(rerender2)
        assertEquals("quota", changed.errorMessage)
    }
}
