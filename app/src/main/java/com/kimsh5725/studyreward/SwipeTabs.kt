package com.kimsh5725.studyreward

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.kimsh5725.studyreward.diag.DiagLog
import com.kimsh5725.studyreward.domain.ParentHomeModel
import com.kimsh5725.studyreward.domain.RecordFilter
import com.kimsh5725.studyreward.domain.SwipeTabsPolicy
import com.kimsh5725.studyreward.location.ParentQuizAlerts

/**
 * Swipe between tabs with the neighbouring page visible while
 * dragging (2026-12-29 user request: 기록/설정 탭 스와이프 시 옆
 * 페이지 동시 표시).
 *
 * Why not ViewPager2: every screen in this app is built by a
 * show*() function that calls setContentView itself and mutates
 * navigation state (screen/navTab/backStack/drafts/listeners).
 * There are no page-builder functions a pager adapter could call
 * without side effects, and extracting them from the 11k-line
 * MainActivity would be a far riskier change than this file.
 *
 * Instead [SwipePagerLayout] wraps the content column that
 * screenWithBottom already builds (bottom tab bar stays fixed
 * outside it). When a horizontal drag starts, the neighbour page
 * is rendered once through its real show*() function with its
 * root captured before it can attach (see renderSwipePreview:
 * attaching it would detach the current screen mid-touch and
 * cancel the drag), its content column is lifted out, and the
 * two columns slide together
 * 1:1 with the finger. Releasing past the threshold commits by
 * calling the same navigation the tab tap would call, which
 * re-renders the neighbour for real; the preview column is then
 * discarded. Cancelling slides back and discards it.
 *
 * Two neighbours are never preview-rendered, because rendering
 * them has side effects a peek must not trigger:
 *  - 위치 (지도): a separate Activity (ParentLocationActivity)
 *    with a Naver MapView; it cannot live inside this window.
 *    Its last-seen snapshot slides in instead (SwipeSnapshots),
 *    falling back to a labelled skeleton placeholder on the
 *    first visit; the location Activity does the same with
 *    snapshots of the pages that neighbour it.
 *  - 자녀 홈: rendering it starts metering/sync and can request
 *    permissions, so it shows a labelled placeholder page.
 * Parent home is preview-rendered only when it would not pop a
 * notification-permission request mid-drag.
 *
 * Gesture guards: a drag that starts on a WebView, a map, a
 * horizontal scroller, a SeekBar, an EditText, a Switch, the
 * 풀이노트 canvas, or a view tagged [SWIPE_GUARD_TAG] (parent-home
 * child card) never becomes a page swipe. Vertical-dominant drags
 * stay with the ScrollView. Screen-edge drags are left to the
 * system back gesture, and no swipe starts while the keyboard is
 * up. Lesson/quiz screens register no swipe spec at all.
 */

/** Tag for views that own horizontal drags (child-card swipe). */
internal const val SWIPE_GUARD_TAG = "dapulgo-swipe-guard"

/** Tag on the bottom tab bar so previews can drop it. */
internal const val BOTTOM_NAV_TAG = "dapulgo-bottom-nav"

/** Tag on the fixed 기록/설정 header inside a swipe pager. */
internal const val SWIPE_HEADER_TAG = "dapulgo-swipe-header"

/** Tag on the sliding body below a fixed header. */
internal const val SWIPE_BODY_TAG = "dapulgo-swipe-body"

/** Tag on the 보상 시간/용돈 tab row split out as a sub-header. */
internal const val SWIPE_SUB_HEADER_TAG = "dapulgo-swipe-sub-header"

/** Tag on snapshot preview views (whole page incl. header). */
internal const val SWIPE_SNAPSHOT_TAG = "dapulgo-swipe-snapshot"

/**
 * Tag on a preview that could only be built as a whole page
 * (its header could not be split out), so the pager falls
 * back to a whole-page slide for that transition.
 */
internal const val SWIPE_WHOLE_PAGE_TAG = "dapulgo-swipe-whole-page"

/**
 * One neighbouring page: [preview] builds the column shown while
 * dragging (null = no preview, rubber-band only), [commit] runs
 * the real navigation on release.
 *
 * [keepPreviewOnCommit] is for commits that leave this window
 * (startActivity to the location screen, or back from it): the
 * activity switch is asynchronous, so removing the preview and
 * snapping the current page back to x=0 in the settle end action
 * flashes the old page for the frames until the other window
 * covers this one (2026-12-29 user report: 위치 스와이프
 * 깜빡임). Keeping the settled preview on screen until this
 * window is covered makes the switch a single cut from the
 * placeholder to the real page. In-window commits replace the
 * content synchronously and must not set this.
 */
internal class SwipePage(
    val label: String,
    val preview: () -> View?,
    val keepPreviewOnCommit: Boolean = false,
    /**
     * 기록/설정 내부 탭 이동: [preview] is only the body below
     * the shared header, which stays fixed while dragging
     * (2026-12-30 user video). A whole-page snapshot preview is
     * cropped to its body part by the pager instead.
     */
    val bodyOnly: Boolean = false,
    /**
     * 보상 시간 <-> 용돈: the second tab row under the 설정
     * header also stays fixed and only the body below it
     * slides (2026-12-30 user report). False when leaving
     * 보상, where that row slides away with the body.
     */
    val keepSubHeader: Boolean = false,
    val commit: () -> Unit,
)

internal class SwipeSpec(
    val prev: SwipePage?,
    val next: SwipePage?,
)

/**
 * Labelled stand-in page for neighbours that cannot be rendered.
 * [skeleton] ("map" / "list") draws the real page's rough shape
 * (header, date row, map-sized box / card rows) instead of a
 * centred icon, so the cut from placeholder to the real page on
 * commit does not read as a flicker (2026-12-29 user report).
 */
