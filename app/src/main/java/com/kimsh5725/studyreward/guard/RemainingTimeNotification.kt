package com.kimsh5725.studyreward.guard

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.kimsh5725.studyreward.MainActivity
import com.kimsh5725.studyreward.R
import com.kimsh5725.studyreward.domain.TimePools
import com.kimsh5725.studyreward.sync.FamilyAuth

/** Ongoing remaining-time notification for child mode (v0.10.4).
 * Refreshed on child-home entry and every metering tick (1s,
 * v0.10.39) with a seconds-exact remaining time. */
object RemainingTimeNotification {
    private const val CHANNEL_ID = "remaining_time"
    private const val NOTIFICATION_ID = 4104

    fun update(context: Context, childName: String, totalSec: Int, locked: Boolean = false) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "남은 시간", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            android.app.Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") android.app.Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(R.drawable.ic_dapulgo_stat_time)
            .setContentTitle(
                if (locked) "$childName · 오늘 시간 끝"
                else "$childName 남은 시간 ${TimePools.format(totalSec)}",
            )
            .setContentText(
                if (locked) "잠금 중 · 문제를 풀면 시간이 늘어나요."
                else "다풀고에서 문제를 풀면 시간이 늘어나요.",
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pending)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted yet; child home still works.
        }
    }

    /**
     * Recompute the ongoing notification from the current wallet (#16
     * P2-16). Before v0.10.35 only showChildHome refreshed it, so the
     * shade kept showing an old remaining time (and never said 잠금 중)
     * while metering kept charging. Called on every metered minute and
     * lock-state change.
     */
    fun refresh(context: Context) {
        if (FamilyAuth.pairedDeviceId(context) == null) return
        val profile = ActiveProfileResolver.resolve(context) ?: return
        val snap = UsageMeter.snapshot(context)
        val child = snap.family.child(profile.childId) ?: return
        // Seconds-exact display: subtract the not-yet-charged
        // metering remainder so the shade ticks down per second
        // while the guard meters (v0.10.39).
        val totalSec = UsageMeter.displayRemainingSec(
            snap, profile.childId, profile.deviceId,
            GuardState.meterRemainderSec(context),
        )
        update(context, child.name, totalSec, GuardState.isLocked(context))
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)
            ?.cancel(NOTIFICATION_ID)
    }
}