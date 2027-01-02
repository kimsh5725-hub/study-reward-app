package com.kimsh5725.studyreward.sync

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.kimsh5725.studyreward.domain.LocationPolicy
import java.util.UUID

/**
 * Location storage (stage 1 2026-12-25, stage 2 places same day).
 *
 * families/{familyId}/
 *   locationConfig/{deviceId}   parent on/off per device (default off)
 *   locationRequests/{deviceId} parent realtime request / child ack
 *   locationLatest/{deviceId}   newest fix per device
 *   locationPoints/{pointId}
 dated route points, one per linked child
 *   locationPlaces/{placeId}
 common places (집·학교·학원), parent CRUD;
 *
 alertChildIds = children alerted per place;
 *
 familyPlace = every child together and
 *
 both parents alerted (2026-12-26)
 *   locationEvents/{eventId}
 enter/exit events written by the child
 *
 device, read by parents for alerts
 *
 * Rules keep route/event reads parent-only; a bound child device may
 * write only its own latest/points/events and read its own
 * config/request plus the common places it must evaluate.
 */
object LocationSync {

    data class Result(val ok: Boolean, val message: String)

    /**
     * locationConfig/{deviceId}: parent on/off plus the
     * collection settings (동선 base interval + battery-based
     * stretch, 2026-12-27). Old documents carry only
     * [enabled]; the settings fall back to the defaults.
     */
    data class Config(
        val enabled: Boolean = false,
        val settings: LocationPolicy.CollectionSettings =
            LocationPolicy.CollectionSettings(),
    )

    data class Point(
        val id: String,
        val childId: String,
        val deviceId: String,
        val dayKey: String,
        val lat: Double,
        val lng: Double,
        val accuracyM: Double?,
        val recordedAtMs: Long,
        val source: String,
        val mode: String,
        val provider: String? = null,
    )

    data class Latest(
        val deviceId: String,
        val childIds: List<String>,
        val lat: Double,
        val lng: Double,
        val accuracyM: Double?,
        val recordedAtMs: Long,
        val source: String,
        val mode: String,
        // 자녀 기기 배터리 (2026-12-26 홈 기기 정보 카드).
        // 위치와 함께 올라오며, 구버전 자녀 앱은 보내지 않는다.
        val batteryLevel: Int? = null,
        val batteryCharging: Boolean = false,
        val provider: String? = null,
    )

    data class Place(
        val id: String,
        val name: String,
        val lat: Double,
        val lng: Double,
        val radiusM: Int,
        val alertChildIds: List<String>,
        // L16: 입문/출문 분리. 구버전 문서에는 없어서
        // alertChildIds를 양쪽 기본값으로 쓴다.
        val alertEnterChildIds: List<String> = alertChildIds,
        val alertExitChildIds: List<String> = alertChildIds,
        // 가족 장소 (2026-12-26): added for every child together;
        // enter/exit lists hold all children while the direction
        // is on, empty while off. Old documents have no field.
        val familyPlace: Boolean = false,
        // 알림 요일·시간 고급설정 (2026-12-28): 기본은 매일
        // 24시간(enabled=false). 켜면 고른 요일·시간에만
        // 알림이 가고, 시간대 밖 출입은 기록만 남는다.
        // 구버전 문서에는 없어서 기본값으로 떨어진다.
        val alertScheduleEnabled: Boolean = false,
        val alertScheduleDays: List<Int> =
            LocationPolicy.WEEKDAYS.sorted(),
        val alertScheduleStartMinute: Int = 12 * 60,
        val alertScheduleEndMinute: Int = 22 * 60,
    ) {
        val alertSchedule: LocationPolicy.PlaceAlertSchedule
            get() = LocationPolicy.PlaceAlertSchedule(
                enabled = alertScheduleEnabled,
                days = alertScheduleDays.toSet(),
                startMinute = alertScheduleStartMinute,
                endMinute = alertScheduleEndMinute,
            )
    }

    data class PlaceEvent(
        val id: String,
        val childId: String,
        val deviceId: String,
        val placeId: String,
        val placeName: String,
        val type: String,
        val recordedAtMs: Long,
        val familyPlace: Boolean = false,
        // 알림 시간대 밖 출입 (2026-12-28): 기록은 남기되
        // 부모 알림은 보내지 않는다. 구버전 이벤트는 false.
        val alertSuppressed: Boolean = false,
        // Fix accuracy at the crossing, for hiding recorded
        // jumped-fix exit/enter pairs in the list.
        val accuracyM: Double? = null,
    )