internal fun swipePlaceholderPage(
    context: Context,
    label: String,
    sub: String,
    bg: Int,
    ink: Int,
    muted: Int,
    iconRes: Int? = null,
    tabLabels: List<String>? = null,
    selectedTab: Int = -1,
    card: Int = 0,
    headerLabel: String = "설정",
    skeleton: String? = null,
): View {
    fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
    // Skeleton boxes must not use the opaque card colour: the
    // real 기록 page has no white cards (list rows sit directly
    // on the cream bg), so pure-white boxes read as a white
    // background flashing in and out during the swipe
    // (2026-12-29 user report). A faint muted tint over the bg
    // keeps the shape hint without the flash. [card] stays in
    // the signature for callers but is deliberately unused.
    val cardColor = (muted and 0x00FFFFFF) or (0x24 shl 24)
    fun skeletonBox(heightDp: Int): View = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(cardColor)
        }
        layoutParams = LinearLayout.LayoutParams(-1, dp(heightDp))
            .apply { bottomMargin = dp(12) }
    }
    return LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(bg)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        if (tabLabels != null) {
            // Same header + underline-tab shape as the real page,
            // so the placeholder reads as that tab sliding in.
            addView(TextView(context).apply {
                text = headerLabel
                textSize = 18f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ink)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(-1, dp(44))
            })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { bottomMargin = dp(12) }
                tabLabels.forEachIndexed { index, tab ->
                    val selected = index == selectedTab
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        layoutParams =
                            LinearLayout.LayoutParams(0, -2, 1f)
                        addView(TextView(context).apply {
                            text = tab
                            textSize = 15f
                            setTypeface(
                                typeface,
                                if (selected) Typeface.BOLD
                                else Typeface.NORMAL,
                            )
                            setTextColor(if (selected) ink else muted)
                            gravity = Gravity.CENTER
                            setPadding(dp(2), dp(8), dp(2), dp(6))
                        })
                        addView(View(context).apply {
                            setBackgroundColor(if (selected) ink else muted)
                            layoutParams = LinearLayout.LayoutParams(
                                -1, if (selected) dp(3) else dp(1),
                            )
                        })
                    })
                }
            })
        }
        if (skeleton != null) {
            if (tabLabels == null && headerLabel.isNotEmpty()) {
                // Real page header: centred title, 44dp tall.
                // An empty headerLabel is a body-only placeholder
                // sliding under a fixed header: no header row.
                addView(TextView(context).apply {
                    text = label
                    textSize = 18f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(ink)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        -1, dp(44),
                    ).apply { bottomMargin = dp(12) }
                })
            }
            if (skeleton == "map") {
                // Date row shape (‹ 오늘 ›) above the map.
                addView(TextView(context).apply {
                    text = "‹   오늘   ›"
                    textSize = 15f
                    setTextColor(muted)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        -1, dp(44),
                    ).apply { bottomMargin = dp(10) }
                })
                // Map-sized box (real map frame is 360dp) with
                // the label centred where the map will load.
                addView(FrameLayout(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(16).toFloat()
                        setColor(cardColor)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        -1, dp(360),
                    ).apply { bottomMargin = dp(12) }
                    if (iconRes != null) {
                        addView(ImageView(context).apply {
                            setImageResource(iconRes)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            layoutParams = FrameLayout.LayoutParams(
                                dp(56), dp(56), Gravity.CENTER,
                            )
                            importantForAccessibility =
                                View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        })
                    }
                })
                addView(skeletonBox(72))
                addView(skeletonBox(72))
            } else {
                addView(skeletonBox(96))
                addView(skeletonBox(96))
                addView(skeletonBox(96))
                addView(skeletonBox(64))
            }
        } else {
            addView(View(context), LinearLayout.LayoutParams(-1, 0, 1f))
            if (iconRes != null) {
                addView(ImageView(context).apply {
                    setImageResource(iconRes)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams =
                        LinearLayout.LayoutParams(dp(72), dp(72))
                            .apply {
                                gravity = Gravity.CENTER_HORIZONTAL
                            }
                    importantForAccessibility =
                        View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            }
            addView(TextView(context).apply {
                text = label
                textSize = 24f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ink)
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(6))
            })
            addView(TextView(context).apply {
                text = sub
                textSize = 15f
                setTextColor(muted)
                gravity = Gravity.CENTER
            })
            addView(View(context), LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }
}

/**
 * Horizontal pager over one already-built content column. The
 * neighbour column is built lazily on the first horizontal move
 * (building a full screen on every touch-down would tax taps and
 * vertical scrolls), then both columns follow the finger.
 */
