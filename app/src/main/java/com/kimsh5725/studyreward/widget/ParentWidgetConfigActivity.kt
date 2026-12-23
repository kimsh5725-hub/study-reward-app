package com.kimsh5725.studyreward.widget

import android.app.Activity
import com.kimsh5725.studyreward.ui.applySystemBarInsets
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.kimsh5725.studyreward.domain.FamilyAdminState

/**
 * W02 config: choose which children this widget instance shows, at
 * most [MAX_CHILDREN] (a 4-5 child family cannot fit one widget).
 * Stored per appWidgetId; reconfigurable from the launcher
 * (widget_parent_info). Also the one-line privacy note: names and
 * remaining time show on the home screen, so only add this widget
 * where that is acceptable.
 */
class ParentWidgetConfigActivity : Activity() {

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
        val existing = selectedChildIds(this, widgetId)
            ?: pinnedChildId(this, widgetId)?.let { listOf(it) }
            ?: family.children.take(MAX_CHILDREN).map { it.id }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        layout.addView(TextView(this).apply {
            text = "부모용 위젯"
            textSize = 24f
        })
        layout.addView(TextView(this).apply {
            text = "위젯에 보여줄 자녀를 최대 ${MAX_CHILDREN}명까지 골라 주세요. " +
                "자녀 이름과 남은 시간이 홈 화면에 보여요. " +
                "보여도 되는 기기에만 추가해 주세요."
            textSize = 15f
            setPadding(0, 16, 0, 24)
        })
        val boxes = family.children.map { child ->
            CheckBox(this).apply {
                text = "${child.name} · ${child.gradeLabel}"
                textSize = 18f
                isChecked = child.id in existing
                tag = child.id
                setOnCheckedChangeListener { box, checked ->
                    val count = layoutChildBoxes(layout).count { it.isChecked }
                    if (checked && count > MAX_CHILDREN) {
                        box.isChecked = false
                        Toast.makeText(
                            this@ParentWidgetConfigActivity,
                            "최대 ${MAX_CHILDREN}명까지만 보여줄 수 있어요.",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
        }
        boxes.forEach { layout.addView(it) }
        layout.addView(Button(this).apply {
            text = "저장"
            setOnClickListener {
                val picked = boxes.filter { it.isChecked }
                    .map { it.tag as String }
                if (picked.isEmpty()) {
                    Toast.makeText(
                        this@ParentWidgetConfigActivity,
                        "자녀를 한 명 이상 골라 주세요.",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    save(picked)
                }
            }
        })
        setContentView(ScrollView(this).apply { addView(layout) })
    }

    private fun layoutChildBoxes(layout: LinearLayout): List<CheckBox> =
        (0 until layout.childCount).mapNotNull {
            layout.getChildAt(it) as? CheckBox
        }

    private fun save(childIds: List<String>) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(selectionKey(widgetId), childIds.joinToString(","))
            .remove(key(widgetId))
            .apply()
        WidgetUpdater.refreshAll(this)
        setResult(
            RESULT_OK,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId),
        )
        finish()
    }

    companion object {
        const val MAX_CHILDREN = 3
        private const val PREFS = "widget_parent_config"
        private fun key(widgetId: Int) = "widget_parent_child_$widgetId"
        private fun selectionKey(widgetId: Int) =
            "widget_parent_children_$widgetId"

        /** Null = never configured (legacy pin / all-children default). */
        fun selectedChildIds(context: Context, widgetId: Int): List<String>? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(selectionKey(widgetId), null)
                ?.split(",")?.filter { it.isNotBlank() }
                ?.takeIf { it.isNotEmpty() }

        fun pinnedChildId(context: Context, widgetId: Int): String? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(key(widgetId), null)

        fun clearPinned(context: Context, widgetId: Int) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(key(widgetId))
                .remove(selectionKey(widgetId)).apply()
        }
    }
}
