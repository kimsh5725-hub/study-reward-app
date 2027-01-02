package com.kimsh5725.studyreward.location

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.firestore.ListenerRegistration
import com.kimsh5725.studyreward.MainActivity
import com.kimsh5725.studyreward.R
import com.kimsh5725.studyreward.domain.FamilyAdminState
import com.kimsh5725.studyreward.domain.RewardEntry
import com.kimsh5725.studyreward.domain.RewardEntryKind
import com.kimsh5725.studyreward.sync.FamilyAuth
import com.kimsh5725.studyreward.sync.FirebaseSync
import com.kimsh5725.studyreward.sync.LocationSync
import com.kimsh5725.studyreward.sync.TimeRequests
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Parent enter/exit alerts without FCM (위치 2단계): a visible
 * foreground service listens for locationEvents newer than the
 * last notified watermark and posts a notification per event.
 * Default ON since 2026-12-26 (가족 장소): a place one parent
 * adds must alert both parents together, so the other parent no
 * longer has to find and flip a per-device switch first — the
 * location-settings switch is now an opt-out. The persistent
 * notification makes the listening state obvious, and turning it
 * off stops it immediately. Events recorded while it is off are
 * still in the location tab's 입출입 기록 list, and the watermark
 * means a restart notifies what arrived meanwhile exactly once.
 */
object ParentPlaceAlerts {
    const val EXTRA_PLACE_EVENT_CHILD_ID =
        "place_event_child_id"
    private const val PREFS = "parent_place_alerts"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_WATERMARK_MS = "watermark_ms"
    private const val KEY_NOTIFIED_IDS = "notified_ids"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        val editor = prefs(context).edit().putBoolean(KEY_ENABLED, enabled)
        if (enabled && !prefs(context).contains(KEY_WATERMARK_MS)) {
            // First enable: alert from now on, not for old events.
            editor.putLong(KEY_WATERMARK_MS, System.currentTimeMillis())
        }
        editor.apply()
        if (enabled) startIfEnabled(context) else stop(context)
    }

    fun watermarkMs(context: Context): Long {
        val p = prefs(context)
        if (!p.contains(KEY_WATERMARK_MS)) {
            // First run with the default-on switch: alert from now
            // on, not for every past event (same as quiz alerts).
            val now = System.currentTimeMillis()
            p.edit().putLong(KEY_WATERMARK_MS, now).apply()
            return now
        }
        return p.getLong(KEY_WATERMARK_MS, System.currentTimeMillis())
    }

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
        // The resident service also carries quiz/request alerts,
        // so it runs on a parent device even when place alerts
        // are off; refreshListeners drops the place listener.
        ParentResidentService.startIfParent(context)
    }

    /**
     * Opens the system settings for the quiet "listening" channel
     * only (2026-12-27 user choice 1: try turning this channel off
     * first, FCM only if the row stays). Blocking this channel
     * hides the persistent row; the foreground service keeps
     * running and the real place/quiz alerts use separate HIGH
     * channels, so they still arrive.
     */
    fun openListeningChannelSettings(context: Context) {
        // Make sure the channel exists even if the service has not
        // run yet on this device, otherwise the settings screen
        // has nothing to show.
        ParentPlaceAlertService.ensureListeningChannel(context)
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(
                    Settings.EXTRA_CHANNEL_ID,
                    ParentPlaceAlertService.LISTENING_CHANNEL_ID,
                )
            }
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            // Some OEM builds lack the channel screen; fall back to
            // the app's notification settings list.
            try {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(
                            Settings.EXTRA_APP_PACKAGE,
                            context.packageName,
                        )
                    },
                )
            } catch (_: Exception) {
            }
        }
    }

    /** True when Android battery optimization exempts the app. */
    fun batteryExempt(context: Context): Boolean =
        context.getSystemService(android.os.PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) == true

    /**
     * Ask for the battery-optimization exemption that keeps the
     * resident listener alive on aggressive OEM builds. Falls
     * back to the system list when the direct request is absent.
     */
    fun requestBatteryExemption(context: Context) {
        // Already exempt: still open the system list so the row
        // never looks dead (2027-01-02 user: excluded state also
        // had no reaction). Not exempt: ask directly; that intent
        // needs REQUEST_IGNORE_BATTERY_OPTIMIZATIONS in the
        // manifest, which was missing, so the request silently
        // went nowhere and the user got no feedback at all.
        val intents = if (batteryExempt(context)) {
            listOf(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + context.packageName),
                ),
            )
        } else {
            listOf(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + context.packageName),
                ),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + context.packageName),
                ),
            )
        }
        for (intent in intents) {
            try {
                if (context !is android.app.Activity) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return
            } catch (_: Exception) {
                // Try the next, more general settings screen.
            }
        }
        android.widget.Toast.makeText(
            context,
            "배터리 설정을 열지 못했어요. 기기 설정에서 다풀고 배터리 사용량을 제한 없음으로 바꿔 주세요.",
            android.widget.Toast.LENGTH_LONG,
        ).show()
    }

    /** True while the quiet listening row can still be shown. */
    fun listeningChannelEnabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val manager =
            context.getSystemService(NotificationManager::class.java)
                ?: return true
        val channel = manager.getNotificationChannel(
            ParentPlaceAlertService.LISTENING_CHANNEL_ID,
        ) ?: return true
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun stop(context: Context) {
        // Turning place alerts off only drops that listener; the
        // resident service keeps quiz/request alerts alive.
        ParentResidentService.startIfParent(context)
    }
}