internal class SwipePagerLayout(
    context: Context,
    private val currentPage: View,
    private val spec: SwipeSpec,
    bgColor: Int,
    /**
     * Shared 기록/설정 header pinned above [currentPage] (the
     * body). It stays put for 내부 탭 (bodyOnly) neighbours and
     * slides with the body only when crossing to another bottom
     * tab. The pager still covers the header area so a drag
     * starting on the title/tab bar pages like any other.
     */
    private val fixedHeader: View? = null,
    /**
     * Second header tier (보상 시간/용돈 tab row) pinned under
     * [fixedHeader]. It stays put only for a keepSubHeader
     * neighbour (시간 <-> 용돈); leaving 보상 it slides away
     * with the body, and a 보상 preview entering from 문항
     * carries its own row in with the preview body.
     */
    private val subHeader: View? = null,
) : FrameLayout(context) {

    private val touchSlop =
        ViewConfiguration.get(context).scaledTouchSlop
    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private var downX = 0f
    private var downY = 0f
    private var guarded = false
    private var dragging = false
    private var animating = false
    private var previewView: View? = null
    /**
     * Whether the current preview actually slides body-only
     * under the fixed header. Decided when the preview is
     * built: a bodyOnly page still falls back to a whole-page
     * slide when this screen has no fixed header, the preview
     * is a whole page, or a snapshot's recorded header height
     * does not line up with this screen's (Gemini review).
     */
    private var previewBodyOnly = false
    /** Whether the current preview also keeps [subHeader] put. */
    private var previewKeepSubHeader = false
    /** +1 = next page (drag left), -1 = prev page (drag right). */
    private var previewDirection = 0
    /**
     * True after a keepPreviewOnCommit commit: the settled
     * preview stays covering this window until the other
     * activity covers it (window hidden) or the safety timeout
     * fires, then the pager resets behind the cover so returning
     * shows the original page, not the placeholder.
     */
    private var committedAway = false
    private val resetAfterCommit = Runnable { resetCommittedAway() }

    /**
     * True while a preview covers (part of) this page. The
     * location Activity must not snapshot itself then, or the
     * neighbour placeholder that slid in would be stored as
     * the location page's own snapshot.
     */
    val isSwipeInFlight: Boolean
        get() = dragging || animating || committedAway
    private var velocityTracker: VelocityTracker? = null

    init {
        setBackgroundColor(bgColor)
        addView(currentPage, LayoutParams(-1, -1))
        val header = fixedHeader
        if (header != null) {
            addView(
                header,
                LayoutParams(-1, -2, Gravity.TOP),
            )
        }
        val sub = subHeader
        if (sub != null) {
            addView(sub, LayoutParams(-1, -2, Gravity.TOP))
        }
        // Body sits below the header tiers; their heights are
        // only known after measure, so follow layout changes
        // (font scale / rotation, the 보상 auto-save row
        // appearing inside the sub-header) instead of
        // guessing dp.
        val relayout = View.OnLayoutChangeListener {
                _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) {
                layoutHeaderTiers()
            }
        }
        header?.addOnLayoutChangeListener(relayout)
        sub?.addOnLayoutChangeListener(relayout)
    }

    /** Main header height; the sub-header sits below it. */
    private val headerHeight: Int
        get() = fixedHeader?.height ?: 0

    private val subHeaderHeight: Int
        get() = subHeader?.height ?: 0

    /** Where the sliding body starts, below both header tiers. */
    private val bodyTopPx: Int
        get() = headerHeight + subHeaderHeight

    /**
     * Main-header height for snapshot capture, 0 if none.
     * Deliberately excludes the sub-header: a 보상 snapshot
     * previewed from 설정-위치 must keep its 시간/용돈 row in
     * the sliding body part, and a 위치 snapshot previewed
     * from 보상 is clipped at the shared 설정 header only.
     */
    internal val fixedHeaderHeightPx: Int
        get() = headerHeight

    private fun layoutHeaderTiers() {
        subHeader?.let { sub ->
            val params = sub.layoutParams as LayoutParams
            if (params.topMargin != headerHeight) {
                params.topMargin = headerHeight
                sub.layoutParams = params
            }
        }
        val params = currentPage.layoutParams as LayoutParams
        if (params.topMargin != bodyTopPx) {
            params.topMargin = bodyTopPx
            currentPage.layoutParams = params
        }
    }

    /**
     * Main header follows the body only on whole-page slides
     * (bottom-tab crossings and fallbacks); it stays pinned
     * for body-only 내부 탭 slides and rubber-banding. The
     * sub-header stays pinned only between 시간/용돈 보상;
     * leaving 보상 it slides away with the body.
     */
    private fun moveHeader(
        dx: Float,
        bodyOnly: Boolean,
        keepSubHeader: Boolean = false,
    ) {
        fixedHeader?.translationX = if (bodyOnly) 0f else dx
        subHeader?.translationX = if (keepSubHeader) 0f else dx
    }

    private fun pageFor(direction: Int): SwipePage? =
        if (direction > 0) spec.next else spec.prev

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (animating) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragging = false
                guarded = isGuardedStart(event)
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain()
                velocityTracker?.addMovement(event)
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                if (!guarded && !dragging &&
                    SwipeTabsPolicy.isHorizontalDrag(
                        event.x - downX, event.y - downY, touchSlop,
                    )
                ) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (animating) return true
        if (!dragging) return super.onTouchEvent(event)
        velocityTracker?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> setDrag(event.x - downX)
            MotionEvent.ACTION_POINTER_DOWN -> finishDrag(0f, 0f)
            MotionEvent.ACTION_UP -> {
                val tracker = velocityTracker
                tracker?.computeCurrentVelocity(1000)
                finishDrag(
                    event.x - downX,
                    tracker?.xVelocity ?: 0f,
                )
            }
            MotionEvent.ACTION_CANCEL -> finishDrag(0f, 0f)
        }
        return true
    }

    private fun setDrag(dx: Float) {
        if (width <= 0) return
        val direction = when {
            dx < 0f -> 1
            dx > 0f -> -1
            else -> previewDirection
        }
        if (direction == 0) return
        val page = pageFor(direction)
        if (page == null) {
            removePreview()
            moveHeader(0f, bodyOnly = true)
            currentPage.translationX =
                SwipeTabsPolicy.rubberBand(dx, dp(72).toFloat())
            return
        }
        if (previewDirection != direction) {
            removePreview()
            previewDirection = direction
            // Preview build AND attach are both guarded: an
            // attach failure (already-parented view etc.) used
            // to escape the preview() try/catch and crash the
            // drag (문항->보상 100% crash, 2026-12-31). On any
            // failure drop the preview and rubber-band; the
            // underline tab tap still reaches the page.
            previewView = try {
                page.preview()?.also { preview ->
                (preview as? ViewGroup)?.descendantFocusability =
                    ViewGroup.FOCUS_BLOCK_DESCENDANTS
                preview.importantForAccessibility =
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                // 내부 탭: the preview body slides in below the
                // fixed header. That only works when this screen
                // actually split its header out and the preview
                // is a body; otherwise this transition falls
                // back to a whole-page slide (Gemini review: a
                // failed extractFixedHeader on either side must
                // not leave a header-less body sliding).
                var bodyOnly = SwipeTabsPolicy.bodyOnlyEffective(
                    requested = page.bodyOnly,
                    hasFixedHeader = fixedHeader != null,
                    previewWholePage =
                        preview.tag == SWIPE_WHOLE_PAGE_TAG,
                )
                var clipTop: Int? = null
                if (bodyOnly &&
                    preview.tag == SWIPE_SNAPSHOT_TAG
                ) {
                    // A snapshot preview still holds the whole
                    // page; clip its header part away so only
                    // its body shows under the fixed header.
                    // Clip by the snapshot's own recorded header
                    // height, not this screen's: the two windows
                    // can differ (font scale/padding), and a
                    // mismatch falls back to sliding the whole
                    // snapshot instead of cutting its body.
                    val snapshot =
                        preview as? SwipeSnapshots.SnapshotView
                    clipTop = snapshot?.let {
                        SwipeTabsPolicy.snapshotClipTop(
                            snapshotHeaderPx =
                                it.snapshotHeaderHeightPx,
                            snapshotWidthPx = it.snapshotWidthPx,
                            pagerWidthPx = width,
                            currentHeaderPx = headerHeight,
                            tolerancePx = dp(2),
                        )
                    }
                    if (clipTop == null) {
                        bodyOnly = false
                    } else {
                        preview.clipBounds =
                            Rect(0, clipTop ?: 0, width, height)
                    }
                }
                // 시간 <-> 용돈 also keeps the sub-header put,
                // so the preview body starts below both tiers.
                // If this screen could not split its sub-header
                // out, fall back to a whole-page slide instead
                // of sliding a body under a duplicated tab row.
                if (bodyOnly && page.keepSubHeader &&
                    subHeader == null
                ) {
                    bodyOnly = false
                }
                previewBodyOnly = bodyOnly
                previewKeepSubHeader =
                    bodyOnly && page.keepSubHeader
                // Body-only previews stay below the fixed header
                // in both child order and elevation, or they
                // paint over it while sliding (Gemini review).
                // Inserting below the main header also puts the
                // preview below the sub-header, so a 보상 row
                // sliding away reveals the neighbour under it.
                preview.elevation =
                    if (bodyOnly) 0f else dp(2).toFloat()
                val params = if (bodyOnly && clipTop == null) {
                    LayoutParams(-1, -1).apply {
                        topMargin = if (previewKeepSubHeader) {
                            bodyTopPx
                        } else {
                            headerHeight
                        }
                    }
                } else {
                    LayoutParams(-1, -1)
                }
                val header = fixedHeader
                if (bodyOnly && header != null) {
                    addView(preview, indexOfChild(header), params)
                } else {
                    addView(preview, params)
                }
                }
            } catch (e: Throwable) {
                // OOM is not a preview failure to rubber-band
                // through: swallowing it leaves a half-built
                // tree limping on (same rule as
                // renderSwipePreview, Gemini review 2026-12-31).
                if (e is OutOfMemoryError) throw e
                // Throwable, not just Exception: a preview that
                // dies with an Error (stack/memory) on attach
                // must drop to rubber-band, not kill the app
                // (문항->보상 still crashed on device in
                // v0.10.176 with Exception-only guards).
                DiagLog.log(
                    "swipe_fail", code = e.javaClass.simpleName,
                )
                previewBodyOnly = false
                previewKeepSubHeader = false
                null
            }
        }
        val preview = previewView
        if (preview == null) {
            // Preview build failed: rubber-band, tap still works.
            moveHeader(0f, bodyOnly = true)
            currentPage.translationX =
                SwipeTabsPolicy.rubberBand(dx, dp(72).toFloat())
            return
        }
        val clamped = if (direction > 0) {
            dx.coerceIn(-width.toFloat(), 0f)
        } else {
            dx.coerceIn(0f, width.toFloat())
        }
        currentPage.translationX = clamped
        moveHeader(
            clamped, previewBodyOnly, previewKeepSubHeader,
        )
        preview.translationX = clamped + direction * width
    }

    private fun finishDrag(dx: Float, velocityX: Float) {
        dragging = false
        parent?.requestDisallowInterceptTouchEvent(false)
        velocityTracker?.recycle()
        velocityTracker = null
        val direction = when {
            dx < 0f -> 1
            dx > 0f -> -1
            else -> previewDirection
        }
        val page = if (direction == 0) null else pageFor(direction)
        val preview = previewView
        val commit = page != null && preview != null &&
            SwipeTabsPolicy.shouldCommit(
                dx, width, velocityX,
                minFlingDxPx = dp(48).toFloat(),
                minFlingVelocityPxPerSec = dp(900).toFloat(),
                maxCommitDxPx = dp(220).toFloat(),
            )
        if (width <= 0) {
            removePreview()
            moveHeader(0f, bodyOnly = true)
            currentPage.translationX = 0f
            if (commit) {
                try {
                    page?.commit()
                } catch (e: Throwable) {
                    // Stay on the current page rather than crash;
                    // the tab tap still reaches the neighbour.
                    DiagLog.log(
                        "swipe_fail",
                        code = e.javaClass.simpleName,
                    )
                }
            }
            return
        }
        animating = true
        val targetCurrent =
            if (commit) -direction * width.toFloat() else 0f
        val targetPreview =
            if (commit) 0f else direction * width.toFloat()
        preview?.animate()
            ?.translationX(targetPreview)
            ?.setDuration(220L)
            ?.setInterpolator(DecelerateInterpolator())
            ?.start()
        fixedHeader?.animate()
            ?.translationX(
                if (previewBodyOnly) 0f else targetCurrent,
            )
            ?.setDuration(220L)
            ?.setInterpolator(DecelerateInterpolator())
            ?.start()
        subHeader?.animate()
            ?.translationX(
                if (previewKeepSubHeader) 0f else targetCurrent,
            )
            ?.setDuration(220L)
            ?.setInterpolator(DecelerateInterpolator())
            ?.start()
        currentPage.animate()
            .translationX(targetCurrent)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (commit && page?.keepPreviewOnCommit == true) {
                    // Leaving this window: keep the settled
                    // preview covering the screen while the
                    // other activity starts. Removing it here
                    // flashed the old page back for a few
                    // frames (위치 스와이프 깜빡임, 2026-12-29).
                    // animating stays true so touches are
                    // swallowed until the reset.
                    committedAway = true
                    postDelayed(resetAfterCommit, 1500L)
                    try {
                        page.commit()
                    } catch (e: Throwable) {
                        DiagLog.log(
                            "swipe_fail",
                            code = e.javaClass.simpleName,
                        )
                        resetCommittedAway()
                    }
                } else {
                    animating = false
                    removePreview()
                    moveHeader(0f, bodyOnly = true)
                    currentPage.translationX = 0f
                    if (commit) {
                        try {
                            page?.commit()
                        } catch (e: Throwable) {
                            // Draft-capture/commit failure must not
                            // crash the swipe (2026-12-31 문항->보상);
                            // the current page stays usable and the
                            // underline tab tap still works.
                            DiagLog.log(
                                "swipe_fail",
                                code = e.javaClass.simpleName,
                            )
                        }
                    }
                }
            }
            .start()
    }

    private fun resetCommittedAway() {
        if (!committedAway) return
        committedAway = false
        removeCallbacks(resetAfterCommit)
        animating = false
        removePreview()
        moveHeader(0f, bodyOnly = true)
        currentPage.translationX = 0f
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        // The other activity now covers this window: reset
        // behind the cover so coming back shows the original
        // page instead of the placeholder.
        if (visibility != View.VISIBLE) resetCommittedAway()
    }

    private fun removePreview() {
        previewView?.let { removeView(it) }
        previewView = null
        previewDirection = 0
        previewBodyOnly = false
        previewKeepSubHeader = false
    }

    override fun onDetachedFromWindow() {
        currentPage.animate().cancel()
        fixedHeader?.animate()?.cancel()
        subHeader?.animate()?.cancel()
        previewView?.animate()?.cancel()
        // A detach cancels the settle animation without its end
        // action; reset every drag flag/offset here or a reattach
        // would keep swallowing touches (animating) with the page
        // left half-slid (2026-12-29 user report).
        animating = false
        dragging = false
        committedAway = false
        removeCallbacks(resetAfterCommit)
        moveHeader(0f, bodyOnly = true)
        currentPage.translationX = 0f
        removePreview()
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }

    /**
     * True when this touch must not become a page swipe: system
     * back-gesture edges, keyboard up, or the finger landed on a
     * view that owns horizontal drags (map/WebView/canvas/slider/
     * text field/switch/horizontal scroller/tagged card).
     */
    private fun isGuardedStart(event: MotionEvent): Boolean {
        if (event.x < dp(18) || event.x > width - dp(18)) return true
        if (Build.VERSION.SDK_INT >= 30 &&
            rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        ) {
            return true
        }
        // currentPage is the body below any fixed header, so
        // translate into its coordinates; a touch on the header
        // itself (negative y) is never a guarded start.
        return hitGuarded(
            currentPage, event.x, event.y - currentPage.top,
        )
    }

    private fun hitGuarded(view: View, x: Float, y: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (x < 0f || y < 0f || x > view.width || y > view.height) {
            return false
        }
        if (isGuardedView(view)) return true
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                val childX = x - child.left - child.translationX +
                    view.scrollX
                val childY = y - child.top - child.translationY +
                    view.scrollY
                if (hitGuarded(child, childX, childY)) return true
            }
        }
        return false
    }

    private fun isGuardedView(view: View): Boolean {
        if (view.tag == SWIPE_GUARD_TAG) return true
        if (view is WebView || view is HorizontalScrollView ||
            view is SeekBar || view is EditText || view is Switch
        ) {
            return true
        }
        // MapView (Naver) and the 풀이노트 canvas, matched by name
        // so this file stays free of their imports.
        val name = view.javaClass.name
        return name.endsWith(".MapView") ||
            name.endsWith(".SolutionNoteView")
    }
}

