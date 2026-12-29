package com.kimsh5725.studyreward.guard

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.app.Notification
import com.kimsh5725.studyreward.MainActivity
import com.kimsh5725.studyreward.R

/**
 * "벨소리 울리기" device finder (#191, 2026-12-25): ring at maximum
 * alarm-stream volume even when the phone is on silent/vibrate, so a
 * parent can find the child's device. The alarm stream is the one
 * stream silent/vibrate mode does not mute; a strict Do-Not-Disturb
 * policy can still suppress it, which the parent screen notes.
 *
 * Singleton state dedupes by request id: both MainActivity and
 * LockGuardService may hold a command listener in the same process,
 * but the device rings once. Auto-stops after [RING_MS]; stoppable
 * from the notification, the in-app dialog, or the parent phone.
 */
object DeviceRinger {

    const val RING_MS = 60_000L
    private const val CHANNEL_ID = "device_ring"
    private const val NOTIFICATION_ID = 4301
    private const val ACTION_STOP = "com.kimsh5725.studyreward.action.STOP_RING"
    private const val PREFS = "device_ringer"
    private const val KEY_PREVIOUS_ALARM_VOLUME = "previous_alarm_volume"
    private const val KEY_RAISED_ALARM_VOLUME = "raised_alarm_volume"

    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var activeRequestMs: Long = 0L
    private var onFinished: ((String) -> Unit)? = null
    private var stopReceiver: BroadcastReceiver? = null
    private var wakeLock: PowerManager.WakeLock? = null

    // Alarm volume before we raised it to max, and the max we set.
    // Persisted so a process death mid-ring does not leave the alarm
    // stream at max forever; restored on stop / next start.
    private var previousAlarmVolume: Int? = null
    private var raisedAlarmVolume: Int? = null

    val isRinging: Boolean get() = activeRequestMs > 0L

