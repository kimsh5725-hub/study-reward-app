package com.kimsh5725.studyreward.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.kimsh5725.studyreward.R
import com.kimsh5725.studyreward.domain.TimePools
import com.kimsh5725.studyreward.domain.WidgetSnapshot
import com.kimsh5725.studyreward.guard.GuardState
import com.kimsh5725.studyreward.guard.UsageMeter

/**
 * W01 child home widget: mascot face (calm / hurry at 10분 이하),
 * remaining personal time, thin gauge, 오늘 n/m, one 문제 풀기 button.
 * On a shared device personal time is hidden and the tap goes to
 * profile select. No 0-minute state: C05 lock covers the launcher.
 * Reading through UsageMeter.snapshot also runs 06:00 settlement.
 */
class ChildWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
    ) {
        val snap = UsageMeter.snapshot(context)
        val activeChildId = GuardState.activeChildId(context)
        val activeDeviceId = GuardState.activeDeviceId(context)
        val shared = snap.family.devices.any {
            !it.revoked && it.isShared &&
                (it.id == activeDeviceId || activeChildId in it.childIds)
        }
        for (id in ids) {
            // Per-widget child pin (config screen) wins over the
            // active profile; an explicit pin also shows on shared
            // devices because a parent chose that child for it.
            val pinned = ChildWidgetConfigActivity.pinnedChildId(context, id)
            val state = WidgetSnapshot.childWidget(
                family = snap.family,
                wallet = snap.wallet,
                ledger = snap.ledger,
                activeChildId = pinned ?: activeChildId,
                sharedDevice = shared && pinned == null,
                dayKey = snap.dayKey,
            )
            val views = RemoteViews(context.packageName, R.layout.widget_child)
            views.setImageViewResource(
                R.id.widget_child_mascot,
                if (state.lowTime) R.drawable.mascot_cheer else R.drawable.mascot_default,
            )
            views.setTextViewText(R.id.widget_child_name, state.name)
            views.setTextViewText(
                R.id.widget_child_remaining,
                state.remainingSec?.let { TimePools.format(it) } ?: "—",
            )
            views.setProgressBar(
                R.id.widget_child_gauge, 100, state.gaugePercent, false,
            )
            views.setViewVisibility(
                R.id.widget_child_remaining,
                if (state.needsProfileSelect) View.GONE else View.VISIBLE,
            )
            views.setViewVisibility(
                R.id.widget_child_gauge,
                if (state.needsProfileSelect) View.GONE else View.VISIBLE,
            )
            views.setTextViewText(
                R.id.widget_child_today,
                if (state.needsProfileSelect) {
                    "아이를 골라 주세요"
                } else {
                    "오늘 ${state.todayQuestions}/${state.goalQuestions}"
                },
            )
            views.setTextViewText(
                R.id.widget_child_button,
                if (state.needsProfileSelect) "프로필 고르기" else "문제 풀기",
            )
            val tap = if (state.needsProfileSelect) {
                WidgetUpdater.openProfileSelectIntent(context)
            } else {
                WidgetUpdater.openQuizIntent(context, state.childId)
            }
            views.setOnClickPendingIntent(R.id.widget_child_root, tap)
            views.setOnClickPendingIntent(R.id.widget_child_button, tap)
            manager.updateAppWidget(id, views)
        }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        for (id in ids) ChildWidgetConfigActivity.clearPinned(context, id)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        newOptions: Bundle,
    ) {
        onUpdate(context, manager, intArrayOf(id))
    }
}