/**
 * Scrollable content with the main action pinned at the bottom.
 * [sticky] (문제 영역) stays fixed above the scroll area like an
 * Excel 틀고정 (2026-12-24 user request).
 *
 * Moved here from MainActivity (2026-12-29): MainActivity.kt is
 * at the 512KB push limit, and this is the one place that knows
 * the content column / bottom tab bar split a swipe pager needs.
 * Tab screens set [MainActivity.pendingSwipeKey] right before
 * setContentView; when set (and not a child preview, and not a
 * swipe-preview render), the content column is wrapped in a
 * [SwipePagerLayout] and the bottom tab bar stays fixed below it.
 * Every other screen renders exactly as before.
 *
 * 기록/설정 screens additionally split their shared header
 * (title, 기록 date row, underline tab bar) out of the scroll
 * content: the header is pinned above the body, so an 내부 탭
 * swipe slides only the body and a vertical scroll keeps the
 * tab bar reachable (2026-12-30 user video: 내부 탭 이동인데
 * 전체 페이지가 같이 이동). The split also runs for swipe-preview
 * renders, so a neighbour's body can be lifted out on its own.
 * 보상 설정 splits a second tier (child note, auto-save row,
 * 시간/용돈 tab row) under that header: 시간 <-> 용돈 keeps it
 * fixed too, leaving 보상 slides it away with the body.
 */

/** True for the underline tab bar every 기록/설정 screen builds. */
private fun isUnderlineTabBar(view: View): Boolean {
    if (view !is LinearLayout ||
        view.orientation != LinearLayout.HORIZONTAL ||
        view.childCount < 3
    ) {
        return false
    }
    return (0 until view.childCount).all { index ->
        val tab = view.getChildAt(index)
        tab is LinearLayout &&
            tab.orientation == LinearLayout.VERTICAL &&
            tab.childCount == 2 &&
            tab.getChildAt(0) is TextView
    }
}

/**
 * Lift the header rows (everything up to and including the
 * underline tab bar) out of [content] into a pinned container,
 * or null when the screen has no such tab bar near the top.
 */
private fun MainActivity.extractFixedHeader(
    content: LinearLayout,
    bg: Int,
): View? {
    var tabIndex = -1
    for (index in 0 until minOf(4, content.childCount)) {
        if (isUnderlineTabBar(content.getChildAt(index))) {
            tabIndex = index
            break
        }
    }
    if (tabIndex < 1 || content.childCount <= tabIndex + 1) {
        return null
    }
    val header = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(bg)
        setPadding(
            content.paddingLeft, content.paddingTop,
            content.paddingRight, 0,
        )
        tag = SWIPE_HEADER_TAG
    }
    repeat(tabIndex + 1) {
        val row = content.getChildAt(0)
        content.removeViewAt(0)
        header.addView(row)
    }
    content.setPadding(
        content.paddingLeft, 0,
        content.paddingRight, content.paddingBottom,
    )
    return header
}

