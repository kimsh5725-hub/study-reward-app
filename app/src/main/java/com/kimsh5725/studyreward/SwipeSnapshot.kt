package com.kimsh5725.studyreward

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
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

    private class Entry(
        val bitmap: Bitmap,
        val tag: String?,
        /** Fixed-header height inside [bitmap], 0 if none. */
        val headerHeightPx: Int = 0,
    )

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
        val entry = entries[key] ?: return null
        if (!SwipeTabsPolicy.snapshotUsable(entry.tag, tag)) {
            return null
        }
        return imageView(context, entry.bitmap, entry.headerHeightPx)
    }

    fun imageView(
        context: Context,
        bitmap: Bitmap,
        headerHeightPx: Int = 0,
    ): View =
        SnapshotView(context, bitmap, headerHeightPx).apply {
            tag = SWIPE_SNAPSHOT_TAG
            // Arrival covers sit over the pager for ~1s; they
            // must never become the touch target or a swipe
            // started right after arriving is swallowed.
            isClickable = false
            isFocusable = false
            importantForAccessibility =
                View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    /**
     * Draws a snapshot at the pager's width, anchored to the
     * top, instead of stretching it to the pager's height
     * (2026-12-30 user video: 스와이프하면 옆 페이지와 높이가
     * 안 맞아 다시 맞춰지고, 넘어간 뒤에도 화면이 이상해짐).
     * The two activities' pager areas differ in height (their
     * bottom tab bars are not the same height), so FIT_XY
     * stretched the neighbour page vertically while sliding
     * and it snapped back to its real height on arrival.
     * Top-anchored at natural aspect, the header/tab rows line
     * up with the real page exactly; any height difference is
     * absorbed at the bottom, filled with the snapshot's own
     * background colour so the page underneath never shows
     * through a transparent or short bitmap.
     */
    internal class SnapshotView(
        context: Context,
        private val bitmap: Bitmap,
        /** Fixed-header height in bitmap pixels, 0 if none. */
        val snapshotHeaderHeightPx: Int = 0,
    ) : View(context) {

        val snapshotWidthPx: Int
            get() = bitmap.width

        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val bgPaint = Paint().apply {
            color = try {
                bitmap.getPixel(0, 0)
            } catch (e: Exception) {
                0
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return
            canvas.drawRect(
                0f, 0f, width.toFloat(), height.toFloat(), bgPaint,
            )
            val destHeight =
                width * bitmap.height / maxOf(1, bitmap.width)
            canvas.drawBitmap(
                bitmap,
                null,
                Rect(0, 0, width, destHeight),
                paint,
            )
        }
    }

    /** Capture a plain view hierarchy (no surfaces) full size.
     * Half size read as blurry for the whole arrival cover
     * (2026-12-30); one page bitmap in memory is affordable. */
    fun captureView(key: String, tag: String?, view: View) {
        if (view.width <= 0 || view.height <= 0) return
        try {
            val bitmap = Bitmap.createBitmap(
                maxOf(1, view.width),
                maxOf(1, view.height),
                Bitmap.Config.ARGB_8888,
            )
            val canvas = Canvas(bitmap)
            // Fill with the page background first: areas the
            // hierarchy does not paint (below a short scroll
            // content, around cards) would otherwise stay
            // transparent and let the page underneath show
            // through the sliding preview.
            (view.background as? ColorDrawable)?.let {
                canvas.drawColor(it.color)
            }
            canvas.scale(
                bitmap.width.toFloat() / view.width,
                bitmap.height.toFloat() / view.height,
            )
            view.draw(canvas)
            entries[key] = Entry(
                bitmap, tag,
                (view as? SwipePagerLayout)
                    ?.fixedHeaderHeightPx ?: 0,
            )
        } catch (e: Exception) {
            // A failed snapshot only loses the preview; the
            // skeleton placeholder still covers the swipe.
        } catch (e: OutOfMemoryError) {
            entries.remove(key)
        }
    }

    /** Map-only snapshot key for [key]'s page. */
    fun mapKey(key: String): String = key + "#map"

    /**
     * Capture [anchor]'s window area, including surface
     * content (the Naver map), at full size.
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
        val headerHeightPx =
            (anchor as? SwipePagerLayout)?.fixedHeaderHeightPx ?: 0
        try {
            PixelCopy.request(
                activity.window, rect, full,
                { result ->
                    if (result == PixelCopy.SUCCESS) {
                        entries[key] = Entry(full, tag, headerHeightPx)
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