    data class RequestState(
        val status: String,
        val requestedAtMs: Long,
        val requestedByName: String,
        val respondedAtMs: Long,
        val message: String,
    )

    private fun familyDoc(context: Context) =
        FirebaseSync.familyId(context)?.let { familyId ->
            FirebaseFirestore.getInstance()
                .collection("families").document(familyId)
        }

    private fun configDoc(context: Context, deviceId: String) =
        familyDoc(context)?.collection("locationConfig")?.document(deviceId)

    private fun requestDoc(context: Context, deviceId: String) =
        familyDoc(context)?.collection("locationRequests")?.document(deviceId)

    private fun latestDoc(context: Context, deviceId: String) =
        familyDoc(context)?.collection("locationLatest")?.document(deviceId)

    private fun points(context: Context) =
        familyDoc(context)?.collection("locationPoints")

    private fun places(context: Context) =
        familyDoc(context)?.collection("locationPlaces")

    private fun events(context: Context) =
        familyDoc(context)?.collection("locationEvents")

    // v0.10.230: route reads were the location tab's repeat
    // cost. A past day's points do not change (except a late
    // backlog upload), yet every screen open / carry-over walk
    // re-read the whole day (up to 1,000 docs), and today's
    // whole day was re-read on every refresh burst. Cache per
    // child+day for the process lifetime: today briefly (a new
    // latest fix invalidates it in listenLatest, so a genuinely
    // new point still refetches at once), yesterday longer
    // (late uploads still land within the half hour), older
    // days longest. Identical in-flight reads coalesce.
    private data class RouteCacheEntry(
        val fetchedAtMs: Long,
        val points: List<Point>,
    )

    private val routeCache = mutableMapOf<String, RouteCacheEntry>()
    private val routeWaiters =
        mutableMapOf<String, MutableList<(List<Point>?, String?) -> Unit>>()

    private fun routeCacheTtlMs(dayKey: String, todayKey: String): Long =
        when {
            dayKey >= todayKey -> 5 * 60_000L
            // Yesterday: a device that was offline overnight can
            // still upload yesterday's points this morning.
            dayKey >= LocationPolicy.dayKey(
                System.currentTimeMillis() - 2 * 24 * 60 * 60_000L,
            ) -> 30 * 60_000L
            else -> 6 * 60 * 60_000L
        }

    // ---------- parent: config / realtime request ----------


    fun fetchEnabled(
        context: Context,
        deviceId: String,
        onDone: (Boolean?) -> Unit,
    ) {
        fetchConfig(context, deviceId) { config ->
            onDone(config?.enabled)
        }
    }

    fun fetchConfig(
        context: Context,
        deviceId: String,
        onDone: (Config?) -> Unit,
    ) {
        val ref = configDoc(context, deviceId)
        if (ref == null || FirebaseSync.quotaBackedOff(context)) {
            onDone(null)
            return
        }
        FirebaseSync.countReads(context, 1, "location")
        ref.get()
            .addOnSuccessListener { snap -> onDone(parseConfig(snap)) }
            .addOnFailureListener { e ->
                FirebaseSync.noteQuotaFailure(context, e)
                onDone(null)
            }
    }

    fun setEnabled(
        context: Context,
        deviceId: String,
        enabled: Boolean,
        onDone: (Result) -> Unit,
    ) {
        // Keep the stored collection settings: toggling
        // collection must not reset the interval/battery
        // choices back to the defaults.
        fetchConfig(context, deviceId) { current ->
            setConfig(
                context, deviceId,
                Config(
                    enabled = enabled,
                    settings = current?.settings
                        ?: LocationPolicy.CollectionSettings(),
                ),
            ) { result ->
                onDone(
                    if (result.ok) {
                        Result(
                            true,
                            if (enabled) {
                                "위치 수집을 켰어요. 자녀 기기에서도 " +
                                    "위치 권한 허용이 필요해요."
                            } else {
                                "위치 수집을 껐어요."
                            },
                        )
                    } else {
                        result
                    },
                )
            }
        }
    }