/** True for the 보상 시간/용돈 tab row (two Buttons). */
private fun isRewardTabRow(view: View): Boolean {
    if (view !is LinearLayout ||
        view.orientation != LinearLayout.HORIZONTAL ||
        view.childCount != 2
    ) {
        return false
    }
    val first = view.getChildAt(0) as? Button ?: return false
    val second = view.getChildAt(1) as? Button ?: return false
    return first.text.toString().startsWith("시간 보상") &&
        second.text.toString().startsWith("용돈 보상")
}

/**
 * Lift the rows between the 설정 tab bar and the 보상
 * 시간/용돈 tab row (inclusive) out of [content] into a
 * second pinned tier, or null when that row is not near the
 * top. The rows above the tab row (child note, auto-save
 * status, missing-value warning) ride along so their order
 * above the tabs is kept; a status row appearing later grows
 * the tier and the pager re-lays the body below it.
 */
private fun MainActivity.extractSubHeader(
    content: LinearLayout,
    bg: Int,
): View? {
    var tabIndex = -1
    for (index in 0 until minOf(6, content.childCount)) {
        if (isRewardTabRow(content.getChildAt(index))) {
            tabIndex = index
            break
        }
    }
    if (tabIndex < 0 || content.childCount <= tabIndex + 1) {
        return null
    }
    val subHeader = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(bg)
        setPadding(
            content.paddingLeft, 0,
            content.paddingRight, 0,
        )
        tag = SWIPE_SUB_HEADER_TAG
    }
    repeat(tabIndex + 1) {
        val row = content.getChildAt(0)
        content.removeViewAt(0)
        subHeader.addView(row)
    }
    return subHeader
}

internal fun MainActivity.screenWithBottom(
    content: LinearLayout,
    bottom: View?,
    sticky: View? = null,
): LinearLayout {
    val key = pendingSwipeKey
    pendingSwipeKey = null
    // 홈 포함 모든 화면 뒷배경은 선택한 테마 배경.
    val homeBg = MainActivity.COLOR_BG
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(homeBg)
    }
    // 기록/설정: pin the shared header above the sliding body.
    val fixedHeader = if (key != null && sticky == null &&
        SwipeTabsPolicy.hasFixedHeader(key)
    ) {
        extractFixedHeader(content, homeBg)
    } else {
        null
    }
    // 보상: pin the 시간/용돈 tab row as a second tier under
    // the 설정 header, so 시간 <-> 용돈 slides only the
    // reward body below it (2026-12-30 user report).
    val subHeader = if (key != null && fixedHeader != null &&
        SwipeTabsPolicy.isReward(key)
    ) {
        extractSubHeader(content, homeBg)
    } else {
        null
    }
    val column = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(homeBg)
        tag = SWIPE_BODY_TAG
    }
    if (sticky != null) {
        column.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), 0)
            addView(sticky)
        })
    }
    val scroll = ScrollView(this).apply {
        isFillViewport = true
        addView(content)
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
    }
    column.addView(scroll)
    if (bottom != null) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(12))
            setBackgroundColor(homeBg)
            addView(bottom)
        }
        column.addView(bar)
    }
    val spec = if (key != null && !swipePreviewRendering &&
        previewChildId == null
    ) {
        // Body-only 내부 탭 slides need this screen's header
        // split out above; if extractFixedHeader failed, the
        // neighbours preview as whole pages and slide whole
        // instead of losing their header (Gemini review).
        swipeSpecFor(
            key,
            allowBodyOnly = fixedHeader != null,
            hasSubHeader = subHeader != null,
        )
    } else {
        null
    }
    // With a fixed header the pager is also the assembly that
    // pins it above the body, even for a swipe-preview render
    // (empty spec: never attached, so it cannot intercept).
    val pager: View = if (spec != null || fixedHeader != null) {
        SwipePagerLayout(
            this, column, spec ?: SwipeSpec(null, null),
            homeBg, fixedHeader, subHeader,
        )
    } else {
        column
    }
    if (key != null && spec != null &&
        SwipeTabsPolicy.isSnapshotPage(key)
    ) {
        // Keep this page's last-seen snapshot for the location
        // Activity to slide in when swiping out of 위치, and
        // for entering 보상 from 문항 (SwipeSnapshots). Two
        // captures: one once the page
        // settles, one after async lists have had time to
        // land. 설정-공통 is child-independent (untagged);
        // the rest are tagged with the selected child so a
        // snapshot never stands in for another child.
        val tag = if (key == SwipeTabsPolicy.SETTINGS_COMMON) {
            null
        } else {
            selectedChildIdForSwipe()
        }
        if (key == SwipeTabsPolicy.SETTINGS_COMMON ||
            tag != null
        ) {
            // Capture only a settled page for the same child: while
            // a swipe is in flight the content may be mid-change,
            // and if the selected child changed since scheduling the
            // tag is stale. Reschedule briefly instead of dropping
            // the capture outright (2026-12-30 Gemini review).
            fun scheduleCapture(delay: Long, retriesLeft: Int) {
                pager.postDelayed({
                    if (!pager.isAttachedToWindow) {
                        return@postDelayed
                    }
                    if (tag != null &&
                        selectedChildIdForSwipe() != tag
                    ) {
                        return@postDelayed
                    }
                    val inFlight = (pager as? SwipePagerLayout)
                        ?.isSwipeInFlight == true
                    if (inFlight) {
                        if (retriesLeft > 0) {
                            scheduleCapture(700L, retriesLeft - 1)
                        }
                        return@postDelayed
                    }
                    // Whole page incl. any fixed header, so the
                    // location Activity can slide it in as-is.
                    SwipeSnapshots.captureView(key, tag, pager)
                }, delay)
            }
            listOf(700L, 3000L).forEach { delay ->
                scheduleCapture(delay, retriesLeft = 5)
            }
        }
    }
    // Arriving back from the location Activity by swipe: the
    // snapshot that slid in over there covers this page until
    // the real content settles, instead of the page redrawing
    // from blank the moment this window covers the location
    // window (2026-12-29 user report).
    val arrivalBitmap = if (key != null && spec != null &&
        SwipeSnapshots.consumeArrival(key)
    ) {
        SwipeSnapshots.bitmapFor(
            key,
            if (key == SwipeTabsPolicy.SETTINGS_COMMON) {
                null
            } else {
                selectedChildIdForSwipe()
            },
        )
    } else {
        null
    }
    if (arrivalBitmap != null) {
        val frame = FrameLayout(this)
        frame.addView(pager, FrameLayout.LayoutParams(-1, -1))
        val cover = SwipeSnapshots.imageView(this, arrivalBitmap)
        frame.addView(cover, FrameLayout.LayoutParams(-1, -1))
        // No fade-out: fading the snapshot over the real page
        // showed both at once as a doubled, offset ghost
        // (2026-12-30 user video). The snapshot is now drawn
        // top-anchored at natural aspect, so a straight cut
        // to the real page lines up.
        cover.postDelayed({
            (cover.parent as? ViewGroup)?.removeView(cover)
        }, if (key != null &&
            SwipeTabsPolicy.isReward(key)
        ) {
            1200L
        } else {
            700L
        })
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
    } else {
        root.addView(pager, LinearLayout.LayoutParams(-1, 0, 1f))
    }
    bottomNav()?.let { root.addView(it) }
    return root
}