/**
 * Parent quiz alerts (2026-12-26 user: 아이가 문제 풀면 부모한테
 * 알림이 안 온다 — the feature did not exist; only place alerts and
 * time requests notified). Same no-FCM pattern as place alerts: the
 * shared foreground service listens for new ledger entries and
 * notifies when a child finishes a quiz/challenge (a CREDIT entry
 * with questions; parent bonus/penalty/spend entries never alert).
 *
 * Default ON (the user asked for the notification), with the off
 * switch in 공통 설정. The watermark starts at first enable so old
 * sessions never alert, and notified sessionIds dedupe restarts —
 * sessions finished while the service was off alert once on the
 * next start, exactly like place events.
 */
object ParentQuizAlerts {
    private const val PREFS = "parent_quiz_alerts"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_WATERMARK_MS = "watermark_ms"
    private const val KEY_NOTIFIED_IDS = "notified_ids"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        val editor = prefs(context).edit().putBoolean(KEY_ENABLED, enabled)
        if (enabled && !prefs(context).contains(KEY_WATERMARK_MS)) {
            editor.putLong(KEY_WATERMARK_MS, System.currentTimeMillis())
        }
        editor.apply()
        // Either way the resident service re-evaluates which
        // listeners exist; request alerts have no off switch.
        ParentResidentService.startIfParent(context)
    }

    fun watermarkMs(context: Context): Long {
        val p = prefs(context)
        if (!p.contains(KEY_WATERMARK_MS)) {
            // First run with the default-on switch: alert from now
            // on, not for every past session.
            val now = System.currentTimeMillis()
            p.edit().putLong(KEY_WATERMARK_MS, now).apply()
            return now
        }
        return p.getLong(KEY_WATERMARK_MS, System.currentTimeMillis())
    }

    fun notifiedIds(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_NOTIFIED_IDS, emptySet())
            ?: emptySet()

    fun rememberNotified(
        context: Context,
        sessionId: String,
        createdAtMs: Long,
    ) {
        val ids = (notifiedIds(context) + sessionId).toList()
            .takeLast(100).toSet()
        val watermark = maxOf(watermarkMs(context), createdAtMs)
        prefs(context).edit()
            .putStringSet(KEY_NOTIFIED_IDS, ids)
            .putLong(KEY_WATERMARK_MS, watermark)
            .apply()
    }

    /** A finished child quiz/challenge, not a parent grant/spend. */
    fun isQuizEntry(entry: RewardEntry): Boolean =
        entry.kind == RewardEntryKind.CREDIT &&
            entry.totalQuestions > 0 &&
            !entry.sessionId.startsWith("bonus-")

    fun startIfEnabled(context: Context) {
        ParentResidentService.startIfParent(context)
    }
}

