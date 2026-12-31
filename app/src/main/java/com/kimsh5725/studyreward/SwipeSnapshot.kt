package com.kimsh5725.studyreward

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import com.kimsh5725.studyreward.domain.SwipeTabsPolicy
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.Executors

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
 * Instead, each side keeps a snapshot of the page as it was
 * last seen (in memory; the location page and its map-only
 * snapshot are also kept as one small JPEG each per child
 * in the app-private cacheDir so the first entry after an
 * update or process restart does not fall back to the grey
 * skeleton and white tiles, 2026-12-31 Gemini review): the
 * location Activity captures
 * its pager area with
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

    fun bitmapFor(
        key: String,
        tag: String?,
        context: Context? = null,
    ): Bitmap? {
        // A memory entry for another child must not block the
        // disk restore for this child (2026-12-31 Gemini
        // review: switching children returned null even when
        // the new child's cached map was on disk).
        val entry = entries[key]
            ?.takeIf { SwipeTabsPolicy.snapshotUsable(it.tag, tag) }
            ?: restoreSnapshot(context, key, tag)
            ?: return null
        return entry.bitmap
    }

    // --- Location snapshots on disk (one JPEG per child) ---
    // The location page and its map-only snapshot are
    // persisted: the page is what the swipe preview and the
    // arrival cover show, the map-only image covers the
    // fresh MapView while tiles load, and without them a
    // cold start (update, process death) showed the grey
    // skeleton in the swipe preview and then a white,
    // tile-less map. The map alone also sat at the top of
    // the preview instead of where the map box sits on the
    // page (2026-12-31 Gemini review), which the page
    // snapshot fixes. The file name hashes key+child tag,
    // so one child's snapshot can never be restored for
    // another; the "map-snapshot-" prefix is kept from the
    // map-only cache so an update does not orphan it.
    private fun snapshotFile(
        context: Context,
        key: String,
        tag: String?,
    ): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((key + "|" + (tag ?: "")).toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return File(context.cacheDir, "map-snapshot-$digest.jpg")
    }

    private fun restoreSnapshot(
        context: Context?,
        key: String,
        tag: String?,
    ): Entry? {
        if (context == null ||
            !SwipeTabsPolicy.isPersistedSnapshotKey(key)
        ) {
            return null
        }
        return try {
            val file = snapshotFile(context, key, tag)
            if (!file.isFile || file.length() == 0L) return null
            val bitmap = BitmapFactory.decodeFile(file.path)
                ?: return null
            Entry(bitmap, tag).also { entries[key] = it }
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    // Captures at 400ms and 1100ms can overlap; a single
    // executor serialises the writes in capture order so
    // two threads never write the same ".tmp" file at once
    // (2026-12-31 Gemini review).
    private val persistExecutor =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "snapshot-persist").apply {
                isDaemon = true
            }
        }

    private fun persistSnapshot(
        context: Context,
        key: String,
        tag: String?,
        bitmap: Bitmap,
    ) {
        if (!SwipeTabsPolicy.isPersistedSnapshotKey(key)) return
        val appContext = context.applicationContext
        persistExecutor.execute {
            try {
                // Downscale: the cover only has to read as the
                // last-seen map for a beat, not stay crisp.
                val maxWidth = 720
                val scaled = if (bitmap.width > maxWidth) {
                    Bitmap.createScaledBitmap(
                        bitmap, maxWidth,
                        maxOf(
                            1,
                            bitmap.height * maxWidth / bitmap.width,
                        ),
                        true,
                    )
                } else {
                    bitmap
                }
                val file = snapshotFile(appContext, key, tag)
                val tmp = File(file.path + ".tmp")
                FileOutputStream(tmp).use { out ->
                    scaled.compress(
                        Bitmap.CompressFormat.JPEG, 75, out,
                    )
                }
                if (scaled !== bitmap) scaled.recycle()
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            } catch (e: Exception) {
                // Losing the disk copy only loses the cold
                // cover; the in-memory snapshot still works.
            } catch (e: OutOfMemoryError) {
            }
        }
    }

    /** Snapshot as a full-bleed preview page, or null. */
    fun previewView(
        context: Context,
        key: String,
        tag: String?,
    ): View? {
        // Same child-switch guard as bitmapFor: an unusable
        // memory entry falls through to the disk copies.
        // The full page wins over the map-only image, whose
        // box would sit at the top of the preview; the map
        // is only the fallback for a cache written before
        // page snapshots were persisted.
        val entry = entries[key]
            ?.takeIf { SwipeTabsPolicy.snapshotUsable(it.tag, tag) }
            ?: restoreSnapshot(context, key, tag)
            ?: entries[mapKey(key)]
                ?.takeIf {
                    SwipeTabsPolicy.snapshotUsable(it.tag, tag)
                }
            ?: restoreSnapshot(context, mapKey(key), tag)
            ?: return null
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
                        persistSnapshot(activity, key, tag, full)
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