package com.kimsh5725.studyreward.location

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.net.Uri
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.firestore.ListenerRegistration
import com.kimsh5725.studyreward.MainActivity
import com.kimsh5725.studyreward.R
import com.kimsh5725.studyreward.sync.FamilyAuth
import com.kimsh5725.studyreward.sync.LocationSync
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Parent enter/exit alerts without FCM (위치 2단계): a visible
 * foreground service listens for locationEvents newer than the
 * last notified watermark and posts a notification per event.
 * The parent turns it on in the location tab; the persistent
 * notification makes the listening state obvious, and turning it
 * off stops it immediately. Events recorded while it is off are
 * still in the location tab's 입출입 기록 list, and the watermark
 * means a restart notifies what arrived meanwhile exactly once.
 */
object ParentPlaceAlerts {
    private const val PREFS = "parent_place_alerts"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_WATERMARK_MS = "watermark_ms"
    private const val KEY_NOTIFIED_IDS = "notified_ids"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        val editor = prefs(context).edit().putBoolean(KEY_ENABLED, enabled)
        if (enabled && !prefs(context).contains(KEY_WATERMARK_MS)) {
            // First enable: alert from now on, not for old events.
            editor.putLong(KEY_WATERMARK_MS, System.currentTimeMillis())
        }
        editor.apply()
        if (enabled) startIfEnabled(context) else stop(context)
    }

    fun watermarkMs(context: Context): Long =
        prefs(context).getLong(KEY_WATERMARK_MS, System.currentTimeMillis())

    fun notifiedIds(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_NOTIFIED_IDS, emptySet())
            ?: emptySet()

    fun rememberNotified(
        context: Context,
        eventId: String,
        recordedAtMs: Long,
    ) {
        val ids = (notifiedIds(context) + eventId).toList()
            .takeLast(100).toSet()
        val watermark = maxOf(watermarkMs(context), recordedAtMs)
        prefs(context).edit()
            .putStringSet(KEY_NOTIFIED_IDS, ids)
            .putLong(KEY_WATERMARK_MS, watermark)
            .apply()
    }

    fun startIfEnabled(context: Context) {
        if (!enabled(context)) return
        if (!FamilyAuth.isParentSignedIn(context)) return
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ParentPlaceAlertService::class.java),
            )
        } catch (_: Exception) {
            // Background FGS restrictions: opening the location tab
            // (a foreground context) retries via the toggle state.
        }
    }

    fun stop(context: Context) {
        context.stopService(
            Intent(context, ParentPlaceAlertService::class.java),
        )
    }
}

class ParentPlaceAlertService : Service() {

    private var eventsListener: ListenerRegistration? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundWithNotification()
        if (!ParentPlaceAlerts.enabled(this) ||
            !FamilyAuth.isParentSignedIn(this)
        ) {
            stopSelf()
            return
        }
        // Listen from a little before the watermark; notified-id
        // dedupe keeps restarts from re-alerting the same event.
        val sinceMs = ParentPlaceAlerts.watermarkMs(this) - 60_000L
        eventsListener = LocationSync.listenEventsSince(this, sinceMs) { events ->
            events.forEach { event -> notifyEvent(event) }
        }
        if (eventsListener == null) stopSelf()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        START_STICKY

    override fun onDestroy() {
        eventsListener?.remove(); eventsListener = null
        super.onDestroy()
    }

    override fun onTimeout(startId: Int) {
        // shortService budget exhausted: stop cleanly; the location
        // tab toggle can start it again.
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15 calls this two-arg overload for dataSync FGS
        // budget exhaustion; without it the system stops the
        // service abruptly instead of letting us clean up.
        stopSelf()
    }

    private fun notifyEvent(event: LocationSync.PlaceEvent) {
        if (event.id in ParentPlaceAlerts.notifiedIds(this)) return
        ParentPlaceAlerts.rememberNotified(this, event.id, event.recordedAtMs)
        val manager = getSystemService(NotificationManager::class.java)
            ?: return
        ensureChannel(manager)
        val time = SimpleDateFormat("HH:mm", Locale.KOREAN)
            .format(Date(event.recordedAtMs))
        val arrived = event.type == "enter"
        val title = if (arrived) {
            "${event.placeName} 도착"
        } else {
            "${event.placeName} 출발"
        }
        val body = if (arrived) {
            "${time}에 ${event.placeName}에 도착했어요."
        } else {
            "${time}에 ${event.placeName}에서 출발했어요."
        }
        // Tag/data keyed by the event id itself: hashCode() as the
        // notification id / request code could collide and let one
        // place alert overwrite another.
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                data = Uri.parse("dapulgo://place-event/" + Uri.encode(event.id))
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dapulgo_location_tint)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            manager.notify(event.id, 0, notification)
        } catch (_: SecurityException) {
            // Notification permission off; the event stays in the
            // location tab list either way.
        }
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        manager.createNotificationChannel(
            NotificationChannel(
                ALERT_CHANNEL_ID,
                "장소 입출입 알림",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "자녀가 집·학교·학원 같은 장소에 도착하거나 출발할 때 알려요."
            },
        )
    }

    private fun startForegroundWithNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "입출입 알림 받기",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "장소 입출입 알림을 받는 중일 때 보여요."
                },
            )
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification =
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_dapulgo_location_tint)
                .setContentTitle("다풀고 입출입 알림 받는 중")
                .setContentText("자녀가 장소에 도착·출발하면 알려드려요.")
                .setContentIntent(openIntent)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "place_alerts_listening"
        private const val ALERT_CHANNEL_ID = "place_alerts"
        private const val NOTIFICATION_ID = 7102
    }
}