/**
 * Resident parent alert service starter (2027-01-02 user choice:
 * parent self-resident on both phones, no FCM, no dalto bridge).
 *
 * One foreground service per parent phone keeps the place, quiz
 * and time/allowance-request listeners alive while the app is
 * closed. It is started from the parent home, from the alert
 * toggles, and after reboot / app update by
 * [ParentAlertBootReceiver]. A child device never runs it: the
 * stored device role wins over a leftover parent sign-in.
 */
object ParentResidentService {

    fun isParentDevice(context: Context): Boolean {
        val role = context.getSharedPreferences(
            "parent_settings", Context.MODE_PRIVATE,
        ).getString("device_role", null)
        if (role == "child") return false
        return FamilyAuth.isParentSignedIn(context)
    }

    fun startIfParent(context: Context) {
        if (!isParentDevice(context)) return
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ParentPlaceAlertService::class.java),
            )
        } catch (_: Exception) {
            // Background FGS restrictions (e.g. a toggle flipped
            // from a background context): opening the parent home
            // retries from a foreground context. BOOT_COMPLETED
            // and MY_PACKAGE_REPLACED are exempt starts.
        }
    }
}

/**
 * Reboot / app-update restart for the resident parent listener.
 * Force-stopped apps get no broadcasts until the parent opens
 * the app once; that is an Android limit, not a setting.
 */
class ParentAlertBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            -> ParentResidentService.startIfParent(context)
        }
    }
}

class ParentPlaceAlertService : Service() {

    private var eventsListener: ListenerRegistration? = null
    private var quizListener: ListenerRegistration? = null
    private var requestListener: ListenerRegistration? = null
    private val retryHandler = Handler(Looper.getMainLooper())
    private val retryRunnable = Runnable { refreshListeners() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundWithNotification()
        refreshListeners()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A toggle flipped while the service was already running
        // (place on/off, quiz on/off) arrives here, not onCreate:
        // re-evaluate which listeners should exist.
        refreshListeners()
        return START_STICKY
    }

    /**
     * A listener that failed to register (quota gate, family not
     * resolved yet) or terminated on error must not leave the
     * resident service deaf until the next app open: retry on a
     * slow cadence. Firestore itself reconnects on network loss;
     * this covers the registrations Firestore gives up on.
     */
    private fun scheduleRetry() {
        retryHandler.removeCallbacks(retryRunnable)
        retryHandler.postDelayed(retryRunnable, RETRY_DELAY_MS)
    }

    private fun refreshListeners() {
        if (!ParentResidentService.isParentDevice(this)) {
            stopSelf()
            return
        }
        val placeOn = ParentPlaceAlerts.enabled(this)
        val quizOn = ParentQuizAlerts.enabled(this)
        var missing = false
        if (placeOn && eventsListener == null) {
            // Listen from a little before the watermark; notified-id
            // dedupe keeps restarts from re-alerting the same event.
            val sinceMs = ParentPlaceAlerts.watermarkMs(this) - 60_000L
            eventsListener = LocationSync.listenEventsSince(
                this, sinceMs,
                onError = {
                    eventsListener = null
                    scheduleRetry()
                },
            ) { events ->
                events.forEach { event -> notifyEvent(event) }
            }
            if (eventsListener == null) missing = true
        } else if (!placeOn) {
            eventsListener?.remove(); eventsListener = null
        }
        if (quizOn && quizListener == null) {
            val sinceMs = ParentQuizAlerts.watermarkMs(this) - 60_000L
            quizListener = FirebaseSync.listenLedgerSince(
                this, sinceMs,
                onError = {
                    quizListener = null
                    scheduleRetry()
                },
            ) { entries ->
                entries.forEach { entry -> notifyQuiz(entry) }
            }
            if (quizListener == null) missing = true
        } else if (!quizOn) {
            quizListener?.remove(); quizListener = null
        }
        // Time/allowance requests and child messages: always on
        // for a parent device (no off switch). This listener used
        // to live in MainActivity only, so a killed process meant
        // no request notification until the app was reopened.
        // TimeRequests posts the notification and claims each
        // request id once; the parent-home UI listener no longer
        // notifies (notify = false there).
        if (requestListener == null) {
            requestListener = TimeRequests.listenForParent(
                this,
                parentKind = {
                    getSharedPreferences(
                        "parent_settings", Context.MODE_PRIVATE,
                    ).getString("parent_kind", null)
                },
                onError = {
                    requestListener = null
                    scheduleRetry()
                },
            ) { }
            if (requestListener == null) missing = true
        }
        if (missing) scheduleRetry()
    }

