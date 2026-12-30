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

    /**
     * One ongoing notification for child mode (#251 choice ②,
     * 2026-12-28): the location foreground service reuses this id
     * and builder, so the shade shows a single remaining-time
     * notification that also says 위치 공유 중 while collecting,
     * instead of a second location notification.
     */
    const val NOTIFICATION_ID = 4104
    private const val PREFS = "remaining_time_notification"
    private const val KEY_LOCATION_SHARING = "location_sharing"
    private const val BONUS_CHANNEL_ID = "bonus_penalty"
    private const val BONUS_NOTIFICATION_BASE = 4200

    /** Location service marks itself so the merged text can say so. */
    fun setLocationSharing(context: Context, sharing: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_LOCATION_SHARING, sharing).apply()
    }

    fun isLocationSharing(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_LOCATION_SHARING, false)

    fun build(
        context: Context,
        totalSec: Int,
        locked: Boolean = false,
    ): android.app.Notification {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager != null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "남은 시간", NotificationManager.IMPORTANCE_LOW),
            )
            // #251: the separate location channels are retired;
            // delete them so settings does not keep dead entries.
            manager.deleteNotificationChannel("location_sharing")
            manager.deleteNotificationChannel("location_sharing_min")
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
                buildString {
                    append(
                        if (locked) "잠금 중 · 문제를 풀면 시간이 늘어나요."
                        else "다풀고에서 문제를 풀면 시간이 늘어나요.",
                    )
                    if (isLocationSharing(context)) {
                        append(" 위치 공유 중이에요.")
                    }
                },
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pending)
            .build()
        return notification
    }

    @Volatile
    private var lastNotifiedKey: String? = null

    fun update(context: Context, childName: String, totalSec: Int, locked: Boolean = false) {
        // 1s metering refresh (2026-12-30 safety patch): skip the
        // NotificationManager IPC when nothing visible changed
        // (locked at 0, paused, same second re-rendered).
        val key = "$totalSec|$locked|${isLocationSharing(context)}"
        if (key == lastNotifiedKey) return
        lastNotifiedKey = key
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        try {
            manager.notify(NOTIFICATION_ID, build(context, totalSec, locked))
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
        // #251: while location collection rides this notification
        // as its foreground-service notification, cancelling it
        // (parent preview -> parent home) would strip the FGS
        // notice; the service refreshes/clears it on destroy.
        if (isLocationSharing(context)) return
        context.getSystemService(NotificationManager::class.java)
            ?.cancel(NOTIFICATION_ID)
    }
}
