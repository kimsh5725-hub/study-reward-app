package com.kimsh5725.studyreward

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import android.widget.ScrollView
import com.kimsh5725.studyreward.domain.SolutionNote

/**
 * 풀이노트 canvas: draws [SolutionNote] strokes and, unless
 * [readOnly], captures finger strokes. X maps to the canvas width;
 * Y maps to a fixed reference height ([refHeightDp], the small
 * note height) so inline 크게보기 reveals more writing area below
 * instead of stretching strokes (2026-12-24). In eraser mode a
 * touch drops the strokes under the finger (일부 지우개). The
 * parent must not scroll while drawing, so touch events ask
 * ancestors to stop intercepting.
 */
internal class SolutionNoteView(
    context: Context,
    initialEncoded: String,
    private val readOnly: Boolean,
    private val refHeightDp: Int = 220,
    private val onChange: (String) -> Unit,
) : View(context) {

    var eraserMode: Boolean = false
        set(value) {
            field = value
            eraserPoint = null
            invalidate()
        }

    private var strokes: MutableList<MutableList<Pair<Int, Int>>> =
        SolutionNote.decode(initialEncoded)
            .map { it.toMutableList() }
            .toMutableList()

    private var eraserPoint: Pair<Float, Float>? = null

    // Completed-stroke Path cache (2026-12-30 lag report): onDraw
    // used to drawLine every segment and allocate a Pair per point
    // on every ACTION_MOVE frame, so cost grew with every stroke.
    private var cachedPaths: List<Path> = emptyList()
    private var cachedStrokeCount = 0
    private var drawingStroke = false
    private var cachedWidth = -1
    private var cachedRefHeightPx = -1f
    private var pathsDirty = true

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0x3A, 0x3A, 0x3C)
        strokeWidth = 6f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val eraserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0xE0, 0x6C, 0x5A)
        strokeWidth = 3f
        style = Paint.Style.STROKE
    }

    private val refHeightPx: Float
        get() = refHeightDp * resources.displayMetrics.density
    private val eraserRadiusPx: Float
        get() = 28f * resources.displayMetrics.density

    fun load(encoded: String) {
        strokes = SolutionNote.decode(encoded)
            .map { it.toMutableList() }
            .toMutableList()
        drawingStroke = false
        pathsDirty = true
        invalidate()
    }

    fun clear() {
        strokes.clear()
        drawingStroke = false
        pathsDirty = true
        invalidate()
        onChange("")
    }

    private fun pxX(point: Pair<Int, Int>): Float =
        point.first / 1000f * width

    private fun pxY(point: Pair<Int, Int>): Float =
        point.second / 1000f * refHeightPx

    private fun strokePath(stroke: List<Pair<Int, Int>>): Path {
        val path = Path()
        if (stroke.isEmpty()) return path
        path.moveTo(pxX(stroke[0]), pxY(stroke[0]))
        if (stroke.size == 1) {
            // Zero-length line with round cap renders as a dot.
            path.lineTo(pxX(stroke[0]), pxY(stroke[0]))
        }
        for (i in 1 until stroke.size) {
            path.lineTo(pxX(stroke[i]), pxY(stroke[i]))
        }
        return path
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        if (pathsDirty || cachedWidth != width ||
            cachedRefHeightPx != refHeightPx
        ) {
            // Completed strokes are cached; the in-progress stroke
            // is rebuilt per frame (one path, no allocs per point
            // beyond the Path itself).
            val completed =
                if (drawingStroke) strokes.dropLast(1) else strokes
            cachedPaths = completed.map { strokePath(it) }
            cachedStrokeCount = cachedPaths.size
            cachedWidth = width
            cachedRefHeightPx = refHeightPx
            pathsDirty = false
        } else {
            // Incremental O(1) append: fold newly completed
            // strokes into the cache instead of rebuilding every
            // path (2026-12-31). Starting a new stroke used to
            // drop the previous one from the cache (dropLast(1)
            // with pathsDirty still false), so it blinked out
            // until ACTION_UP.
            val completedCount =
                if (drawingStroke) strokes.size - 1 else strokes.size
            if (cachedStrokeCount < completedCount) {
                cachedPaths = cachedPaths + strokes
                    .subList(cachedStrokeCount, completedCount)
                    .map { strokePath(it) }
                cachedStrokeCount = completedCount
            }
        }
        for (path in cachedPaths) canvas.drawPath(path, paint)
        if (drawingStroke) {
            strokes.lastOrNull()?.let {
                canvas.drawPath(strokePath(it), paint)
            }
        }
        eraserPoint?.let { (x, y) ->
            canvas.drawCircle(x, y, eraserRadiusPx, eraserPaint)
        }
    }

    // Two-finger scroll (2026-12-24): one finger draws, two fingers
    // scroll the page, so the canvas can never trap the user even
    // when it fills the viewport. [multiTouchY] is the last
    // centroid Y while a multi-touch gesture is active.
    private var multiTouchY: Float? = null

    private fun centroidY(event: MotionEvent): Float {
        var sum = 0f
        for (i in 0 until event.pointerCount) sum += event.getY(i)
        return sum / event.pointerCount
    }

    private fun ancestorScrollView(): ScrollView? {
        var view = parent
        while (view is View) {
            if (view is ScrollView) return view
            view = view.parent
        }
        return null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (readOnly || width == 0 || height == 0) return false
        val point = ((event.x / width) * 1000).toInt().coerceIn(0, 1000) to
            ((event.y / refHeightPx) * 1000).toInt()
                .coerceIn(0, SolutionNote.MAX_Y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                multiTouchY = null
                if (eraserMode) eraseAt(event.x, event.y, point)
                else {
                    strokes.add(mutableListOf(point))
                    drawingStroke = true
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Second finger: this is a scroll, not a stroke.
                // Drop the partial stroke the first finger started.
                if (!eraserMode && strokes.isNotEmpty()) {
                    strokes.removeAt(strokes.lastIndex)
                    drawingStroke = false
                    pathsDirty = true
                }
                eraserPoint = null
                multiTouchY = centroidY(event)
                onChange(SolutionNote.encode(strokes))
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // Re-baseline on the remaining finger(s) so lifting
                // one finger does not make the page jump; drawing
                // does not resume until every finger is up.
                if (multiTouchY != null) {
                    val remaining = (0 until event.pointerCount)
                        .filter { it != event.actionIndex }
                    multiTouchY = if (remaining.isEmpty()) {
                        null
                    } else {
                        remaining.sumOf { event.getY(it).toDouble() }
                            .toFloat() / remaining.size
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val lastY = multiTouchY
                if (lastY != null) {
                    val currentY = centroidY(event)
                    ancestorScrollView()?.scrollBy(
                        0,
                        (lastY - currentY).toInt(),
                    )
                    multiTouchY = currentY
                } else if (eraserMode) {
                    eraseAt(event.x, event.y, point)
                } else {
                    val current = strokes.lastOrNull() ?: return true
                    val last = current.lastOrNull()
                    if (last == null ||
                        kotlin.math.abs(last.first - point.first) >= 4 ||
                        kotlin.math.abs(last.second - point.second) >= 4
                    ) {
                        current.add(point)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // Stroke finished: the incremental append in
                // onDraw folds it into the cache (no full rebuild).
                drawingStroke = false
                parent?.requestDisallowInterceptTouchEvent(false)
                eraserPoint = null
                multiTouchY = null
                onChange(SolutionNote.encode(strokes))
            }
            else -> return false
        }
        invalidate()
        return true
    }

    private fun eraseAt(px: Float, py: Float, point: Pair<Int, Int>) {
        eraserPoint = px to py
        val radiusX = (eraserRadiusPx / width * 1000).toInt()
        val radiusY = (eraserRadiusPx / refHeightPx * 1000).toInt()
        strokes = SolutionNote.eraseNear(
            strokes, point.first, point.second, radiusX, radiusY,
        ).map { it.toMutableList() }.toMutableList()
        pathsDirty = true
    }
}
