package com.kimsh5725.studyreward.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.kimsh5725.studyreward.domain.FamilyAdminState
import com.kimsh5725.studyreward.ui.applySystemBarInsets

/**
 * W01 config (2026-12-24 user request): choose which child this
 * child-widget instance shows. Stored per appWidgetId and
 * reconfigurable from the launcher (widget_child_info). Picking
 * "지금 쓰는 아이" clears the pin and follows the active profile.
 */
class ChildWidgetConfigActivity : Activity() {

    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySystemBarInsets()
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
        val existing = pinnedChildId(this, widgetId)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        layout.addView(TextView(this).apply {
            text = "자녀용 위젯"
            textSize = 24f
        })
        layout.addView(TextView(this).apply {
            text = "이 위젯에 보여줄 아이를 골라 주세요. " +
                "아이 이름과 남은 시간이 홈 화면에 보여요."
            textSize = 15f
            setPadding(0, 16, 0, 24)
        })
        val group = RadioGroup(this)
        var selectedId = -1
        val follow = RadioButton(this).apply {
            id = View.generateViewId()
            text = "지금 쓰는 아이 (프로필 따라가기)"
            textSize = 18f
            tag = ""
        }
        if (existing == null) selectedId = follow.id
        group.addView(follow)
        for (child in family.children) {
            val radio = RadioButton(this).apply {
                id = View.generateViewId()
                text = "${child.name} · ${child.gradeLabel}"
                textSize = 18f
                tag = child.id
            }
            if (child.id == existing) selectedId = radio.id
            group.addView(radio)
        }
        if (selectedId >= 0) group.check(selectedId)
        layout.addView(group)
        layout.addView(Button(this).apply {
            text = "저장"
            setOnClickListener {
                val picked = group.findViewById<RadioButton>(
                    group.checkedRadioButtonId,
                )?.tag as? String
                if (picked == null) {
                    Toast.makeText(
                        this@ChildWidgetConfigActivity,
                        "아이를 골라 주세요.",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    save(picked.ifBlank { null })
                }
            }
        })
        setContentView(ScrollView(this).apply { addView(layout) })
    }

    private fun save(childId: String?) {
        val editor = getSharedPreferences(PREFS, MODE_PRIVATE).edit()
        if (childId == null) editor.remove(key(widgetId))
        else editor.putString(key(widgetId), childId)
        editor.apply()
        WidgetUpdater.refreshAll(this)
        setResult(
            RESULT_OK,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId),
        )
        finish()
    }

    companion object {
        private const val PREFS = "widget_child_config"
        private fun key(widgetId: Int) = "widget_child_pinned_$widgetId"

        /** Null = follow the active profile. */
        fun pinnedChildId(context: Context, widgetId: Int): String? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(key(widgetId), null)

        fun clearPinned(context: Context, widgetId: Int) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(key(widgetId)).apply()
        }
    }
}
