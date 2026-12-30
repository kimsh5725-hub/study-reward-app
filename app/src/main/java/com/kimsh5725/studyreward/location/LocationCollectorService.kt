package com.kimsh5725.studyreward.location

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.firebase.firestore.ListenerRegistration
import com.kimsh5725.studyreward.domain.LocationPolicy
import com.kimsh5725.studyreward.guard.ActiveProfileResolver
import com.kimsh5725.studyreward.guard.GuardState
import com.kimsh5725.studyreward.guard.RemainingTimeNotification
import com.kimsh5725.studyreward.guard.UsageMeter
import com.kimsh5725.studyreward.sync.FamilyAuth
import com.kimsh5725.studyreward.sync.FirebaseSync
import com.kimsh5725.studyreward.sync.LocationSync
import java.util.concurrent.Executor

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
    private const val KEY_STOP_SAMPLES = "stop_samples"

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

    /**
     * Consecutive recorded stop points (RouteRules stop
     * hysteresis): the recording interval stays 2m until this
     * reaches LocationPolicy.STOP_SAMPLES, then settles to 15m.
     */
    fun stopSamples(context: Context): Int =
        prefs(context).getInt(KEY_STOP_SAMPLES, 0)

    fun rememberMode(context: Context, mode: LocationPolicy.Mode) {
        val next = if (mode == LocationPolicy.Mode.STOP) {
            stopSamples(context) + 1
        } else {
            0
        }
        prefs(context).edit().putInt(KEY_STOP_SAMPLES, next).apply()
    }

    fun lastRequestAt(context: Context): Long =
        prefs(context).getLong(KEY_LAST_REQUEST_AT, 0L)

    // Stage 2 place state, per place+child: seeded on first sight
    // (no alert), then flipped only by a recorded enter/exit event.
    private fun placeKey(placeId: String, childId: String) =
        "place_state_${placeId}_$childId"

    fun placeInside(
        context: Context,
        placeId: String,
        childId: String,
    ): Boolean? {
        val value = prefs(context).getString(placeKey(placeId, childId), null)
            ?: return null
        return value.startsWith("inside")
    }

    fun placeLastEventAt(
        context: Context,
        placeId: String,
        childId: String,
    ): Long = prefs(context)
        .getString(placeKey(placeId, childId), null)
        ?.substringAfter(':', "0")?.toLongOrNull() ?: 0L

    // Unconfirmed weak-fix crossing per place+child, waiting
    // for a second agreeing fix (LocationPolicy.placeDecision).
    private fun placePendingKey(placeId: String, childId: String) =
        "place_pending_${placeId}_$childId"

    fun placePending(
        context: Context,
        placeId: String,
        childId: String,
    ): Triple<LocationPolicy.PlaceTransition?, Int, Long> {
        val raw = prefs(context)
            .getString(placePendingKey(placeId, childId), null)
            ?: return Triple(null, 0, 0L)
        val parts = raw.split(":")
        val transition = when (parts.getOrNull(0)) {
            "enter" -> LocationPolicy.PlaceTransition.ENTER
            "exit" -> LocationPolicy.PlaceTransition.EXIT
            else -> null
        }
        return Triple(
            transition,
            parts.getOrNull(1)?.toIntOrNull() ?: 0,
            parts.getOrNull(2)?.toLongOrNull() ?: 0L,
        )
    }

    fun rememberPlacePending(
        context: Context,
        placeId: String,
        childId: String,
        pending: LocationPolicy.PlaceTransition?,
        count: Int,
        sinceMs: Long,
    ) {
        val editor = prefs(context).edit()
        if (pending == null) {
            editor.remove(placePendingKey(placeId, childId))
        } else {
            val name = if (
                pending == LocationPolicy.PlaceTransition.ENTER
            ) {
                "enter"
            } else {
                "exit"
            }
            editor.putString(
                placePendingKey(placeId, childId),
                "$name:$count:$sinceMs",
            )
        }
        editor.apply()
    }

    fun rememberPlaceState(
        context: Context,
        placeId: String,
        childId: String,
        inside: Boolean,
        eventAtMs: Long,
    ) {
        prefs(context).edit().putString(
            placeKey(placeId, childId),
            (if (inside) "inside" else "outside") + ":" + eventAtMs,
        ).apply()
    }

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
    private var placesListener: ListenerRegistration? = null
    private var places: List<LocationSync.Place> = emptyList()
    private var remoteEnabled = false
    // Parent-picked collection settings (동선 base interval +
    // battery-based stretch); defaults until the first config
    // snapshot lands.
    private var collectionSettings =
        LocationPolicy.CollectionSettings()
    // L10: config 첫 스냅샷 전에는 remoteEnabled 기본값(false)으로
    // 실시간 요청을 실패 처리하지 않고 보류한다.
    private var configLoaded = false
    private var pendingRequestAtMs: Long = 0L
    private val timeouts = mutableSetOf<Runnable>()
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
        configListener = LocationSync.listenOwnConfig(this, deviceId) { config ->
            val first = !configLoaded
            configLoaded = true
            remoteEnabled = config.enabled
            collectionSettings = config.settings
            val enabled = config.enabled
            if (enabled) {
                startCollecting()
                if (first && pendingRequestAtMs > 0L) {
                    val at = pendingRequestAtMs
                    pendingRequestAtMs = 0L
                    answerRealtimeRequest(deviceId, at)
                }
            } else {
                if (first && pendingRequestAtMs > 0L) {
                    pendingRequestAtMs = 0L
                    LocationSync.markRequestDone(
                        this, deviceId, ok = false,
                        message = "위치 수집이 꺼져 있어요.",
                    )
                }
                // Parent turned collection off: stop entirely so no
                // silent foreground service lingers.
                stopCollecting()
                stopSelf()
            }
        }
        requestListener = LocationSync.listenOwnRequest(this, deviceId) { request ->
            if (request.status == "requested") {
                if (!configLoaded) {
                    // 보류: rememberRequest로 소비하지 않는다.
                    pendingRequestAtMs = request.requestedAtMs
                } else {
                    answerRealtimeRequest(deviceId, request.requestedAtMs)
                }
            }
        }
        // Stage 2: common places this device evaluates on each fix.
        placesListener = LocationSync.listenPlaces(this) { updated ->
            places = updated
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (remoteEnabled) startCollecting()
        return START_STICKY
    }

    override fun onDestroy() {
        // #251: merged notification drops the 위치 공유 중 line;
        // refresh so the shade text follows immediately. Guarded:
        // refresh() no-ops without a paired profile.
        RemainingTimeNotification.setLocationSharing(this, false)
        try {
            RemainingTimeNotification.refresh(this)
        } catch (_: Exception) {
        }
        // L10: 종료 뒤 20초 타이머가 maybeUpload를 돌리지 않게 해제.
        timeouts.forEach { mainHandler.removeCallbacks(it) }
        timeouts.clear()
        mainHandler.removeCallbacksAndMessages(null)
        configListener?.remove(); configListener = null
        requestListener?.remove(); requestListener = null
        placesListener?.remove(); placesListener = null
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
            .forEach { provider -> registerProvider(manager, provider) }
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

    override fun onProviderEnabled(provider: String) {
        // GPS/network turned back on mid-run: startCollecting only
        // registers providers that were enabled at service start,
        // so re-register here or collection stays silent until a
        // restart. Same listener+provider replaces, never dupes.
        if (!collecting || !remoteEnabled) return
        val manager = getSystemService(LocationManager::class.java) ?: return
        registerProvider(manager, provider)
        requestOneFix(source = "periodic", force = false)
    }

    private fun registerProvider(manager: LocationManager, provider: String) {
        try {
            // Register even while the provider is off: Android only
            // delivers onProviderEnabled to registered listeners,
            // so gating on isProviderEnabled would lose the
            // turn-back-on recovery entirely.
            // 동선 모양이 나오게 30초·10m로 받는다. 기록 간격은
            // 동선과 같은 정책이 따로 거른다: 체류는 부모가 고른
            // 기본 주기(10/15/20/30/60분, 정지 확정 전 2분)·
            // 도보 2분·차량 1분·충전 중 차량 30초이며, 배터리
            // 잔량이 기준 이하(비충전)면 기본 주기가 늘어난다.
            // 받는 빈도가 곧 기록 빈도는 아니다.
            manager.requestLocationUpdates(
                provider,
                30_000L,
                10f,
                this,
                Looper.getMainLooper(),
            )
        } catch (_: SecurityException) {
            // Permission revoked mid-run; next start re-checks.
        } catch (_: IllegalArgumentException) {
            // Provider missing on this device.
        }
    }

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
            // Ask GPS and network together: indoors GPS alone often
            // times out while network fixes quickly. First non-null
            // fix wins; the rest are cancelled. Callbacks run on
            // the main handler, so no per-call executor thread is
            // created (or leaked).
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
            ).filter { provider ->
                try {
                    manager.isProviderEnabled(provider)
                } catch (_: IllegalArgumentException) {
                    false
                }
            }
            if (providers.isEmpty()) {
                if (lastKnown != null) {
                    maybeUpload(lastKnown, source, force, onDone)
                } else {
                    onDone(false, "지금 위치를 찾지 못했어요.")
                }
                return
            }
            var answered = false
            var pending = providers.size
            // A fast NETWORK fix must not cancel a pending GPS
            // fix (2026-12-30 jumped coordinates): hold it and
            // let GPS win, unless the network fix is accurate
            // enough on its own or GPS never answers.
            var heldNetworkFix: Location? = null
            val signals = providers.map { CancellationSignal() }
            fun finish(fix: Location?) {
                if (answered) return
                answered = true
                timeouts.removeAll { runnable ->
                    mainHandler.removeCallbacks(runnable)
                    true
                }
                signals.forEach { it.cancel() }
                val chosen = fix ?: lastKnown
                if (chosen != null) {
                    maybeUpload(chosen, source, force, onDone)
                } else {
                    onDone(false, "지금 위치를 찾지 못했어요.")
                }
            }
            val timeout = Runnable { finish(heldNetworkFix) }
            timeouts += timeout
            mainHandler.postDelayed(timeout, 20_000L)
            val mainExecutor = Executor { runnable ->
                mainHandler.post(runnable)
            }
            providers.forEachIndexed { index, provider ->
                try {
                    manager.getCurrentLocation(
                        provider,
                        signals[index],
                        mainExecutor,
                    ) { location ->
                        if (!answered) {
                        val isGps = provider ==
                            LocationManager.GPS_PROVIDER
                        val accurateEnough = location != null &&
                            location.hasAccuracy() &&
                            location.accuracy <= 25f
                        if (location != null &&
                            (isGps || accurateEnough ||
                                LocationManager.GPS_PROVIDER
                                !in providers)
                        ) {
                            mainHandler.removeCallbacks(timeout)
                            finish(location)
                        } else {
                            if (location != null) {
                                heldNetworkFix = location
                            }
                            if (--pending <= 0) {
                                mainHandler.removeCallbacks(timeout)
                                finish(heldNetworkFix)
                            }
                        }
                        }
                    }
                } catch (_: SecurityException) {
                    mainHandler.removeCallbacks(timeout)
                    if (!answered) {
                        answered = true
                        signals.forEach { it.cancel() }
                        onDone(false, "자녀 기기 위치 권한이 꺼져 있어요.")
                    }
                } catch (_: IllegalArgumentException) {
                    if (--pending <= 0 && !answered) {
                        mainHandler.removeCallbacks(timeout)
                        finish(null)
                    }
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
        // Stale fixes (old lastKnown, delayed callbacks) must
        // not be recorded as if they were now: they drew the
        // route at a place the child had already left.
        val fixAgeMs = System.currentTimeMillis() - recordedAtMs
        val maxAgeMs = if (force) 2 * 60_000L else 5 * 60_000L
        if (fixAgeMs > maxAgeMs) {
            onDone(false, "오래된 위치라 기록하지 않았어요.")
            return
        }
        // Jump guard: an implausibly fast single fix with weak
        // accuracy (or a network fix) is indoor scatter, not
        // travel. Accurate GPS fixes always pass.
        val prevFix = LocationConsent.lastFix(this)
        if (prevFix != null) {
            val elapsedMs = recordedAtMs - prevFix.first
            val jumpM = LocationPolicy.distanceM(
                prevFix.second, prevFix.third,
                location.latitude, location.longitude,
            )
            val weakFix = accuracyM == null ||
                accuracyM > 25.0 ||
                location.provider ==
                LocationManager.NETWORK_PROVIDER
            if (weakFix && elapsedMs in 1..(10 * 60_000L) &&
                jumpM > 300.0 &&
                jumpM / (elapsedMs / 1000.0) * 3.6 > 120.0
            ) {
                onDone(true, "튀는 좌표라 기록하지 않았어요.")
                return
            }
        }
        if (remoteEnabled) {
            evaluatePlaces(
                deviceId, childIds, location.latitude,
                location.longitude, accuracyM, location.provider,
                recordedAtMs,
            )
        }
        // RouteRules: mode from average speed since the last
        // recorded point and whether it left the 80m stay radius
        // (동선 does not judge by GPS speed; 다풀고 has no step
        // sensor, so this is its unknown-steps path).
        val lastFix = LocationConsent.lastFix(this)
        val mode = LocationPolicy.resolveMode(
            gpsSpeedKmh = speedKmh,
            displacementM = if (lastFix != null) {
                LocationPolicy.distanceM(
                    lastFix.second, lastFix.third,
                    location.latitude, location.longitude,
                )
            } else {
                0.0
            },
            elapsedMs = if (lastFix != null) {
                recordedAtMs - lastFix.first
            } else {
                0L
            },
            accuracyM = accuracyM,
            lastAccuracyM = LocationConsent.lastAccuracy(this),
        )
        if (!force) {
            val last = lastFix
            val should = LocationPolicy.shouldUploadPeriodic(
                lastRecordedAtMs = last?.first,
                lastLat = last?.second,
                lastLng = last?.third,
                recordedAtMs = recordedAtMs,
                lat = location.latitude,
                lng = location.longitude,
                accuracyM = accuracyM,
                mode = mode,
                lastAccuracyM = LocationConsent.lastAccuracy(this),
                charging = isCharging(),
                stopSamples = LocationConsent.stopSamples(this),
                baseIntervalMinutes = collectionSettings
                    .effectiveIntervalMinutes(
                        batteryLevelPercent(), isCharging(),
                    ),
            )
            if (!should) {
                onDone(true, "최근 위치가 이미 올라가 있어요.")
                return
            }
        }
        // 실시간 요청이라도 정확도 100m 초과 점은 동선 기록에
        // 남기지 않는다. 마지막 위치 표시만 갱신한다.
        val recordPoint = accuracyM == null ||
            accuracyM <= LocationPolicy.MAX_ACCURACY_M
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
            provider = location.provider,
            recordPoint = recordPoint,
        ) { result ->
            if (result.ok && recordPoint) {
                LocationConsent.rememberMode(this, mode)
                LocationConsent.rememberFix(
                    this, recordedAtMs,
                    location.latitude, location.longitude, accuracyM,
                )
            }
            onDone(result.ok, result.message)
        }
    }


    /** Battery percent for the parent-home device card. */
    private fun batteryLevelPercent(): Int? {
        val battery = registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        ) ?: return null
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return null
        return (level * 100 / scale).coerceIn(0, 100)
    }

    /** RouteRules charging branch: car + charging records 30s. */
    private fun isCharging(): Boolean {
        val battery = registerReceiver(
            null,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        ) ?: return false
        val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    /**
     * Stage 2 geofence evaluation on this device (no Play Services
     * dependency): each fix is checked against the common places
     * whose alerts include a child linked to this device. State is
     * seeded silently on first sight; later crossings upload one
     * enter/exit event per child. Stale fixes never alert.
     */
    private fun evaluatePlaces(
        deviceId: String,
        childIds: List<String>,
        lat: Double,
        lng: Double,
        accuracyM: Double?,
        provider: String?,
        recordedAtMs: Long,
    ) {
        if (places.isEmpty()) return
        val ageMs = System.currentTimeMillis() - recordedAtMs
        if (ageMs > LocationPolicy.PLACE_FIX_MAX_AGE_MS) return
        if (accuracyM != null && accuracyM > LocationPolicy.MAX_ACCURACY_M) {
            return
        }
        places.forEach { place ->
            val distanceM = LocationPolicy.distanceM(
                place.lat, place.lng, lat, lng,
            )
            // 가족 장소는 연결된 모든 자녀를 함께 본다 (방향이
            // 꺼진 경우만 제외 — LocationPolicy.placeAlertChildIds).
            val enterIds = LocationPolicy.placeAlertChildIds(
                place.familyPlace, place.alertEnterChildIds, childIds,
            )
            val exitIds = LocationPolicy.placeAlertChildIds(
                place.familyPlace, place.alertExitChildIds, childIds,
            )
            childIds.filter {
                it in enterIds || it in exitIds
            }.forEach { childId ->
                    val wasInside =
                        LocationConsent.placeInside(this, place.id, childId)
                    if (wasInside == null) {
                        LocationConsent.rememberPlaceState(
                            this, place.id, childId,
                            LocationPolicy.placeInside(
                                distanceM, place.radiusM,
                            ),
                            eventAtMs = 0L,
                        )
                        return@forEach
                    }
                    // One weak fix never flips a place: it
                    // only arms a pending that a second
                    // agreeing fix must confirm.
                    val (pending, pendingCount, pendingSince) =
                        LocationConsent.placePending(
                            this, place.id, childId,
                        )
                    val decision = LocationPolicy.placeDecision(
                        wasInside = wasInside,
                        distanceToPlaceM = distanceM,
                        radiusM = place.radiusM,
                        accuracyM = accuracyM,
                        provider = provider,
                        lastEventAtMs = LocationConsent.placeLastEventAt(
                            this, place.id, childId,
                        ),
                        recordedAtMs = recordedAtMs,
                        pending = pending,
                        pendingCount = pendingCount,
                        pendingSinceMs = pendingSince,
                    )
                    LocationConsent.rememberPlacePending(
                        this, place.id, childId,
                        decision.pending, decision.pendingCount,
                        decision.pendingSinceMs,
                    )
                    val transition = decision.transition
                        ?: return@forEach
                    val nowInside =
                        transition == LocationPolicy.PlaceTransition.ENTER
                    // Flip state first so a retry of the same fix
                    // cannot double-alert; the event upload itself
                    // is best-effort like route points.
                    LocationConsent.rememberPlaceState(
                        this, place.id, childId, nowInside, recordedAtMs,
                    )
                    // L16: 상태는 항상 뒤집되, 알림은 방향별로 켠
                    // 경우에만 올린다.
                    val alertOn = if (nowInside) {
                        childId in enterIds
                    } else {
                        childId in exitIds
                    }
                    if (!alertOn) return@forEach
                    LocationSync.uploadPlaceEvent(
                        context = this,
                        deviceId = deviceId,
                        childId = childId,
                        place = place,
                        type = if (nowInside) "enter" else "exit",
                        lat = lat,
                        lng = lng,
                        accuracyM = accuracyM,
                        recordedAtMs = recordedAtMs,
                    )
                }
        }
    }

    private fun startForegroundWithNotification() {
        // #251 choice ② (2026-12-28): no separate location
        // notification. The foreground service rides the
        // remaining-time notification (same id + builder), whose
        // text gains a 위치 공유 중 line while collecting; the
        // guard tick keeps the countdown fresh via notify() on
        // the same id, which keeps the FGS notification in place.
        RemainingTimeNotification.setLocationSharing(this, true)
        val profile = ActiveProfileResolver.resolve(this)
        val totalSec = if (profile != null) {
            try {
                val snap = UsageMeter.snapshot(this)
                UsageMeter.displayRemainingSec(
                    snap, profile.childId, profile.deviceId,
                    GuardState.meterRemainderSec(this),
                )
            } catch (_: Exception) {
                0
            }
        } else {
            0
        }
        val notification = RemainingTimeNotification.build(
            this, totalSec, GuardState.isLocked(this),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                RemainingTimeNotification.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } else {
            startForeground(
                RemainingTimeNotification.NOTIFICATION_ID,
                notification,
            )
        }
    }

    companion object {
        // #251: the old location_sharing / location_sharing_min
        // channels are deleted by RemainingTimeNotification.build
        // when the merged notification is first built.
    }
}