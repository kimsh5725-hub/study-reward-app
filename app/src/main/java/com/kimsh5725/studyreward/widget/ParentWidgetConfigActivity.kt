package com.kimsh5725.studyreward.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.kimsh5725.studyreward.domain.FamilyAdminState

/**
 * W02 config: pick "all children" (4x2) or pin this widget instance
 * to one child (2x2). The choice is stored per appWidgetId. Also the
 * one-line privacy note: names and remaining time show on the home
 * screen, so only add this widget where that is acceptable.
 */
class ParentWidgetConfigActivity : Activity() {

    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        widgetId = intent.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val family = FamilyAdminState.deserialize(
            getSharedPreferences("parent_settings", MODE_PRIVATE)
                .getString("family_admin_v1", null),
        )
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        layout.addView(TextView(this).apply {
            text = "부모용 위젯"
            textSize = 24f
        })
        layout.addView(TextView(this).apply {
            text = "자녀 이름과 남은 시간이 홈 화면에 보여요. " +
                "보여도 되는 기기에만 추가해 주세요."
            textSize = 15f
            setPadding(0, 16, 0, 24)
        })
        layout.addView(Button(this).apply {
            text = "모든 자녀 한 줄씩 보기"
            setOnClickListener { choose(null) }
        })
        for (child in family.children) {
            layout.addView(Button(this).apply {
                text = "${child.name} 전용으로 보기"
                setOnClickListener { choose(child.id) }
            })
        }
        setContentView(layout)
    }

    private fun choose(childId: String?) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (childId == null) {
            prefs.edit().remove(key(widgetId)).apply()
        } else {
            prefs.edit().putString(key(widgetId), childId).apply()
        }
        WidgetUpdater.refreshAll(this)
        setResult(
            RESULT_OK,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId),
        )
        finish()
    }

    companion object {
        private const val PREFS = "widget_parent_config"
        private fun key(widgetId: Int) = "widget_parent_child_$widgetId"

        fun pinnedChildId(context: Context, widgetId: Int): String? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(key(widgetId), null)

        fun clearPinned(context: Context, widgetId: Int) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(key(widgetId)).apply()
        }
    }
}
