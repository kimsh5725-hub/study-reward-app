package com.kimsh5725.studyreward.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.kimsh5725.studyreward.R
import com.kimsh5725.studyreward.domain.Heartbeat
import com.kimsh5725.studyreward.domain.HeartbeatConfig
import com.kimsh5725.studyreward.domain.ParentHomeModel
import com.kimsh5725.studyreward.domain.StudyHistory
import com.kimsh5725.studyreward.domain.TimePools
import com.kimsh5725.studyreward.domain.WidgetSnapshot
import com.kimsh5725.studyreward.guard.GuardState
import com.kimsh5725.studyreward.guard.UsageMeter
import com.kimsh5725.studyreward.sync.FamilyAuth
import com.kimsh5725.studyreward.sync.FirebaseSync
import com.kimsh5725.studyreward.domain.SyncPlan
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * W02 parent home widget: one row per child (remaining, today's
 * credit, heartbeat), row tap opens that child's P02 card behind the
 * parent PIN gate. Grants/approvals never execute inside the widget.
 * The 2x2 variant is pinned to one child by the config activity.
 * Home-screen only; names/remaining are visible on the launcher by
 * design (the config screen says so).
 */
class ParentWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
    ) {
        val snap = UsageMeter.snapshot(context)
        val interval = GuardState.heartbeatIntervalMinutes(context)
        val last = GuardState.lastHeartbeatAt(context)
        val status = Heartbeat.status(
            HeartbeatConfig(interval),
            if (last > 0) last else null,
            System.currentTimeMillis(),
        )
        val lastLabel = if (last > 0) {
            SimpleDateFormat("HH:mm", Locale.KOREAN).format(Date(last))
        } else {
            "기록 없음"
        }
        val anomalies = ParentHomeModel.anomalyCount(
            GuardState.events(context),
            System.currentTimeMillis() - 24 * 60 * 60 * 1000L,
        )
        val pendingHistory = StudyHistory.deserialize(
            context.getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
                .getString("study_history_v1", null),
        )
        val pendingDeviceId = FamilyAuth.pairedDeviceId(context)
            ?: GuardState.activeDeviceId(context) ?: "widget"
        val pendingSync = SyncPlan.pendingCount(
            ledger = snap.ledger,
            wallet = snap.wallet,
            lockEvents = GuardState.events(context),
            syncedIds = FirebaseSync.syncedIds(context),
            deviceId = pendingDeviceId,
            history = pendingHistory,
            includeSettleEntries =
                FamilyAuth.pairedDeviceId(context) != null,
        )
        val heartbeatDotColor = when (status.name) {
            "NORMAL" -> 0xFF34D399.toInt()
            "DELAYED" -> 0xFFFBBF24.toInt()
            else -> 0xFFF87171.toInt()
        }
        val rowIds = listOf(
            Triple(
                R.id.widget_parent_row1,
                R.id.widget_parent_row1_text,
                R.id.widget_parent_row1_dot,
            ),
            Triple(
                R.id.widget_parent_row2,
                R.id.widget_parent_row2_text,
                R.id.widget_parent_row2_dot,
            ),
            Triple(
                R.id.widget_parent_row3,
                R.id.widget_parent_row3_text,
                R.id.widget_parent_row3_dot,
            ),
        )
        for (id in ids) {
            val pinned = ParentWidgetConfigActivity.pinnedChildId(context, id)
            val selected = ParentWidgetConfigActivity
                .selectedChildIds(context, id)
            val state = WidgetSnapshot.parentWidget(
                family = snap.family,
                wallet = snap.wallet,
                ledger = snap.ledger,
                dayKey = snap.dayKey,
                pendingCount = anomalies + pendingSync,
                heartbeatStatus = status,
                lastHeartbeatLabel = lastLabel,
                onlyChildId = pinned,
                selectedChildIds = selected,
            )
            val views = RemoteViews(context.packageName, R.layout.widget_parent)
            if (state.unverifiableLabel != null) {
                views.setViewVisibility(R.id.widget_parent_unverifiable, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_parent_unverifiable, state.unverifiableLabel,
                )
            } else {
                views.setViewVisibility(R.id.widget_parent_unverifiable, View.GONE)
            }
            rowIds.forEachIndexed { index, (rowId, textId, dotId) ->
                val row = state.rows.getOrNull(index)
                if (row == null) {
                    views.setViewVisibility(rowId, View.GONE)
                } else {
                    views.setViewVisibility(rowId, View.VISIBLE)
                    // Adaptive by shown-child count: 1명 gets the
                    // roomy line with today's questions, 2명 the
                    // standard line, 3명 the compact line.
                    val line = when (state.rows.size) {
                        1 -> "● ${row.name} · 남은 시간 " +
                            "${TimePools.format(row.remainingSec)} · " +
                            "오늘 +${row.creditedTodayMinutes}분 · " +
                            "${row.todayQuestions}문제"
                        2 -> "● ${row.name} · " +
                            "${TimePools.format(row.remainingSec)} · " +
                            "오늘 +${row.creditedTodayMinutes}분"
                        else -> "● ${row.name} · " +
                            "${TimePools.format(row.remainingSec)} · " +
                            "+${row.creditedTodayMinutes}분"
                    }
                    views.setTextViewText(
                        textId,
                        SpannableString(line).apply {
                            setSpan(
                                ForegroundColorSpan(childColor(row.colorName)),
                                0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        },
                    )
                    views.setTextViewTextSize(
                        textId, TypedValue.COMPLEX_UNIT_SP,
                        when (state.rows.size) {
                            1 -> 19f
                            2 -> 16f
                            else -> 14f
                        },
                    )
                    views.setTextColor(dotId, heartbeatDotColor)
                    views.setOnClickPendingIntent(
                        rowId,
                        WidgetUpdater.openParentChildIntent(context, row.childId),
                    )
                }
            }
            if (state.overflowCount > 0) {
                views.setViewVisibility(R.id.widget_parent_overflow, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_parent_overflow, "+${state.overflowCount}명 더 있어요",
                )
                views.setOnClickPendingIntent(
                    R.id.widget_parent_overflow,
                    WidgetUpdater.openParentChildIntent(context, null),
                )
            } else {
                views.setViewVisibility(R.id.widget_parent_overflow, View.GONE)
            }
            views.setViewVisibility(R.id.widget_parent_pending, View.VISIBLE)
            if (state.pendingCount > 0) {
                views.setInt(
                    R.id.widget_parent_pending, "setBackgroundResource",
                    R.drawable.widget_chip_coral_background,
                )
                views.setTextColor(R.id.widget_parent_pending, 0xFFFFFFFF.toInt())
                views.setTextViewText(
                    R.id.widget_parent_pending, "확인할 일 ${state.pendingCount}건",
                )
            } else {
                views.setInt(
                    R.id.widget_parent_pending, "setBackgroundResource",
                    R.drawable.widget_chip_mint_background,
                )
                views.setTextColor(R.id.widget_parent_pending, 0xFF065F46.toInt())
                views.setTextViewText(R.id.widget_parent_pending, "모두 완료")
            }
            views.setOnClickPendingIntent(
                R.id.widget_parent_pending,
                WidgetUpdater.openParentChildIntent(context, null),
            )
            views.setOnClickPendingIntent(
                R.id.widget_parent_root,
                WidgetUpdater.openParentChildIntent(
                    context,
                    state.rows.singleOrNull()?.childId ?: pinned,
                ),
            )
            manager.updateAppWidget(id, views)
        }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        for (id in ids) ParentWidgetConfigActivity.clearPinned(context, id)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        newOptions: Bundle,
    ) {
        onUpdate(context, manager, intArrayOf(id))
    }

    private fun childColor(colorName: String): Int = when (colorName) {
        "mint" -> 0xFF2FBFA5.toInt()
        "sky" -> 0xFF38BDF8.toInt()
        "butter" -> 0xFFF59E0B.toInt()
        "lavender" -> 0xFFA78BFA.toInt()
        "rose" -> 0xFFF472B6.toInt()
        else -> 0xFFFF7A59.toInt() // coral
    }
}