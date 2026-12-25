package com.kimsh5725.studyreward.location

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.firestore.ListenerRegistration
import com.kimsh5725.studyreward.MainActivity
import com.kimsh5725.studyreward.R
import com.kimsh5725.studyreward.domain.LocationPolicy
import com.kimsh5725.studyreward.sync.FamilyAuth
import com.kimsh5725.studyreward.sync.FirebaseSync
import com.kimsh5725.studyreward.sync.LocationSync
import java.util.concurrent.Executors

/**
 * Child-device location collector (위치 MVP 1단계).
 *
 * Runs only when BOTH switches are on: the parent enabled this
 * device in the location tab (Firestore locationConfig, default
 * off) AND a parent allowed location on this device (local
 * consent + Android permission). Either side turning off stops
 * collection; the foreground notification stays visible while it
 * runs so collection is never silent.
 */
object LocationConsent {
    private const val PREFS = "location_consent"
    private const val KEY_LOCAL_ENABLED = "local_enabled"
    private const val KEY_LAST_RECORDED_AT = "last_recorded_at"
    private const val KEY_LAST_LAT = "last_lat"
    private const val KEY_LAST_LNG = "last_lng"
    private const val KEY_LAST_ACCURACY = "last_accuracy"
    private const val KEY_LAST_REQUEST_AT = "last_request_at"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun localEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_LOCAL_ENABLED, false)

    fun setLocalEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LOCAL_ENABLED, enabled).apply()
    }

    fun hasForegroundPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED

    fun hasBackgroundPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED

    fun lastFix(context: Context): Triple<Long, Double, Double>? {
        val p = prefs(context)
        val at = p.getLong(KEY_LAST_RECORDED_AT, 0L)
        if (at <= 0L || !p.contains(KEY_LAST_LAT) || !p.contains(KEY_LAST_LNG)) {
            return null
        }
        return Triple(
            at,
            Double.fromBits(p.getLong(KEY_LAST_LAT, 0L)),
            Double.fromBits(p.getLong(KEY_LAST_LNG, 0L)),
        )
    }

    fun lastAccuracy(context: Context): Double? {
        val p = prefs(context)
        return if (p.contains(KEY_LAST_ACCURACY)) {
            Double.fromBits(p.getLong(KEY_LAST_ACCURACY, 0L))
        } else {
            null
        }
    }

    fun rememberFix(
        context: Context,
        recordedAtMs: Long,
        lat: Double,
        lng: Double,
        accuracyM: Double?,
    ) {
        val editor = prefs(context).edit()
            .putLong(KEY_LAST_RECORDED_AT, recordedAtMs)
            .putLong(KEY_LAST_LAT, lat.toBits())
            .putLong(KEY_LAST_LNG, lng.toBits())
        if (accuracyM != null) {
            editor.putLong(KEY_LAST_ACCURACY, accuracyM.toBits())
        } else {
            editor.remove(KEY_LAST_ACCURACY)
        }
        editor.apply()
    }

    fun lastRequestAt(context: Context): Long =
        prefs(context).getLong(KEY_LAST_REQUEST_AT, 0L)

    fun rememberRequest(context: Context, requestedAtMs: Long) {
        prefs(context).edit().putLong(KEY_LAST_REQUEST_AT, requestedAtMs).apply()
    }

    /** Start the collector when local consent + permission allow it. */
    fun startIfAllowed(context: Context) {
        if (!localEnabled(context) || !hasForegroundPermission(context)) return
        if (FamilyAuth.pairedDeviceId(context) == null ||
            FirebaseSync.familyId(context) == null
        ) {
            return
        }
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, LocationCollectorService::class.java),
            )
        } catch (_: Exception) {
            // Background FGS restrictions: the next app open retries.
        }
    }

    fun stop(context: Context) {
        context.stopService(Intent(context, LocationCollectorService::class.java))
    }
}

