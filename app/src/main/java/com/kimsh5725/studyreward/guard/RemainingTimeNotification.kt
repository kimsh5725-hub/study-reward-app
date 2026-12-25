package com.kimsh5725.studyreward.guard

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.kimsh5725.studyreward.MainActivity
import com.kimsh5725.studyreward.R
import com.kimsh5725.studyreward.sync.FamilyAuth

/** Ongoing remaining-time notification for child mode (v0.10.4).
 * Refreshed on child-home entry and every metering tick (1s,
 * v0.10.39) with a seconds-exact remaining time. */
object RemainingTimeNotification {
    private const val CHANNEL_ID = "remaining_time"
    private const val NOTIFICATION_ID = 4104
    private const val BONUS_CHANNEL_ID = "bonus_penalty"
    private const val BONUS_NOTIFICATION_BASE = 4200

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
            // v0.10.48 (user 2026-12-25): title is just the time
            // left, e.g. "1시 59분 20초 남음"; body text unchanged.
            .setContentTitle(remainingTitle(totalSec))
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

    fun remainingTitle(totalSec: Int): String {
        val sec = totalSec.coerceAtLeast(0)
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return when {
            h > 0 -> "${h}시 ${m}분 ${s}초 남음"
            m > 0 -> "${m}분 ${s}초 남음"
            else -> "${s}초 남음"
        }
    }

    /**
     * v0.10.48: one-shot heads-up when a parent bonus/penalty lands
     * on this child device (user 2026-12-25). Separate channel with
     * default importance so it actually alerts, unlike the silent
     * ongoing remaining-time notification. [entryId] dedupes the
     * notification id per ledger entry.
     */
    fun notifyBonusPenalty(
        context: Context,
        entryId: String,
        isBonus: Boolean,
        minutes: Int,
    ) {
        if (minutes <= 0) return
        val manager =
            context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(
                    BONUS_CHANNEL_ID, "보너스·벌점",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            context, 1, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            android.app.Notification.Builder(context, BONUS_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") android.app.Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(R.drawable.ic_dapulgo_stat_time)
            .setContentTitle(
                if (isBonus) "보너스 +${minutes}분" else "벌점 -${minutes}분",
            )
            .setContentText(
                if (isBonus) {
                    "부모님이 보너스를 줬어요. 남은 시간이 늘어났어요."
                } else {
                    "부모님이 벌점을 줬어요. 남은 시간이 줄었어요."
                },
            )
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            manager.notify(
                BONUS_NOTIFICATION_BASE + (entryId.hashCode() and 0x3FF),
                notification,
            )
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted yet.
        }
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)
            ?.cancel(NOTIFICATION_ID)
    }
}
