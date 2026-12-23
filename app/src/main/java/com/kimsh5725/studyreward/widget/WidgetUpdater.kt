package com.kimsh5725.studyreward.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.kimsh5725.studyreward.MainActivity

/**
 * Shared widget plumbing (W01/W02): deep-link intents into
 * MainActivity and refresh broadcasts. Refresh is event-driven
 * (credit, grant, penalty, policy save, minute draw, settlement via
 * snapshot reads); the 30-minute updatePeriodMillis is only a floor.
 */
object WidgetUpdater {

    const val ACTION_OPEN_QUIZ = "com.kimsh5725.studyreward.OPEN_QUIZ"
    const val ACTION_OPEN_PROFILE_SELECT =
        "com.kimsh5725.studyreward.OPEN_PROFILE_SELECT"
    const val ACTION_OPEN_PARENT_CHILD =
        "com.kimsh5725.studyreward.OPEN_PARENT_CHILD"
    const val EXTRA_CHILD_ID = "widget_child_id"

    fun refreshAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        for (provider in listOf(
            ChildWidgetProvider::class.java,
            ParentWidgetProvider::class.java,
        )) {
            val ids = manager.getAppWidgetIds(ComponentName(context, provider))
            if (ids.isEmpty()) continue
            val intent = Intent(context, provider).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            context.sendBroadcast(intent)
        }
    }

    fun openQuizIntent(context: Context, childId: String?): PendingIntent =
        activityIntent(context, ACTION_OPEN_QUIZ, childId)

    fun openProfileSelectIntent(context: Context): PendingIntent =
        activityIntent(context, ACTION_OPEN_PROFILE_SELECT, null)

    fun openParentChildIntent(context: Context, childId: String?): PendingIntent =
        activityIntent(context, ACTION_OPEN_PARENT_CHILD, childId)

    private fun activityIntent(
        context: Context,
        action: String,
        childId: String?,
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            this.action = action
            // Unique data per action+child so PendingIntents never merge.
            data = android.net.Uri.parse(
                "studyreward://widget/$action/${childId ?: "none"}",
            )
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (childId != null) putExtra(EXTRA_CHILD_ID, childId)
        }
        return PendingIntent.getActivity(
            context,
            (action + (childId ?: "")).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