class LocationCollectorService : Service(), LocationListener {

    private var configListener: ListenerRegistration? = null
    private var requestListener: ListenerRegistration? = null
    private var remoteEnabled = false
    private var collecting = false
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundWithNotification()
        val deviceId = FamilyAuth.pairedDeviceId(this)
        if (deviceId == null || !LocationConsent.localEnabled(this) ||
            !LocationConsent.hasForegroundPermission(this)
        ) {
            stopSelf()
            return
        }
        configListener = LocationSync.listenOwnConfig(this, deviceId) { enabled ->
            remoteEnabled = enabled
            if (enabled) {
                startCollecting()
            } else {
                // Parent turned collection off: stop entirely so no
                // silent foreground service lingers.
                stopCollecting()
                stopSelf()
            }
        }
        requestListener = LocationSync.listenOwnRequest(this, deviceId) { request ->
            if (request.status == "requested") {
                answerRealtimeRequest(deviceId, request.requestedAtMs)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (remoteEnabled) startCollecting()
        return START_STICKY
    }

    override fun onDestroy() {
        configListener?.remove(); configListener = null
        requestListener?.remove(); requestListener = null
        stopCollecting()
        super.onDestroy()
    }

    private fun startCollecting() {
        if (collecting) return
        if (!LocationConsent.localEnabled(this) ||
            !LocationConsent.hasForegroundPermission(this)
        ) {
            stopSelf()
            return
        }
        val manager = getSystemService(LocationManager::class.java) ?: return
        collecting = true
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .forEach { provider ->
                try {
                    if (manager.isProviderEnabled(provider)) {
                        manager.requestLocationUpdates(
                            provider,
                            60_000L,
                            25f,
                            this,
                            Looper.getMainLooper(),
                        )
                    }
                } catch (_: SecurityException) {
                    // Permission revoked mid-run; next start re-checks.
                } catch (_: IllegalArgumentException) {
                    // Provider missing on this device.
                }
            }
        // Seed one fix now so the parent tab is not empty until the
        // first periodic upload.
        requestOneFix(source = "periodic", force = false)
    }

    private fun stopCollecting() {
        if (!collecting) return
        collecting = false
        try {
            getSystemService(LocationManager::class.java)?.removeUpdates(this)
        } catch (_: Exception) {
        }
    }

    override fun onLocationChanged(location: Location) {
        maybeUpload(location, source = "periodic", force = false)
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    private fun answerRealtimeRequest(deviceId: String, requestedAtMs: Long) {
        if (requestedAtMs <= 0L ||
            requestedAtMs <= LocationConsent.lastRequestAt(this)
        ) {
            return
        }
        LocationConsent.rememberRequest(this, requestedAtMs)
        val ageMs = System.currentTimeMillis() - requestedAtMs
        if (ageMs > LocationPolicy.REQUEST_STALE_MS) {
            LocationSync.markRequestDone(
                this, deviceId, ok = false,
                message = "요청이 오래돼 지금 위치를 보내지 않았어요.",
            )
            return
        }
        if (!remoteEnabled || !LocationConsent.localEnabled(this)) {
            LocationSync.markRequestDone(
                this, deviceId, ok = false,
                message = "위치 수집이 꺼져 있어요.",
            )
            return
        }
        requestOneFix(source = "realtime", force = true) { ok, message ->
            LocationSync.markRequestDone(this, deviceId, ok, message)
        }
    }

    private fun requestOneFix(
        source: String,
        force: Boolean,
        onDone: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        if (!LocationConsent.hasForegroundPermission(this)) {
            onDone(false, "자녀 기기 위치 권한이 꺼져 있어요.")
            return
        }
        val manager = getSystemService(LocationManager::class.java)
        if (manager == null) {
            onDone(false, "위치 서비스를 찾을 수 없어요.")
            return
        }
        val lastKnown = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        ).mapNotNull { provider ->
            try {
                manager.getLastKnownLocation(provider)
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }.maxByOrNull { it.time }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            var answered = false
            val timeout = Runnable {
                if (!answered) {
                    answered = true
                    if (lastKnown != null) {
                        maybeUpload(lastKnown, source, force, onDone)
                    } else {
                        onDone(false, "지금 위치를 찾지 못했어요.")
                    }
                }
            }
            mainHandler.postDelayed(timeout, 20_000L)
            try {
                manager.getCurrentLocation(
                    LocationManager.GPS_PROVIDER,
                    CancellationSignal(),
                    Executors.newSingleThreadExecutor(),
                ) { location ->
                    mainHandler.post {
                        if (answered) return@post
                        answered = true
                        mainHandler.removeCallbacks(timeout)
                        val fix = location ?: lastKnown
                        if (fix != null) {
                            maybeUpload(fix, source, force, onDone)
                        } else {
                            onDone(false, "지금 위치를 찾지 못했어요.")
                        }
                    }
                }
            } catch (_: SecurityException) {
                mainHandler.removeCallbacks(timeout)
                onDone(false, "자녀 기기 위치 권한이 꺼져 있어요.")
            } catch (_: IllegalArgumentException) {
                mainHandler.removeCallbacks(timeout)
                if (lastKnown != null) {
                    maybeUpload(lastKnown, source, force, onDone)
                } else {
                    onDone(false, "지금 위치를 찾지 못했어요.")
                }
            }
        } else if (lastKnown != null) {
            maybeUpload(lastKnown, source, force, onDone)
        } else {
            onDone(false, "지금 위치를 찾지 못했어요.")
        }
    }

    private fun maybeUpload(
        location: Location,
        source: String,
        force: Boolean,
        onDone: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        val deviceId = FamilyAuth.pairedDeviceId(this)
        val childIds = FamilyAuth.pairedChildIds(this)
        if (deviceId == null || childIds.isEmpty()) {
            onDone(false, "자녀 기기 연결을 확인해 주세요.")
            return
        }
        val recordedAtMs = if (location.time > 0L) {
            location.time
        } else {
            System.currentTimeMillis()
        }
        val accuracyM = if (location.hasAccuracy()) {
            location.accuracy.toDouble()
        } else {
            null
        }
        val speedKmh = if (location.hasSpeed()) {
            location.speed * 3.6
        } else {
            null
        }
        val mode = LocationPolicy.modeForSpeedKmh(speedKmh)
        if (!force) {
            val last = LocationConsent.lastFix(this)
            val should = LocationPolicy.shouldUploadPeriodic(
                lastRecordedAtMs = last?.first,
                lastLat = last?.second,
                lastLng = last?.third,
                recordedAtMs = recordedAtMs,
                lat = location.latitude,
                lng = location.longitude,
                accuracyM = accuracyM,
                mode = mode,
            )
            if (!should) {
                onDone(true, "최근 위치가 이미 올라가 있어요.")
                return
            }
        }
        LocationSync.uploadFix(
            context = this,
            deviceId = deviceId,
            childIds = childIds,
            lat = location.latitude,
            lng = location.longitude,
            accuracyM = accuracyM,
            recordedAtMs = recordedAtMs,
            source = source,
            mode = mode.name.lowercase(),
        ) { result ->
            if (result.ok) {
                LocationConsent.rememberFix(
                    this, recordedAtMs,
                    location.latitude, location.longitude, accuracyM,
                )
            }
            onDone(result.ok, result.message)
        }
    }


    private fun startForegroundWithNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "위치 공유",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "부모가 켠 위치 수집이 동작 중일 때 보여요."
                },
            )
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dapulgo_location_tint)
            .setContentTitle("다풀고 위치 공유 중")
            .setContentText("부모가 켠 위치 수집이 동작 중이에요.")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "location_sharing"
        private const val NOTIFICATION_ID = 7101
    }
}
