package com.kimsh5725.studyreward

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.widget.ImageView
import com.kimsh5725.studyreward.domain.SwipeTabsPolicy

/**
 * Last-seen page snapshots for the location tab crossings
 * (2026-12-29 user report: 위치 탭만 들어갈 때·나올 때 빈
 * 페이지에서 내용이 다시 그려진다).
 *
 * Every other neighbour is preview-rendered through its real
 * show*() function, so its content slides in with the finger.
 * The location page is a separate Activity with a Naver
 * MapView and cannot be rendered inside MainActivity's window,
 * and its neighbours live in MainActivity so they cannot be
 * rendered inside the location window either. Both directions
 * therefore slid in an empty skeleton placeholder and then
 * redrew from blank on commit, while every other tab kept its
 * content visible throughout.
 *
 * Instead, each side keeps a half-resolution snapshot of the
 * page as it was last seen (in memory only, never written to
 * disk): the location Activity captures its pager area with
 * PixelCopy (the map is a surface, so View.draw would miss
 * it), and MainActivity captures the four pages that neighbour
 * the location page with View.draw. A swipe preview then shows
 * that snapshot sliding in, and on arrival the same snapshot
 * covers the page until the real content has had a moment to
 * load, so the crossing reads like the other tabs. The first
 * visit in a process (or after a child switch, see the tag
 * check in [SwipeTabsPolicy.snapshotUsable]) still falls back
 * to the skeleton placeholder.
 */
internal object SwipeSnapshots {

    private class Entry(val bitmap: Bitmap, val tag: String?)

    private val entries = mutableMapOf<String, Entry>()

    /**
     * Set by the location Activity right before it hands back
     * to MainActivity, so screenWithBottom knows this render
     * is a swipe arrival that should be covered by the
     * snapshot until the real page settles. Consumed once.
     */
    @Volatile
    var arrivalKey: String? = null

    fun consumeArrival(key: String): Boolean {
        if (arrivalKey != key) return false
        arrivalKey = null
        return true
    }

    fun bitmapFor(key: String, tag: String?): Bitmap? {
        val entry = entries[key] ?: return null
        return if (SwipeTabsPolicy.snapshotUsable(entry.tag, tag)) {
            entry.bitmap
        } else {
            null
        }
    }

    /** Snapshot as a full-bleed preview page, or null. */
    fun previewView(
        context: Context,
        key: String,
        tag: String?,
    ): View? {
        val bitmap = bitmapFor(key, tag) ?: return null
        return imageView(context, bitmap)
    }

    fun imageView(context: Context, bitmap: Bitmap): ImageView =
        ImageView(context).apply {
            setImageBitmap(bitmap)
            // The snapshot was taken at this page's exact size
            // on this device, so stretching to fill reproduces
            // the page 1:1 (half resolution, slightly soft
            // while sliding, replaced by the real page).
            scaleType = ImageView.ScaleType.FIT_XY
            // Arrival covers sit over the pager for ~1s; they
            // must never become the touch target or a swipe
            // started right after arriving is swallowed.
            isClickable = false
            isFocusable = false
            importantForAccessibility =
                View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    /** Capture a plain view hierarchy (no surfaces) at half size. */
    fun captureView(key: String, tag: String?, view: View) {
        if (view.width <= 0 || view.height <= 0) return
        try {
            val bitmap = Bitmap.createBitmap(
                maxOf(1, view.width / 2),
                maxOf(1, view.height / 2),
                Bitmap.Config.ARGB_8888,
            )
            val canvas = Canvas(bitmap)
            canvas.scale(
                bitmap.width.toFloat() / view.width,
                bitmap.height.toFloat() / view.height,
            )
            view.draw(canvas)
            entries[key] = Entry(bitmap, tag)
        } catch (e: Exception) {
            // A failed snapshot only loses the preview; the
            // skeleton placeholder still covers the swipe.
        } catch (e: OutOfMemoryError) {
            entries.remove(key)
        }
    }

    /**
     * Capture [anchor]'s window area, including surface
     * content (the Naver map), at half size.
     */
    fun captureWindow(
        activity: Activity,
        anchor: View,
        key: String,
        tag: String?,
    ) {
        if (anchor.width <= 0 || anchor.height <= 0) return
        val location = IntArray(2)
        anchor.getLocationInWindow(location)
        val rect = Rect(
            location[0], location[1],
            location[0] + anchor.width,
            location[1] + anchor.height,
        )
        val full = try {
            Bitmap.createBitmap(
                anchor.width, anchor.height,
                Bitmap.Config.ARGB_8888,
            )
        } catch (e: OutOfMemoryError) {
            entries.remove(key)
            return
        }
        try {
            PixelCopy.request(
                activity.window, rect, full,
                { result ->
                    if (result == PixelCopy.SUCCESS) {
                        val half = Bitmap.createScaledBitmap(
                            full,
                            maxOf(1, full.width / 2),
                            maxOf(1, full.height / 2),
                            true,
                        )
                        if (half !== full) full.recycle()
                        entries[key] = Entry(half, tag)
                    } else {
                        full.recycle()
                    }
                },
                Handler(Looper.getMainLooper()),
            )
        } catch (e: Exception) {
            full.recycle()
        }
    }
}