    override fun onDestroy() {
        retryHandler.removeCallbacks(retryRunnable)
        eventsListener?.remove(); eventsListener = null
        quizListener?.remove(); quizListener = null
        requestListener?.remove(); requestListener = null
        super.onDestroy()
    }

    override fun onTimeout(startId: Int) {
        // specialUse has no time budget; kept so a system timeout
        // on any future type change still stops cleanly.
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    private fun notifyEvent(event: LocationSync.PlaceEvent) {
        if (event.id in ParentPlaceAlerts.notifiedIds(this)) return
        ParentPlaceAlerts.rememberNotified(this, event.id, event.recordedAtMs)
        // 알림 요일·시간 고급설정 시간대 밖 출입은 기록만
        // 남기고 알림은 보내지 않는다 (2026-12-28).
        if (event.alertSuppressed) return
        val manager = getSystemService(NotificationManager::class.java)
            ?: return
        ensureChannel(manager)
        val time = SimpleDateFormat("HH:mm", Locale.KOREAN)
            .format(Date(event.recordedAtMs))
        val arrived = event.type == "enter"
        // 가족 장소는 자녀가 여럿이라 누구인지 함께 알린다.
        val childName = FamilyAdminState.deserialize(
            getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
                .getString("family_admin_v1", null),
        ).child(event.childId)?.name
        val title = if (arrived) {
            "${event.placeName} 도착"
        } else {
            "${event.placeName} 출발"
        }
        val who = childName?.let { "${it}이(가) " } ?: ""
        val body = if (arrived) {
            "${time}에 ${who}${event.placeName}에 도착했어요."
        } else {
            "${time}에 ${who}${event.placeName}에서 출발했어요."
        }
        // Tag/data keyed by the event id itself: hashCode() as the
        // notification id / request code could collide and let one
        // place alert overwrite another.
        val openIntent = PendingIntent.getActivity(
            this,
            event.id.hashCode(),
            Intent(this, MainActivity::class.java).apply {
                data = Uri.parse("dapulgo://place-event/" + Uri.encode(event.id))
                // The event's own child, so the tap opens that
                // child's route even when another child was
                // selected last (2026-12-30).
                putExtra(ParentPlaceAlerts.EXTRA_PLACE_EVENT_CHILD_ID, event.childId)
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

    private fun notifyQuiz(entry: RewardEntry) {
        if (!ParentQuizAlerts.isQuizEntry(entry)) return
        if (entry.sessionId in ParentQuizAlerts.notifiedIds(this)) return
        // Only alert for sessions finished after the watermark was
        // first set; the -60s listen slack is for clock skew, and
        // dedupe covers the overlap.
        ParentQuizAlerts.rememberNotified(
            this, entry.sessionId, entry.createdAtMs,
        )
        val manager = getSystemService(NotificationManager::class.java)
            ?: return
        ensureQuizChannel(manager)
        val childName = FamilyAdminState.deserialize(
            getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
                .getString("family_admin_v1", null),
        ).child(entry.childId)?.name ?: "아이"
        val challenge = entry.sessionId.startsWith("challenge-")
        val title = when {
            challenge -> "$childName 도전문제 완료"
            entry.practice -> "$childName 문제풀이 완료 (연습)"
            else -> "$childName 문제풀이 완료"
        }
        val body = buildString {
            append("${entry.score}점 · 처음 정답 ")
            append("${entry.firstCorrect}/${entry.totalQuestions}개")
            if (entry.retryCorrect > 0) {
                append(" · 다시 풀어 ${entry.retryCorrect}개")
            }
            if (entry.creditedMinutes > 0) {
                append(" · 보상 +${entry.creditedMinutes}분")
            }
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                data = Uri.parse(
                    "dapulgo://quiz-result/" + Uri.encode(entry.sessionId),
                )
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, QUIZ_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dapulgo_study_tint)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            manager.notify(entry.sessionId, 0, notification)
        } catch (_: SecurityException) {
            // Notification permission off; the session still shows
            // in the parent 기록 tab either way.
        }
    }

    private fun ensureQuizChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        manager.createNotificationChannel(
            NotificationChannel(
                QUIZ_CHANNEL_ID,
                "문제풀이 알림",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "자녀가 문제를 다 풀면 점수와 보상 시간을 알려요."
            },
        )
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
        ensureListeningChannel(this)
        // Tapping the row (or its action) goes straight to this
        // channel's system settings, where turning it off hides
        // just this row. Real alerts are separate channels.
        val channelSettingsIntent =
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL_ID)
            }
        val openIntent = PendingIntent.getActivity(
            this,
            1,
            channelSettingsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification =
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_dapulgo_location_tint)
                .setContentTitle("다풀고 부모 알림 받는 중")
                .setContentText(
                    "장소 도착·출발, 문제풀이 완료, 자녀 요청을 " +
                        "실시간으로 알려드려요.",
                )
                .setContentIntent(openIntent)
                .addAction(0, "이 표시만 끄기", openIntent)
                .setStyle(
                    NotificationCompat.BigTextStyle().bigText(
                        "이 표시를 눌러 카테고리를 끄면 알림창의 " +
                            "이 한 칸만 사라져요. 실제 도착·출발·" +
                            "문제풀이·요청 알림은 별도 카테고리라 " +
                            "그대로 오고, 알림 수신도 계속 동작해요.",
                    ),
                )
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setSilent(true)
                .setShowWhen(false)
                .build()
        if (Build.VERSION.SDK_INT >= 34) {
            // specialUse (2027-01-02): dataSync is capped at
            // 6h/24h on Android 15 and cannot be launched from
            // BOOT_COMPLETED, so a dataSync resident listener
            // silently died and never restarted after reboot.
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val LISTENING_CHANNEL_ID = "parent_alerts_listening_min"
        private const val CHANNEL_ID = LISTENING_CHANNEL_ID

        fun ensureListeningChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(
                NotificationManager::class.java,
            ) ?: return
            // 상시 알림은 상태바 아이콘 없이 조용히 (2026-12-26
            // 사용자: 부모 상태바에 이거 안 뜨게). 실제 입출입·
            // 문제풀이 알림은 별도 HIGH 채널이라 그대로 온다.
            // 기존 LOW 채널은 중요도를 코드로 낮출 수 없어 새
            // MIN 채널을 쓰고 옛 채널은 지운다. MIN 알림은
            // 상태바에 아이콘이 뜨지 않고 알림창 맨 아래에
            // 접혀서만 보인다. 그 한 칸까지 없애려면 사용자가
            // 이 채널을 끄면 되고(2026-12-27 선택 1번), 그래도
            // 서비스와 실제 알림은 계속 동작한다.
            manager.deleteNotificationChannel(LEGACY_CHANNEL_ID)
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "부모 알림 받는 중 (조용히)",
                    NotificationManager.IMPORTANCE_MIN,
                ).apply {
                    description =
                        "부모 알림을 받는 중 표시예요. 이 카테고리를 " +
                            "끄면 알림창의 이 한 칸만 사라져요. " +
                            "실제 도착·출발·문제풀이 알림은 별도 " +
                            "카테고리라 그대로 오고, 알림 수신도 " +
                            "계속 동작해요."
                    setShowBadge(false)
                },
            )
        }

        private const val LEGACY_CHANNEL_ID = "place_alerts_listening"
        private const val ALERT_CHANNEL_ID = "place_alerts"
        private const val QUIZ_CHANNEL_ID = "quiz_alerts"
        private const val NOTIFICATION_ID = 7102
        private const val RETRY_DELAY_MS = 5 * 60_000L
    }
}
