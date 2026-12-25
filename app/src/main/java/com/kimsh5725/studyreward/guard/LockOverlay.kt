package com.kimsh5725.studyreward.guard

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.kimsh5725.studyreward.MainActivity
import com.kimsh5725.studyreward.domain.LockRule

/**
 * Full-screen blocking layer owned by the accessibility service (#2 P0-2,
 * full review 2026-12-24).
 *
 * A single `startActivity(LockActivity)` can be delayed, dropped, or
 * ignored while the home button is tapped repeatedly (Android 10+
 * background-activity-start limits). This overlay sits above every app
 * through `TYPE_ACCESSIBILITY_OVERLAY` (no SYSTEM_ALERT_WINDOW needed)
 * for as long as a restricted app or the launcher is actually in front
 * while locked, so that app can never be interacted with even when the
 * activity launch is blocked. It is removed as soon as our own package
 * or an allowed app is in front (including LockActivity itself).
 */
class LockOverlay(private val service: AccessibilityService) {

    private val windowManager: WindowManager? =
        service.getSystemService(WindowManager::class.java)
    private var root: View? = null
    private var titleView: TextView? = null
    private var subtitleView: TextView? = null
    private var shownReason: String? = null

    val isShowing: Boolean get() = root != null

    private fun applyReason(reason: String?) {
        val noProfile = reason == LockRule.REASON_NO_PROFILE
        titleView?.text = if (noProfile) "기기 연결을 확인해 주세요" else "시간을 다 썼어요"
        subtitleView?.text = if (noProfile) {
            "부모님께서 기기 연결을 다시 확인해 주셔야 해요."
        } else {
            "문제를 풀면 시간을 더 얻을 수 있어요."
        }
        shownReason = reason
    }

    fun show(reason: String?) {
        if (root != null) {
            // Already covering the screen: refresh the wording when the
            // lock reason changed (time 0 ↔ no-profile, review memo #2).
            if (reason != shownReason) applyReason(reason)
            return
        }
        val manager = windowManager ?: return
        val density = service.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val layout = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#FFF6EB"))
            isClickable = true
            // Swallow every touch on the covered app's area.
            setOnClickListener { }
            setPadding(dp(28), dp(40), dp(28), dp(40))
        }
        val title = TextView(service).apply {
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#1F2937"))
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(service).apply {
            textSize = 16f
            setTextColor(Color.parseColor("#6B7280"))
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(28))
        }
        titleView = title
        subtitleView = subtitle
        applyReason(reason)
        layout.addView(title)
        layout.addView(subtitle)
        layout.addView(Button(service).apply {
            text = "문제 풀어 시간 얻기"
            textSize = 19f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            stateListAnimator = null
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(30).toFloat()
                setColor(Color.parseColor("#FF7A59"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(58),
            )
            setOnClickListener {
                hide()
                runCatching {
                    service.startActivity(
                        Intent(service, MainActivity::class.java)
                            .setAction(
                                com.kimsh5725.studyreward.widget.WidgetUpdater.ACTION_OPEN_QUIZ,
                            )
                            .addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_CLEAR_TOP,
                            ),
                    )
                }
            }
        })

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.CENTER
        }
        try {
            manager.addView(layout, params)
            root = layout
        } catch (_: Exception) {
            // Overlay token unavailable (service shutting down): the
            // Activity re-launch path still runs.
            root = null
        }
    }

    fun hide() {
        val view = root ?: return
        root = null
        titleView = null
        subtitleView = null
        shownReason = null
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
            // Already detached.
        }
    }
}
