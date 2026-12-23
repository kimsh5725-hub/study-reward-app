package com.kimsh5725.studyreward.ui

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.WindowInsets

/**
 * targetSdk 35 enforces edge-to-edge on Android 15+, so without this
 * the top title draws under the status bar (reported 2026-12-23:
 * "위에 글씨도 상단바랑 겹쳐보이는데"). Pad the content frame by the
 * system-bar insets; the frame survives setContentView swaps, so one
 * call in onCreate covers every screen of the activity.
 */
fun Activity.applySystemBarInsets() {
    val content = findViewById<View>(android.R.id.content) ?: return
    content.setOnApplyWindowInsetsListener { view, insets ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        } else {
            @Suppress("DEPRECATION")
            view.setPadding(
                insets.systemWindowInsetLeft,
                insets.systemWindowInsetTop,
                insets.systemWindowInsetRight,
                insets.systemWindowInsetBottom,
            )
        }
        insets
    }
    content.requestApplyInsets()
}