    fun setConfig(
        context: Context,
        deviceId: String,
        config: Config,
        onDone: (Result) -> Unit,
    ) {
        val ref = configDoc(context, deviceId)
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (ref == null || uid == null || !FamilyAuth.isParentSignedIn(context)) {
            onDone(Result(false, "부모 Google 로그인과 가족 연결이 먼저 필요해요."))
            return
        }
        val settings = config.settings.normalized()
        ref.set(
            mapOf<String, Any>(
                "deviceId" to deviceId,
                "enabled" to config.enabled,
                "intervalMinutes" to settings.intervalMinutes,
                "batterySaverEnabled" to settings.batterySaverEnabled,
                "lowBatteryThresholdPercent" to
                    settings.lowBatteryThresholdPercent,
                "lowBatteryIntervalMinutes" to
                    settings.lowBatteryIntervalMinutes,
                "updatedByUid" to uid,
                "updatedAtMs" to System.currentTimeMillis(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).addOnSuccessListener {
            onDone(Result(true, "위치 설정을 저장했어요."))
        }.addOnFailureListener { e ->
            onDone(Result(false, "저장하지 못했어요. ${e.message ?: "네트워크를 확인해 주세요."}"))
        }
    }

    private fun parseConfig(snap: DocumentSnapshot?): Config {
        if (snap == null || !snap.exists()) return Config()
        return Config(
            enabled = snap.getBoolean("enabled") ?: false,
            settings = LocationPolicy.CollectionSettings(
                intervalMinutes = snap.getLong("intervalMinutes")
                    ?.toInt()
                    ?: LocationPolicy.DEFAULT_INTERVAL_MINUTES,
                batterySaverEnabled =
                    snap.getBoolean("batterySaverEnabled") ?: false,
                lowBatteryThresholdPercent =
                    snap.getLong("lowBatteryThresholdPercent")?.toInt()
                        ?: LocationPolicy.DEFAULT_LOW_BATTERY_THRESHOLD,
                lowBatteryIntervalMinutes =
                    snap.getLong("lowBatteryIntervalMinutes")?.toInt()
                        ?: LocationPolicy
                            .DEFAULT_LOW_BATTERY_INTERVAL_MINUTES,
            ).normalized(),
        )
    }

    fun requestRealtime(
        context: Context,
        deviceId: String,
        onDone: (Result) -> Unit,
    ) {
        val ref = requestDoc(context, deviceId)
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (ref == null || uid == null || !FamilyAuth.isParentSignedIn(context)) {
            onDone(Result(false, "부모 Google 로그인과 가족 연결이 먼저 필요해요."))
            return
        }
        ref.set(
            mapOf<String, Any>(
                "deviceId" to deviceId,
                "status" to "requested",
                "requestedAtMs" to System.currentTimeMillis(),
                "requestedByUid" to uid,
                "requestedByName" to
                    (FamilyAuth.parentDisplayName(context) ?: "부모님").take(40),
                "respondedAtMs" to 0L,
                "message" to "",
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).addOnSuccessListener {
            onDone(Result(true, "실시간 위치를 요청했어요."))
        }.addOnFailureListener { e ->
            onDone(Result(false, "요청하지 못했어요. ${e.message ?: "네트워크를 확인해 주세요."}"))
        }
    }

    // v0.10.223: location listeners/reads here are user-facing
    // or essential (parent screen latest/request/route/events/
    // places/config, child own config/request), so only a real
    // Firestore 429 backoff may block them. The local hard-cap
    // estimate (nonEssentialQuotaBlocked) blanked the parent
    // screen and deafened the child realtime-request listener
    // (2027-01-02 reports). Only cleanupOldPoints stays gated.
    fun listenRequest(
        context: Context,
        deviceId: String,
        onState: (RequestState?) -> Unit,
    ): ListenerRegistration? {
        if (FirebaseSync.quotaBackedOff(context)) return null
        val ref = requestDoc(context, deviceId) ?: return null
        return ref.addSnapshotListener { snap, error ->
            if (error != null) {
                FirebaseSync.noteQuotaFailure(context, error)
                return@addSnapshotListener
            }
            if (snap != null) FirebaseSync.countReads(context, 1, "location")
            if (snap == null || !snap.exists()) {
                onState(null)
            } else {
                onState(
                    RequestState(
                        status = snap.getString("status") ?: "",
                        requestedAtMs = snap.getLong("requestedAtMs") ?: 0L,
                        requestedByName = snap.getString("requestedByName") ?: "",
                        respondedAtMs = snap.getLong("respondedAtMs") ?: 0L,
                        message = snap.getString("message") ?: "",
                    ),
                )
            }
        }
    }

    fun listenLatest(
        context: Context,
        deviceId: String,
        onLatest: (Latest?) -> Unit,
    ): ListenerRegistration? {
        if (FirebaseSync.quotaBackedOff(context)) return null
        val ref = latestDoc(context, deviceId) ?: return null
        return ref.addSnapshotListener { snap, error ->
            if (error != null) {
                FirebaseSync.noteQuotaFailure(context, error)
                return@addSnapshotListener
            }
            if (snap != null && !snap.metadata.isFromCache) {
                FirebaseSync.countReads(context, 1, "location")
            }
            val latest = snap?.takeIf { it.exists() }
                ?.let { parseLatest(it) }
            if (latest != null) {
                // A fix newer than anything in today's cached
                // route means the route gained a point: drop the
                // cache so the next fetchRoute really reads.
                val todayKey = LocationPolicy.dayKey(
                    System.currentTimeMillis(),
                )
                synchronized(routeCache) {
                    val stale = routeCache.keys.filter { key ->
                        key.endsWith(":$todayKey") &&
                            latest.childIds.any { childId ->
                                key.contains(":$childId:")
                            } &&
                            (routeCache[key]?.points
                                ?.maxOfOrNull { it.recordedAtMs }
                                ?: 0L) < latest.recordedAtMs
                    }
                    stale.forEach { routeCache.remove(it) }
                }
            }
            onLatest(latest)
        }
    }

    fun fetchRoute(
        context: Context,
        childId: String,
        dayKey: String,
        onDone: (List<Point>?, String?) -> Unit,
    ) {
        val ref = points(context)
        if (ref == null) {
            onDone(null, "가족 연결이 필요해요.")
            return
        }
        val cacheKey =
            "${FirebaseSync.familyId(context)}:$childId:$dayKey"
        val todayKey = LocationPolicy.dayKey(System.currentTimeMillis())
        synchronized(routeCache) {
            val cached = routeCache[cacheKey]
            if (cached != null &&
                System.currentTimeMillis() - cached.fetchedAtMs <
                routeCacheTtlMs(dayKey, todayKey)
            ) {
                onDone(cached.points, null)
                return
            }
            val waiters = routeWaiters[cacheKey]
            if (waiters != null) {
                waiters += onDone
                return
            }
            routeWaiters[cacheKey] = mutableListOf(onDone)
        }
        fun deliver(points: List<Point>?, error: String?) {
            val waiters = synchronized(routeCache) {
                if (points != null) {
                    routeCache[cacheKey] = RouteCacheEntry(
                        System.currentTimeMillis(), points,
                    )
                }
                routeWaiters.remove(cacheKey) ?: emptyList()
            }
            waiters.forEach { it(points, error) }
        }
        if (FirebaseSync.quotaBackedOff(context)) {
            deliver(
                null,
                "서버 사용량 한도에 걸려 위치 기록을 잠시 불러올 수 없어요.",
            )
            return
        }
        ref.whereEqualTo("childId", childId)
            .whereEqualTo("dayKey", dayKey)
            .limit(1000)
            .get()
            .addOnSuccessListener { snap ->
                FirebaseSync.countReads(
                    context,
                    maxOf(1, snap.documents.size), "location",
                )
                deliver(
                    snap.documents.mapNotNull { parsePoint(it) }
                        .sortedBy { it.recordedAtMs },
                    null,
                )
            }
            .addOnFailureListener { e ->
                FirebaseSync.noteQuotaFailure(context, e)
                deliver(null, e.message ?: "위치 기록을 불러오지 못했어요.")
            }
    }

    /**
     * Best-effort 30-day retention cleanup when a parent opens
     * the tab. v0.10.230: at most once a day per device -- it
     * ran on every tab open, and the empty query still bills
     * the 1-read minimum each time. A full page (100 deleted)
     * does not arm the throttle, so a backlog keeps draining
     * on later opens.
     */
    fun cleanupOldPoints(context: Context) {
        if (FirebaseSync.nonEssentialQuotaBlocked(context)) return
        if (!FamilyAuth.isParentSignedIn(context)) return
        val prefs = context.getSharedPreferences(
            "location_sync", Context.MODE_PRIVATE,
        )
        val lastCleanupMs = prefs.getLong("cleanup_points_ms", 0L)
        if (System.currentTimeMillis() - lastCleanupMs <
            24 * 60 * 60_000L
        ) {
            return
        }
        val ref = points(context) ?: return
        ref.whereLessThan(
            "recordedAtMs",
            LocationPolicy.retentionCutoffMs(System.currentTimeMillis()),
        ).limit(100).get()
            .addOnSuccessListener { snap ->
                FirebaseSync.countReads(
                    context,
                    maxOf(1, snap.documents.size), "location",
                )
                snap.documents.forEach { it.reference.delete() }
                if (snap.documents.size < 100) {
                    prefs.edit()
                        .putLong(
                            "cleanup_points_ms",
                            System.currentTimeMillis(),
                        )
                        .apply()
                }
            }
            .addOnFailureListener { e ->
                FirebaseSync.noteQuotaFailure(context, e)
            }
    }

    // ---------- places / enter-exit events (stage 2) ----------

    /** Live common places; parents manage them, child devices read. */
    fun listenPlaces(
        context: Context,
        onPlaces: (List<Place>) -> Unit,
    ): ListenerRegistration? {
        if (FirebaseSync.quotaBackedOff(context)) return null
        val ref = places(context) ?: return null
        return ref.limit(50).addSnapshotListener { snap, error ->
            if (error != null) {
                    FirebaseSync.noteQuotaFailure(context, error)
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                FirebaseSync.countReads(
                    context, snap.documentChanges.size, "location",
                )
            onPlaces(
                snap.documents.mapNotNull { parsePlace(it) }
                    .sortedBy { it.name },
            )
        }
    }

    fun savePlace(
        context: Context,
        placeId: String?,
        name: String,
        lat: Double,
        lng: Double,
        radiusM: Int,
        alertChildIds: List<String>,
        alertEnterChildIds: List<String> = alertChildIds,
        alertExitChildIds: List<String> = alertChildIds,
        familyPlace: Boolean = false,
        alertSchedule: LocationPolicy.PlaceAlertSchedule =
            LocationPolicy.PlaceAlertSchedule(),
        onDone: (Result) -> Unit,
    ) {
        val ref = places(context)
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        val cleanName = name.trim().take(30)
        if (ref == null || uid == null ||
            !FamilyAuth.isParentSignedIn(context)
        ) {
            onDone(Result(false, "부모 Google 로그인과 가족 연결이 먼저 필요해요."))
            return
        }
        if (cleanName.isBlank() || !LocationPolicy.validCoordinate(lat, lng)) {
            onDone(Result(false, "장소 이름과 위치를 확인해 주세요."))
            return
        }
        val id = placeId ?: "place_" + UUID.randomUUID().toString().take(12)
        ref.document(id).set(
            mapOf<String, Any>(
                "placeId" to id,
                "name" to cleanName,
                "lat" to lat,
                "lng" to lng,
                "radiusM" to radiusM.coerceIn(
                    LocationPolicy.PLACE_RADIUS_MIN_M,
                    LocationPolicy.PLACE_RADIUS_MAX_M,
                ).toLong(),
                // alertChildIds는 구버전 자녀 앱용 합집합으로 유지.
                "alertChildIds" to
                    (alertEnterChildIds + alertExitChildIds)
                        .distinct().take(10),
                "alertEnterChildIds" to
                    alertEnterChildIds.distinct().take(10),
                "alertExitChildIds" to
                    alertExitChildIds.distinct().take(10),
                "familyPlace" to familyPlace,
                "alertScheduleEnabled" to alertSchedule.enabled,
                "alertScheduleDays" to alertSchedule.normalized()
                    .days.sorted().map { it.toLong() },
                "alertScheduleStartMinute" to alertSchedule
                    .normalized().startMinute.toLong(),
                "alertScheduleEndMinute" to alertSchedule
                    .normalized().endMinute.toLong(),
                "updatedByUid" to uid,
                "updatedAtMs" to System.currentTimeMillis(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).addOnSuccessListener {
            onDone(Result(true, "'$cleanName' 장소를 저장했어요."))
        }.addOnFailureListener { e ->
            onDone(Result(false, "저장하지 못했어요. ${e.message ?: "네트워크를 확인해 주세요."}"))
        }
    }

    fun deletePlace(
        context: Context,
        place: Place,
        onDone: (Result) -> Unit,
    ) {
        val ref = places(context)
        if (ref == null || !FamilyAuth.isParentSignedIn(context)) {
            onDone(Result(false, "부모 Google 로그인과 가족 연결이 먼저 필요해요."))
            return
        }
        ref.document(place.id).delete()
            .addOnSuccessListener {
                onDone(Result(true, "'${place.name}' 장소를 지웠어요."))
            }
            .addOnFailureListener { e ->
                onDone(Result(false, "지우지 못했어요. ${e.message ?: "네트워크를 확인해 주세요."}"))
            }
    }

    /**
     * Parent: recent enter/exit events for one child, newest
     * first. v0.10.230: this used to listen to the child's
     * whole event history (limit 100, no date filter, no
     * orderBy -- so not even the newest 100) and discard all
     * but 30 on every tab open. Now only the last 30 days,
     * newest first, family-wide (a range+order on the same
     * field needs no composite index; the child filter is
     * applied locally, families are small).
     */
    fun listenChildEvents(
        context: Context,
        childId: String,
        onEvents: (List<PlaceEvent>) -> Unit,
    ): ListenerRegistration? {
        if (FirebaseSync.quotaBackedOff(context)) return null
        val ref = events(context) ?: return null
        val sinceMs = System.currentTimeMillis() -
            30L * 24 * 60 * 60_000L
        return ref.whereGreaterThanOrEqualTo("recordedAtMs", sinceMs)
            .orderBy("recordedAtMs", Query.Direction.DESCENDING)
            .limit(100)
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    FirebaseSync.noteQuotaFailure(context, error)
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                FirebaseSync.countReads(
                    context, snap.documentChanges.size, "location",
                )
                onEvents(
                    snap.documents.mapNotNull { parseEvent(it) }
                        .filter { it.childId == childId }
                        .sortedByDescending { it.recordedAtMs }
                        .take(30),
                )
            }
    }

    /**
     * Parent alert service: events recorded after [sinceMs]. The
     * caller dedupes by event id and advances its watermark, so a
     * restart replays only what it has not notified yet.
     */
    fun listenEventsSince(
        context: Context,
        sinceMs: Long,
        // v0.10.217: a terminated listener reports here so the
        // resident service drops the dead registration and
        // re-registers instead of staying deaf.
        onError: () -> Unit = {},
        onEvents: (List<PlaceEvent>) -> Unit,
    ): ListenerRegistration? {
        // v0.10.222 (#314): parent place alerts are essential,
        // same rule as the quiz/time-request listeners. Only a
        // real Firestore 429 backoff defers registration; the
        // local hard-cap estimate must not deafen the parent
        // phone. The resident service retries every 5 minutes.
        if (FirebaseSync.quotaBackedOff(context)) return null
        val ref = events(context) ?: return null
        return ref.whereGreaterThan("recordedAtMs", sinceMs)
            .orderBy("recordedAtMs", Query.Direction.ASCENDING)
            .limit(100)
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    FirebaseSync.noteQuotaFailure(context, error)
                    onError()
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                FirebaseSync.countReads(
                    context, snap.documentChanges.size, "location",
                )
                onEvents(
                    snap.documents.mapNotNull { parseEvent(it) }
                        .sortedBy { it.recordedAtMs },
                )
            }
    }

    /** Child device: record one enter/exit transition. */
    fun uploadPlaceEvent(
        context: Context,
        deviceId: String,
        childId: String,
        place: Place,
        type: String,
        lat: Double,
        lng: Double,
        accuracyM: Double?,
        recordedAtMs: Long,
        onDone: (Result) -> Unit = {},
    ) {
        val ref = events(context)
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (ref == null || uid == null ||
            !LocationPolicy.validCoordinate(lat, lng)
        ) {
            onDone(Result(false, "입출입 기록을 올릴 수 없어요."))
            return
        }
        val data = mutableMapOf<String, Any>(
            "deviceId" to deviceId,
            "childId" to childId,
            "placeId" to place.id,
            "placeName" to place.name.take(30),
            "type" to type,
            "familyPlace" to place.familyPlace,
            // 시간대 밖이면 기록만 남기고 알림은 막는다.
            "alertSuppressed" to !LocationPolicy.placeAlertAllowed(
                place.alertSchedule, recordedAtMs,
            ),
            "lat" to lat,
            "lng" to lng,
            "recordedAtMs" to recordedAtMs,
            "authUid" to uid,
            "uploadedAt" to FieldValue.serverTimestamp(),
        )
        if (accuracyM != null && accuracyM >= 0.0) {
            data["accuracyM"] = accuracyM
        }
        ref.document(
            "${deviceId}_${childId}_${place.id}_${recordedAtMs}_" +
                UUID.randomUUID().toString().take(8),
        ).set(data)
            .addOnSuccessListener { onDone(Result(true, "입출입을 기록했어요.")) }
            .addOnFailureListener { e ->
                onDone(Result(false, e.message ?: "입출입을 기록하지 못했어요."))
            }
    }

    // ---------- child device ----------

    fun listenOwnConfig(
        context: Context,
        deviceId: String,
        onConfig: (Config) -> Unit,
    ): ListenerRegistration? {
        if (FirebaseSync.quotaBackedOff(context)) return null
        val ref = configDoc(context, deviceId) ?: return null
        return ref.addSnapshotListener { snap, error ->
            if (error != null) {
                FirebaseSync.noteQuotaFailure(context, error)
                return@addSnapshotListener
            }
            if (snap != null) FirebaseSync.countReads(context, 1, "location")
            onConfig(parseConfig(snap))
        }
    }

    fun listenOwnRequest(
        context: Context,
        deviceId: String,
        onRequest: (RequestState) -> Unit,
    ): ListenerRegistration? {
        if (FirebaseSync.quotaBackedOff(context)) return null
        val ref = requestDoc(context, deviceId) ?: return null
        return ref.addSnapshotListener { snap, error ->
            if (error != null) {
                FirebaseSync.noteQuotaFailure(context, error)
                return@addSnapshotListener
            }
            if (snap != null) FirebaseSync.countReads(context, 1, "location")
            if (snap == null || !snap.exists()) return@addSnapshotListener
            onRequest(
                RequestState(
                    status = snap.getString("status") ?: "",
                    requestedAtMs = snap.getLong("requestedAtMs") ?: 0L,
                    requestedByName = snap.getString("requestedByName") ?: "",
                    respondedAtMs = snap.getLong("respondedAtMs") ?: 0L,
                    message = snap.getString("message") ?: "",
                ),
            )
        }
    }

    fun markRequestDone(
        context: Context,
        deviceId: String,
        ok: Boolean,
        message: String,
    ) {
        val ref = requestDoc(context, deviceId) ?: return
        ref.update(
            mapOf<String, Any>(
                "status" to if (ok) "done" else "failed",
                "respondedAtMs" to System.currentTimeMillis(),
                "message" to message.take(120),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        )
    }

    /**
     * Write latest + one dated point per linked child. [onDone]
     * reports whether the latest write landed; point failures are
     * recorded in the message but never crash the collector.
     */
    fun uploadFix(
        context: Context,
        deviceId: String,
        childIds: List<String>,
        lat: Double,
        lng: Double,
        accuracyM: Double?,
        recordedAtMs: Long,
        source: String,
        mode: String = "stop",
        provider: String? = null,
        recordPoint: Boolean = true,
        onDone: (Result) -> Unit = {},
    ) {
        val latest = latestDoc(context, deviceId)
        val pointRef = points(context)
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (latest == null || pointRef == null || uid == null ||
            childIds.isEmpty() || !LocationPolicy.validCoordinate(lat, lng)
        ) {
            onDone(Result(false, "위치를 올릴 수 없어요. 가족 연결을 확인해 주세요."))
            return
        }
        val base = mutableMapOf<String, Any>(
            "deviceId" to deviceId,
            "lat" to lat,
            "lng" to lng,
            "recordedAtMs" to recordedAtMs,
            "source" to source.take(16),
            "mode" to mode.take(8),
            "authUid" to uid,
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        if (accuracyM != null && accuracyM >= 0.0) {
            base["accuracyM"] = accuracyM
        }
        // Which provider produced the fix (gps/network/passive):
        // without it a jumped network fix could not be told
        // apart from a real GPS arrival afterwards.
        if (provider in setOf("gps", "network", "passive")) {
            base["provider"] = provider!!
        }
        // Battery is NOT carried here anymore (2026-12-27 user:
        // 위치와 배터리는 분리): DeviceAppPolicySync publishes it on
        // the device doc, so an indoor/stationary stretch with no
        // acceptable fix cannot freeze the parent battery line.
        // Latest.battery* stays as a read fallback for docs written
        // by older child builds.
        val latestData = HashMap(base).apply {
            put("childIds", childIds)
        }
        latest.set(latestData)
            .addOnSuccessListener {
                if (!recordPoint) {
                    onDone(Result(true, "위치를 올렸어요."))
                    return@addOnSuccessListener
                }
                val dayKey = LocationPolicy.dayKey(recordedAtMs)
                childIds.forEach { childId ->
                    val pointData = HashMap(base).apply {
                        remove("updatedAt")
                        put("childId", childId)
                        put("dayKey", dayKey)
                        put("uploadedAt", FieldValue.serverTimestamp())
                    }
                    pointRef.document(
                        "${deviceId}_${childId}_${recordedAtMs}_" +
                            UUID.randomUUID().toString().take(8),
                    ).set(pointData)
                }
                onDone(Result(true, "위치를 올렸어요."))
            }
            .addOnFailureListener { e ->
                onDone(Result(false, e.message ?: "위치를 올리지 못했어요."))
            }
    }

    private fun parsePlace(snap: DocumentSnapshot): Place? {
        val lat = snap.getDouble("lat") ?: return null
        val lng = snap.getDouble("lng") ?: return null
        if (!LocationPolicy.validCoordinate(lat, lng)) return null
        @Suppress("UNCHECKED_CAST")
        val alertChildIds = (snap.get("alertChildIds") as? List<*>)
            ?.filterIsInstance<String>() ?: emptyList()
        val alertEnterChildIds =
            (snap.get("alertEnterChildIds") as? List<*>)
                ?.filterIsInstance<String>() ?: alertChildIds
        val alertExitChildIds =
            (snap.get("alertExitChildIds") as? List<*>)
                ?.filterIsInstance<String>() ?: alertChildIds
        return Place(
            id = snap.getString("placeId") ?: snap.id,
            name = snap.getString("name")?.takeIf { it.isNotBlank() }
                ?: return null,
            lat = lat,
            lng = lng,
            radiusM = (snap.getLong("radiusM")
                ?: LocationPolicy.PLACE_RADIUS_DEFAULT_M.toLong()).toInt()
                .coerceIn(
                    LocationPolicy.PLACE_RADIUS_MIN_M,
                    LocationPolicy.PLACE_RADIUS_MAX_M,
                ),
            alertChildIds = alertChildIds,
            alertEnterChildIds = alertEnterChildIds,
            alertExitChildIds = alertExitChildIds,
            familyPlace = snap.getBoolean("familyPlace") ?: false,
            alertScheduleEnabled =
                snap.getBoolean("alertScheduleEnabled") ?: false,
            alertScheduleDays =
                (snap.get("alertScheduleDays") as? List<*>)
                    ?.filterIsInstance<Number>()
                    ?.map { it.toInt() }
                    ?.filter { it in 1..7 }
                    ?.takeIf { it.isNotEmpty() }
                    ?: LocationPolicy.WEEKDAYS.sorted(),
            alertScheduleStartMinute =
                (snap.getLong("alertScheduleStartMinute") ?: 720L)
                    .toInt().coerceIn(0, 1439),
            alertScheduleEndMinute =
                (snap.getLong("alertScheduleEndMinute") ?: 1320L)
                    .toInt().coerceIn(0, 1439),
        )
    }

    private fun parseEvent(snap: DocumentSnapshot): PlaceEvent? {
        val type = snap.getString("type") ?: return null
        if (type != "enter" && type != "exit") return null
        return PlaceEvent(
            id = snap.id,
            childId = snap.getString("childId") ?: return null,
            deviceId = snap.getString("deviceId") ?: "",
            placeId = snap.getString("placeId") ?: "",
            placeName = snap.getString("placeName") ?: "",
            type = type,
            recordedAtMs = snap.getLong("recordedAtMs") ?: 0L,
            familyPlace = snap.getBoolean("familyPlace") ?: false,
            alertSuppressed =
                snap.getBoolean("alertSuppressed") ?: false,
            accuracyM = snap.getDouble("accuracyM"),
        )
    }

    private fun parseLatest(snap: DocumentSnapshot): Latest? {
        val lat = snap.getDouble("lat") ?: return null
        val lng = snap.getDouble("lng") ?: return null
        if (!LocationPolicy.validCoordinate(lat, lng)) return null
        @Suppress("UNCHECKED_CAST")
        val childIds = (snap.get("childIds") as? List<*>)
            ?.filterIsInstance<String>() ?: emptyList()
        return Latest(
            deviceId = snap.getString("deviceId") ?: snap.id,
            childIds = childIds,
            lat = lat,
            lng = lng,
            accuracyM = snap.getDouble("accuracyM"),
            recordedAtMs = snap.getLong("recordedAtMs") ?: 0L,
            source = snap.getString("source") ?: "",
            mode = snap.getString("mode") ?: "",
            batteryLevel = snap.getLong("batteryLevel")?.toInt()
                ?.takeIf { it in 0..100 },
            batteryCharging = snap.getBoolean("batteryCharging") ?: false,
            provider = snap.getString("provider"),
        )
    }

    private fun parsePoint(snap: DocumentSnapshot): Point? {
        val lat = snap.getDouble("lat") ?: return null
        val lng = snap.getDouble("lng") ?: return null
        if (!LocationPolicy.validCoordinate(lat, lng)) return null
        return Point(
            id = snap.id,
            childId = snap.getString("childId") ?: return null,
            deviceId = snap.getString("deviceId") ?: "",
            dayKey = snap.getString("dayKey") ?: "",
            lat = lat,
            lng = lng,
            accuracyM = snap.getDouble("accuracyM"),
            recordedAtMs = snap.getLong("recordedAtMs") ?: 0L,
            source = snap.getString("source") ?: "",
            mode = snap.getString("mode") ?: "",
            provider = snap.getString("provider"),
        )
    }
}