    /**
     * Start ringing for [requestMs]. Returns false when this exact
     * request is already ringing (duplicate listener delivery).
     * [onFinished] fires once with "local" (stopped on this device)
     * or "timeout" (auto-stop); a remote stop does not fire it.
     */
    @Synchronized
    fun start(
        context: Context,
        requestMs: Long,
        requestedByName: String,
        onFinished: (String) -> Unit,
    ): Boolean {
        if (activeRequestMs == requestMs && isRinging) return false
        // Drop the previous ring's callback without firing it;
        // `this.` matters — the parameter shadows the property.
        this.onFinished = null
        stopInternal(context)
        val appContext = context.applicationContext
        activeRequestMs = requestMs
        this.onFinished = onFinished

        val audio = appContext.getSystemService(Context.AUDIO_SERVICE)
            as? AudioManager
        // A previous ring may have died with the process before
        // restoring; put that volume back before saving the new one.
        restoreAlarmVolume(appContext)
        audio?.let {
            val max = it.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            previousAlarmVolume =
                it.getStreamVolume(AudioManager.STREAM_ALARM)
            raisedAlarmVolume = max
            appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_PREVIOUS_ALARM_VOLUME, previousAlarmVolume ?: max)
                .putInt(KEY_RAISED_ALARM_VOLUME, max)
                .commit()
            it.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
        }
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        // Sound is best-effort: if no alarm tone resolves, vibration
        // + notification still signal the finder.
        player = try {
            if (uri == null) {
                null
            } else {
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(
                                AudioAttributes.CONTENT_TYPE_SONIFICATION,
                            )
                            .build(),
                    )
                    setDataSource(appContext, uri)
                    isLooping = true
                    setWakeMode(appContext, PowerManager.PARTIAL_WAKE_LOCK)
                    prepare()
                    start()
                }
            }
        } catch (_: Exception) {
            null
        }
        vibrate(appContext)
        acquireWakeLock(appContext)
        registerStopReceiver(appContext)
        showNotification(appContext, requestedByName)
        handler.postDelayed({ finish(appContext, "timeout") }, RING_MS)
        return true
    }

    /** Stop because the parent cancelled request [requestMs]. */
    @Synchronized
    fun stopIfRequest(requestMs: Long): Boolean {
        if (activeRequestMs == 0L || activeRequestMs != requestMs) return false
        // No onFinished: the parent already wrote the stopped state.
        onFinished = null
        return stopInternal(lastContext)
    }

    /** Stop from this device (notification action / in-app dialog). */
    @Synchronized
    fun stopLocal(context: Context) {
        finish(context.applicationContext, "local")
    }

    private var lastContext: Context? = null

    @Synchronized
    private fun finish(context: Context, reason: String) {
        val callback = onFinished
        onFinished = null
        if (stopInternal(context)) {
            callback?.invoke(reason)
        }
    }

    /** Returns true when something was actually ringing. */
    /**
     * Put the alarm volume back to what it was before the ring.
     * Only when it still sits at the max we set — if someone changed
     * it during the ring, their value wins.
     */
    private fun restoreAlarmVolume(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = previousAlarmVolume
            ?: if (prefs.contains(KEY_PREVIOUS_ALARM_VOLUME)) {
                prefs.getInt(KEY_PREVIOUS_ALARM_VOLUME, -1).takeIf { it >= 0 }
            } else {
                null
            }
        val raised = raisedAlarmVolume
            ?: if (prefs.contains(KEY_RAISED_ALARM_VOLUME)) {
                prefs.getInt(KEY_RAISED_ALARM_VOLUME, -1).takeIf { it >= 0 }
            } else {
                null
            }
        previousAlarmVolume = null
        raisedAlarmVolume = null
        prefs.edit()
            .remove(KEY_PREVIOUS_ALARM_VOLUME)
            .remove(KEY_RAISED_ALARM_VOLUME)
            .commit()
        if (previous == null || raised == null) return
        val audio = context.getSystemService(Context.AUDIO_SERVICE)
            as? AudioManager ?: return
        try {
            if (audio.getStreamVolume(AudioManager.STREAM_ALARM) == raised) {
                audio.setStreamVolume(
                    AudioManager.STREAM_ALARM, previous, 0,
                )
            }
        } catch (_: Exception) {
            // Volume restore is best-effort; never block stopping.
        }
    }

    private fun stopInternal(context: Context?): Boolean {
        val wasRinging = activeRequestMs > 0L
        handler.removeCallbacksAndMessages(null)
        try {
            player?.stop()
        } catch (_: Exception) {
            // Already stopped/released; nothing to do.
        }
        player?.release()
        player = null
        activeRequestMs = 0L
        val ctx = context ?: lastContext
        if (ctx != null) {
            vibrator(ctx)?.cancel()
            (ctx.getSystemService(Context.NOTIFICATION_SERVICE)
                as? NotificationManager)?.cancel(NOTIFICATION_ID)
            stopReceiver?.let { receiver ->
                try {
                    ctx.unregisterReceiver(receiver)
                } catch (_: Exception) {
                    // Not registered (process restart); ignore.
                }
            }
        }
        stopReceiver = null
        if (ctx != null) restoreAlarmVolume(ctx)
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
            // Already released.
        }
        wakeLock = null
        return wasRinging
    }

    private fun vibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE)
                as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }

    private fun vibrate(context: Context) {
        val pattern = longArrayOf(0, 700, 300, 700, 300)
        vibrator(context)?.vibrate(
            VibrationEffect.createWaveform(pattern, 0),
        )
    }

    private fun acquireWakeLock(context: Context) {
        val power = context.getSystemService(Context.POWER_SERVICE)
            as? PowerManager ?: return
        wakeLock = power.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "dapulgo:device-ring",
        ).apply {
            setReferenceCounted(false)
            acquire(RING_MS + 5_000L)
        }
    }

    private fun registerStopReceiver(context: Context) {
        lastContext = context
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == ACTION_STOP) {
                    stopLocal(context)
                }
            }
        }
        stopReceiver = receiver
        val filter = IntentFilter(ACTION_STOP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
    }

    private fun showNotification(context: Context, requestedByName: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as? NotificationManager ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, "기기 찾기 벨소리",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "부모가 벨소리 울리기를 눌렀을 때 표시돼요"
                setBypassDnd(true)
            },
        )
        val openIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getBroadcast(
            context, 1, Intent(ACTION_STOP).setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dapulgo_stat_time)
            .setContentTitle("기기 찾기 중이에요")
            .setContentText("${requestedByName}님이 벨소리 울리기를 눌렀어요")
            .setCategory(Notification.CATEGORY_ALARM)
            
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openIntent)
            .addAction(0, "벨소리 끄기", stopIntent)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS denied: sound/vibration still ring.
        }
    }
}