/**
 * Quiz/challenge bottom bar: a fixed "정답 ↓" jump button beside
 * the next/submit button. The 풀이노트 canvas consumes every
 * drag on it (drawing), so once the note fills the scroll
 * viewport there is no surface left to scroll with and the
 * answer input below becomes unreachable (2026-12-24 user
 * report). This button is outside the scroll area, so it is
 * always tappable and scrolls straight to the answer area.
 * (Moved with screenWithBottom, 2026-12-29.)
 */
internal fun MainActivity.quizBottomBar(
    next: View,
    prev: View? = null,
): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    val jump = compactButton("정답 ↓", heightDp = 58) { }
    jump.layoutParams = LinearLayout.LayoutParams(dp(92), dp(58))
        .apply { rightMargin = dp(10) }
    jump.contentDescription = "정답 입력으로 이동"
    jump.setOnClickListener { view -> scrollContentToBottom(view) }
    next.layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f)
    row.addView(jump)
    if (prev != null) {
        prev.layoutParams = LinearLayout.LayoutParams(dp(92), dp(58))
            .apply { rightMargin = dp(10) }
        row.addView(prev)
    }
    row.addView(next)
    return row
}

/** Scrolls the screen's ScrollView (found from [from]) to its end. */
private fun MainActivity.scrollContentToBottom(from: View) {
    var root: View = from
    while (root.parent is View) {
        root = root.parent as View
    }
    fun findScroll(view: View): ScrollView? {
        if (view is ScrollView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findScroll(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }
    val scroll = findScroll(root) ?: return
    scroll.post {
        val content = scroll.getChildAt(0)
        if (content != null) {
            scroll.smoothScrollTo(0, content.height)
        }
    }
}

/**
 * Neighbour pages for the tab screen [key] (see SwipeTabsPolicy
 * for the chains). Commit actions mirror the existing tab taps
 * exactly: bottom-tab crossings go through goTab (draft capture +
 * back-stack reset), 기록/설정 sub-tab moves call the same show*()
 * the underline tabs call, and child tabs call the same show*()
 * the child bottom bar calls.
 */
internal fun MainActivity.swipeSpecFor(
    key: String,
    allowBodyOnly: Boolean = true,
    hasSubHeader: Boolean = false,
): SwipeSpec? {
    val (prevKey, nextKey) = SwipeTabsPolicy.neighbors(key)
    if (prevKey == null && nextKey == null) return null
    return SwipeSpec(
        prev = prevKey?.let {
            swipePageFor(
                it, fromKey = key, allowBodyOnly, hasSubHeader,
            )
        },
        next = nextKey?.let {
            swipePageFor(
                it, fromKey = key, allowBodyOnly, hasSubHeader,
            )
        },
    )
}

private fun MainActivity.selectedChildIdForSwipe(): String? =
    ParentHomeModel.correctedSelection(
        familyAdmin().children.map { it.id },
        prefs().getString(MainActivity.KEY_LAST_SELECTED_CHILD, null),
    )

private fun MainActivity.swipePlaceholder(
    label: String,
    sub: String,
    iconRes: Int? = null,
    tabLabels: List<String>? = null,
    selectedTab: Int = -1,
    skeleton: String? = null,
    headerLabel: String = "설정",
): View = swipePlaceholderPage(
    this, label, sub,
    bg = MainActivity.COLOR_BG,
    ink = MainActivity.COLOR_INK,
    muted = MainActivity.COLOR_MUTED,
    iconRes = iconRes,
    tabLabels = tabLabels,
    selectedTab = selectedTab,
    card = MainActivity.COLOR_CARD,
    headerLabel = headerLabel,
    skeleton = skeleton,
)

/** Real neighbour page, falling back to a placeholder on failure. */
private fun MainActivity.realSwipePage(
    label: String,
    build: () -> Unit,
    commit: () -> Unit,
    bodyOnly: Boolean = false,
    keepSubHeader: Boolean = false,
    includeSubHeader: Boolean = false,
): SwipePage = SwipePage(
    label = label,
    preview = {
        renderSwipePreview(
            build, bodyOnly,
            includeSubHeader = includeSubHeader,
            expectSubHeader = keepSubHeader || includeSubHeader,
        ) ?: swipePlaceholder(
            label, "놓으면 열려요",
            // Body-only placeholder: no header row of its own
            // under the fixed header.
            headerLabel = if (bodyOnly) "" else "설정",
        )
    },
    bodyOnly = bodyOnly,
    keepSubHeader = keepSubHeader,
    commit = commit,
)

private fun MainActivity.swipePageFor(
    key: String,
    fromKey: String,
    allowBodyOnly: Boolean = true,
    hasSubHeader: Boolean = false,
): SwipePage? {
    val selectedChildId = selectedChildIdForSwipe()
    // 기록/설정 내부 탭 이동은 헤더 고정 + 본문만 슬라이드.
    // allowBodyOnly is false when the current screen's header
    // could not be split out: whole-page fallback. 시간 <->
    // 용돈 additionally needs this screen's sub-header split
    // out, or its tab row would slide with the body while
    // the preview body starts below where the row should be.
    val keepSubHeader =
        SwipeTabsPolicy.keepSubHeader(fromKey, key)
    val bodyOnly = allowBodyOnly &&
        SwipeTabsPolicy.sameInnerGroup(fromKey, key) &&
        !(keepSubHeader && !hasSubHeader)
    val includeSubHeader = bodyOnly &&
        SwipeTabsPolicy.previewIncludesSubHeader(fromKey, key)
    fun needChildPage(label: String): SwipePage = SwipePage(
        label = label,
        preview = {
            swipePlaceholder(
                label, "먼저 아이를 추가해 주세요",
                headerLabel = if (bodyOnly) "" else "설정",
            )
        },
        bodyOnly = bodyOnly,
        keepSubHeader = bodyOnly && keepSubHeader,
        commit = {
            Toast.makeText(
                this, "먼저 아이를 추가해 주세요.", Toast.LENGTH_LONG,
            ).show()
            showParentHome()
            addChildAfterRestore()
        },
    )
    return when (key) {
        SwipeTabsPolicy.PARENT_HOME -> {
            // Rendering parent home can request the notification
            // permission; never pop that dialog mid-drag.
            val permissionWouldPop = ParentQuizAlerts.enabled(this) &&
                Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            val commit = {
                backStack.clear()
                showParentHome()
            }
            if (permissionWouldPop) {
                SwipePage(
                    label = "홈",
                    preview = { swipePlaceholder("홈", "놓으면 열려요") },
                    commit = commit,
                )
            } else {
                realSwipePage("홈", { showParentHome() }, commit)
            }
        }
        SwipeTabsPolicy.RECORD_QUIZ,
        SwipeTabsPolicy.RECORD_BONUS,
        SwipeTabsPolicy.RECORD_USAGE,
        SwipeTabsPolicy.RECORD_LOCATION -> {
            val childId = historyChildId.takeIf { it.isNotBlank() }
                ?: selectedChildId
                ?: return needChildPage("기록")
            val filter = when (key) {
                SwipeTabsPolicy.RECORD_BONUS ->
                    RecordFilter.BONUS_PENALTY
                SwipeTabsPolicy.RECORD_USAGE -> RecordFilter.USAGE
                SwipeTabsPolicy.RECORD_LOCATION ->
                    RecordFilter.LOCATION
                else -> RecordFilter.QUIZ
            }
            val label = when (filter) {
                RecordFilter.BONUS_PENALTY -> "보너스·감점"
                RecordFilter.USAGE -> "앱·사용"
                RecordFilter.LOCATION -> "위치"
                else -> "학습·풀이"
            }
            realSwipePage(
                label = label,
                build = {
                    showChildHistory(
                        childId, historyDay, historyShowAll, filter,
                    )
                },
                commit = {
                    if (fromKey == SwipeTabsPolicy.PARENT_HOME) {
                        goTab {
                            showChildHistory(
                                childId, historyDay, historyShowAll,
                                filter,
                            )
                        }
                    } else {
                        showChildHistory(
                            childId, historyDay ?: todayKey(),
                            historyShowAll, filter,
                        )
                    }
                },
                bodyOnly = bodyOnly,
            )
        }
        SwipeTabsPolicy.PARENT_LOCATION -> SwipePage(
            label = "위치",
            preview = {
                // Last-seen location page slides in like every
                // other tab's real preview; the skeleton is
                // only for the first visit (SwipeSnapshots).
                SwipeSnapshots.previewView(
                    this,
                    SwipeTabsPolicy.PARENT_LOCATION,
                    selectedChildId,
                ) ?: swipePlaceholder(
                    "위치", "지도 화면이에요. 놓으면 열려요",
                    iconRes = R.drawable.ic_dapulgo_location_tint,
                    skeleton = "map",
                )
            },
            // Separate activity: keep the placeholder up until
            // it covers this window (no old-page flash).
            keepPreviewOnCommit = true,
            commit = {
                goTab { showParentLocation(selectedChildId, false) }
            },
        )
        SwipeTabsPolicy.SETTINGS_TIME,
        SwipeTabsPolicy.SETTINGS_QUESTIONS,
        SwipeTabsPolicy.SETTINGS_REWARD_TIME,
        SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE,
        SwipeTabsPolicy.SETTINGS_COMMON -> {
            val label = when (key) {
                SwipeTabsPolicy.SETTINGS_TIME -> "시간"
                SwipeTabsPolicy.SETTINGS_QUESTIONS -> "문항"
                SwipeTabsPolicy.SETTINGS_REWARD_TIME -> "시간 보상"
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE -> "용돈 보상"
                else -> "공통"
            }
            if (selectedChildId == null &&
                key != SwipeTabsPolicy.SETTINGS_COMMON
            ) {
                return needChildPage(label)
            }
            val show: () -> Unit = when (key) {
                SwipeTabsPolicy.SETTINGS_TIME ->
                    ({ showChildPolicy(selectedChildId!!) })
                SwipeTabsPolicy.SETTINGS_QUESTIONS ->
                    ({ showParentQuestions(selectedChildId!!) })
                SwipeTabsPolicy.SETTINGS_REWARD_TIME ->
                    ({ showParent(selectedChildId!!, false) })
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE ->
                    ({ showParent(selectedChildId!!, true) })
                else -> ({ showCommonSettings(selectedChildId) })
            }
            if (includeSubHeader) {
                // Entering 보상 from 문항 is the one transition
                // whose preview carried the 시간/용돈 row in on
                // top of a real-rendered 보상 body, and it
                // crashed 100% on device (2026-12-31) even
                // after the preview/commit guards in v0.10.176:
                // the failure sits outside those try/catches
                // (preview measure/layout/draw, or an Error).
                // Slide the last-seen 보상 snapshot in like the
                // location crossings do (skeleton only before
                // the first visit) and render 보상 once, for
                // real, on commit -- no second 보상 tree is
                // ever built or attached mid-drag. The snapshot
                // also covers the arriving page until the real
                // content settles, instead of the blank ~1s
                // redraw after the skeleton (2026-12-31 user
                // report: 보상 탭만 항상 새로 리프래시).
                SwipePage(
                    label = label,
                    preview = {
                        SwipeSnapshots.previewView(
                            this, key, selectedChildId,
                        ) ?: swipePlaceholder(
                            label, "놓으면 열려요",
                            skeleton = "list",
                            headerLabel = "",
                        )
                    },
                    bodyOnly = bodyOnly,
                    commit = {
                        captureRewardDraft()
                        policyDraftCapture?.invoke()
                        if (SwipeSnapshots.bitmapFor(
                                key, selectedChildId,
                            ) != null
                        ) {
                            SwipeSnapshots.arrivalKey = key
                        }
                        show()
                    },
                )
            } else {
                realSwipePage(
                    label = label,
                    build = show,
                    commit = {
                        // Same draft capture as the 설정
                        // underline tabs.
                        captureRewardDraft()
                        policyDraftCapture?.invoke()
                        show()
                    },
                    bodyOnly = bodyOnly,
                    keepSubHeader = bodyOnly && keepSubHeader,
                    includeSubHeader = includeSubHeader,
                )
            }
        }
        SwipeTabsPolicy.SETTINGS_LOCATION -> SwipePage(
            label = "위치",
            preview = {
                SwipeSnapshots.previewView(
                    this,
                    SwipeTabsPolicy.SETTINGS_LOCATION,
                    selectedChildId,
                ) ?: swipePlaceholder(
                    // Body-only skeleton: the 설정 header/tab
                    // bar above stays fixed while this slides.
                    "위치", "위치 설정이에요. 놓으면 열려요",
                    iconRes = R.drawable.ic_dapulgo_location_tint,
                    skeleton = "list",
                    headerLabel = if (bodyOnly) "" else "설정",
                )
            },
            keepPreviewOnCommit = true,
            bodyOnly = bodyOnly,
            commit = {
                captureRewardDraft()
                policyDraftCapture?.invoke()
                showParentLocation(selectedChildId, true)
            },
        )
        SwipeTabsPolicy.CHILD_HOME -> SwipePage(
            // Rendering child home meters time, syncs and can
            // request permissions: placeholder only.
            label = "홈",
            preview = {
                swipePlaceholder(
                    "홈", "놓으면 열려요",
                    iconRes = R.drawable.mascot_default,
                )
            },
            commit = { showChildHome() },
        )
        SwipeTabsPolicy.CHILD_GUIDE -> {
            if (questions.isEmpty()) {
                null
            } else {
                realSwipePage(
                    "문제풀기",
                    { showRewardGuide() },
                    { showRewardGuide() },
                )
            }
        }
        SwipeTabsPolicy.CHILD_LEARN -> realSwipePage(
            "공부하기", { showStudyTab() }, { showStudyTab() },
        )
        SwipeTabsPolicy.CHILD_HISTORY -> realSwipePage(
            "기록",
            { showChildStudyHistory() },
            { showChildStudyHistory() },
        )
        SwipeTabsPolicy.CHILD_SETTINGS -> realSwipePage(
            "설정",
            { showChildSettings() },
            { showChildSettings() },
        )
        else -> null
    }
}

/**
 * Render the neighbour screen through its real show*() function
 * and lift out its content column, restoring every piece of
 * navigation/draft state the render touched. The neighbour root
 * is captured in setContentView and never attached to the
 * window: attaching it would detach the current screen (this
 * pager) mid-drag, which cancels the in-flight touch target so
 * ACTION_MOVE/UP stop arriving and the page freezes half-slid
 * (2026-12-29 user report). The current screen therefore stays
 * attached and untouched for the whole peek.
 *
 * Guards that make a peek side-effect free (all keyed on
 * [MainActivity.swipePreviewRendering]):
 *  - setContentView captures the root; it does not attach it,
 *    stop home ticks, or stop the pairing watch.
 *  - audit(), autoSyncNow() and stopSpeaking() are no-ops.
 *  - 설정 draft auto-save-on-entry does not fire.
 *  - parent-home alert-service starts / notification cancel skip.
 * Draft state is captured before the render (so a 보상<->문항
 * preview sees the current edits) and restored afterwards with
 * the capture closures re-armed, so cancelling the swipe leaves
 * the current screen's unsaved edits exactly as they were. A
 * 기록-위치 preview that registers the place-event listener has
 * that listener removed again on restore.
 *
 * Returns null when the neighbour did not render a new root
 * (redirect/early return); the caller shows a placeholder.
 */
internal fun MainActivity.renderSwipePreview(
    build: () -> Unit,
    bodyOnly: Boolean = false,
    includeSubHeader: Boolean = false,
    expectSubHeader: Boolean = false,
): View? {
    val content = findViewById<ViewGroup>(android.R.id.content)
        ?: return null
    val currentRoot = content.getChildAt(0) ?: return null

    val savedScreen = screen
    val savedNavTab = navTab
    val savedOnHome = onHome
    val savedBackStack = backStack.toList()
    val savedPreviewChildId = previewChildId
    val savedActiveChildId = activeChildId
    val savedParentSession = parentSessionOnChildDevice
    val savedHistoryChildId = historyChildId
    val savedHistoryDay = historyDay
    val savedHistoryShowAll = historyShowAll
    val savedHistoryFilter = historyFilter
    val savedExpandedUnits = expandedStudyUnits.toSet()
    val savedStudyUnitsTouched = studyUnitsTouched
    val savedLessonId = currentLessonId
    val savedLessonWebView = lessonWebView
    val savedCardSlideFrom = cardSlideFrom
    val savedPolicyDraftChildId = policyDraftChildId
    val savedPolicyDraftWeekday = policyDraftWeekday
    val savedPolicyDraftCarry = policyDraftCarryEnabled
    val savedPolicyDraftRatio = policyDraftRatio
    val savedPolicyDraftMinScore = policyDraftMinScore
    val savedPolicyDraftCapture = policyDraftCapture
    val savedRewardDraftChildId = rewardDraftChildId
    val savedRewardDraftValues = rewardDraftValues
    val savedRewardDraftCapture = rewardDraftCapture
    val savedPlaceEvents = historyPlaceEvents
    val savedPlaceListener = historyPlaceListener
    val savedPlaceChildId = historyPlaceChildId

    // Let the neighbour preview see the current screen's edits.
    captureRewardDraft()
    policyDraftCapture?.invoke()

    var column: View? = null
    swipePreviewRendering = true
    swipeCapturingRoot = true
    swipeCapturedRoot = null
    try {
        build()
        val neighbourRoot = swipeCapturedRoot
        if (neighbourRoot != null && neighbourRoot !== currentRoot) {
            column = if (neighbourRoot is ViewGroup &&
                neighbourRoot.childCount > 0
            ) {
                // screenWithBottom root: [content column, bottom
                // tab bar?]. The tab bar stays with the real
                // screen, so only the column slides.
                val first = neighbourRoot.getChildAt(0)
                neighbourRoot.removeView(first)
                if (bodyOnly && first is ViewGroup) {
                    // 기록/설정 내부 탭: lift only the body out
                    // of the neighbour pager; its header copy is
                    // discarded because the real header stays
                    // fixed above the sliding body. That needs
                    // the neighbour to have split its header out
                    // too: without a header child, its header
                    // rows are still inside the body column, so
                    // tag the whole page and let the pager fall
                    // back to a whole-page slide (Gemini review).
                    var body: View? = null
                    var subHeader: View? = null
                    var hasHeader = false
                    for (index in 0 until first.childCount) {
                        val child = first.getChildAt(index)
                        if (child.tag == SWIPE_BODY_TAG) {
                            body = child
                        }
                        if (child.tag == SWIPE_HEADER_TAG) {
                            hasHeader = true
                        }
                        if (child.tag == SWIPE_SUB_HEADER_TAG) {
                            subHeader = child
                        }
                    }
                    // A 보상 neighbour must have split its
                    // 시간/용돈 row out too: without it the row
                    // is still inside the body and would slide
                    // under (시간 <-> 용돈) or duplicate (entering
                    // 보상) the fixed row, so fall back whole.
                    if (body != null && hasHeader &&
                        (!expectSubHeader || subHeader != null)
                    ) {
                        first.removeView(body)
                        val bodyView: View = body
                        val sub = subHeader
                        if (includeSubHeader && sub != null) {
                            // Entering 보상 from 문항: the tab
                            // row slides in on top of the body
                            // instead of popping in on commit.
                            first.removeView(sub)
                            // Defensive: a still-parented child
                            // would throw on addView below and
                            // crash the drag; detach explicitly.
                            (sub.parent as? ViewGroup)
                                ?.removeView(sub)
                            (bodyView.parent as? ViewGroup)
                                ?.removeView(bodyView)
                            LinearLayout(this).apply {
                                orientation =
                                    LinearLayout.VERTICAL
                                setBackgroundColor(
                                    MainActivity.COLOR_BG,
                                )
                                addView(
                                    sub,
                                    LinearLayout.LayoutParams(
                                        -1, -2,
                                    ),
                                )
                                bodyView.layoutParams =
                                    LinearLayout.LayoutParams(
                                        -1, 0, 1f,
                                    )
                                addView(bodyView)
                            }
                        } else {
                            bodyView
                        }
                    } else {
                        first.tag = SWIPE_WHOLE_PAGE_TAG
                        first
                    }
                } else {
                    if (bodyOnly) {
                        first.tag = SWIPE_WHOLE_PAGE_TAG
                    }
                    first
                }
            } else {
                neighbourRoot
            }
        }
    } catch (e: Throwable) {
        if (e is OutOfMemoryError) throw e
        column = null
    } finally {
        swipeCapturingRoot = false
        swipeCapturedRoot = null
        swipePreviewRendering = false
    }

    screen = savedScreen
    navTab = savedNavTab
    onHome = savedOnHome
    backStack.clear()
    backStack.addAll(savedBackStack)
    previewChildId = savedPreviewChildId
    activeChildId = savedActiveChildId
    parentSessionOnChildDevice = savedParentSession
    historyChildId = savedHistoryChildId
    historyDay = savedHistoryDay
    historyShowAll = savedHistoryShowAll
    historyFilter = savedHistoryFilter
    expandedStudyUnits.clear()
    expandedStudyUnits.addAll(savedExpandedUnits)
    studyUnitsTouched = savedStudyUnitsTouched
    currentLessonId = savedLessonId
    lessonWebView = savedLessonWebView
    cardSlideFrom = savedCardSlideFrom
    policyDraftChildId = savedPolicyDraftChildId
    policyDraftWeekday = savedPolicyDraftWeekday
    policyDraftCarryEnabled = savedPolicyDraftCarry
    policyDraftRatio = savedPolicyDraftRatio
    policyDraftMinScore = savedPolicyDraftMinScore
    policyDraftCapture = savedPolicyDraftCapture
    rewardDraftChildId = savedRewardDraftChildId
    rewardDraftValues = savedRewardDraftValues
    rewardDraftCapture = savedRewardDraftCapture
    if (historyPlaceListener !== savedPlaceListener) {
        historyPlaceListener?.remove()
    }
    historyPlaceEvents = savedPlaceEvents
    historyPlaceListener = savedPlaceListener
    historyPlaceChildId = savedPlaceChildId
    pendingSwipeKey = null
    // The neighbour render may have switched theme tokens to its
    // role; put the current screen's theme back.
    applyThemeForScreen()
    return column
}
