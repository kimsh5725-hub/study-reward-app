package com.kimsh5725.studyreward.sync

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.kimsh5725.studyreward.domain.LocationPolicy
import java.util.UUID

/**
 * Location MVP stage 1 storage (2026-12-25).
 *
 * families/{familyId}/
 *   locationConfig/{deviceId}   parent on/off per device (default off)
 *   locationRequests/{deviceId} parent realtime request / child ack
 *   locationLatest/{deviceId}   newest fix per device
 *   locationPoints/{pointId}    dated route points, one per linked child
 *
 * Rules keep route reads parent-only; a bound child device may write
 * only its own latest/points and read only its own config/request.
 * Stage 2 (places/geofence alerts) builds on these points.
 */
object LocationSync {

    data class Result(val ok: Boolean, val message: String)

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

    // ---------- parent: config / realtime request ----------

    fun fetchEnabled(
        context: Context,
        deviceId: String,
        onDone: (Boolean?) -> Unit,
    ) {
        val ref = configDoc(context, deviceId)
        if (ref == null) {
            onDone(null)
            return
        }
        ref.get()
            .addOnSuccessListener { snap ->
                onDone(snap.getBoolean("enabled") ?: false)
            }
            .addOnFailureListener { onDone(null) }
    }

    fun setEnabled(
        context: Context,
        deviceId: String,
        enabled: Boolean,
        onDone: (Result) -> Unit,
    ) {
        val ref = configDoc(context, deviceId)
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (ref == null || uid == null || !FamilyAuth.isParentSignedIn(context)) {
            onDone(Result(false, "부모 Google 로그인과 가족 연결이 먼저 필요해요."))
            return
        }
        ref.set(
            mapOf<String, Any>(
                "deviceId" to deviceId,
                "enabled" to enabled,
                "updatedByUid" to uid,
                "updatedAtMs" to System.currentTimeMillis(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).addOnSuccessListener {
            onDone(
                Result(
                    true,
                    if (enabled) {
                        "위치 수집을 켰어요. 자녀 기기에서도 위치 권한 허용이 필요해요."
                    } else {
                        "위치 수집을 껐어요."
                    },
                ),
            )
        }.addOnFailureListener { e ->
            onDone(Result(false, "저장하지 못했어요. ${e.message ?: "네트워크를 확인해 주세요."}"))
        }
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

    fun listenRequest(
        context: Context,
        deviceId: String,
        onState: (RequestState?) -> Unit,
    ): ListenerRegistration? {
        val ref = requestDoc(context, deviceId) ?: return null
        return ref.addSnapshotListener { snap, _ ->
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
        val ref = latestDoc(context, deviceId) ?: return null
        return ref.addSnapshotListener { snap, _ ->
            onLatest(snap?.takeIf { it.exists() }?.let { parseLatest(it) })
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
        ref.whereEqualTo("childId", childId)
            .whereEqualTo("dayKey", dayKey)
            .limit(1000)
            .get()
            .addOnSuccessListener { snap ->
                onDone(
                    snap.documents.mapNotNull { parsePoint(it) }
                        .sortedBy { it.recordedAtMs },
                    null,
                )
            }
            .addOnFailureListener { e ->
                onDone(null, e.message ?: "위치 기록을 불러오지 못했어요.")
            }
    }

    /** Best-effort 30-day retention cleanup when a parent opens the tab. */
    fun cleanupOldPoints(context: Context) {
        if (!FamilyAuth.isParentSignedIn(context)) return
        val ref = points(context) ?: return
        ref.whereLessThan(
            "recordedAtMs",
            LocationPolicy.retentionCutoffMs(System.currentTimeMillis()),
        ).limit(100).get()
            .addOnSuccessListener { snap ->
                snap.documents.forEach { it.reference.delete() }
            }
    }

    // ---------- child device ----------

    fun listenOwnConfig(
        context: Context,
        deviceId: String,
        onEnabled: (Boolean) -> Unit,
    ): ListenerRegistration? {
        val ref = configDoc(context, deviceId) ?: return null
        return ref.addSnapshotListener { snap, error ->
            if (error != null) return@addSnapshotListener
            onEnabled(snap?.getBoolean("enabled") ?: false)
        }
    }

    fun listenOwnRequest(
        context: Context,
        deviceId: String,
        onRequest: (RequestState) -> Unit,
    ): ListenerRegistration? {
        val ref = requestDoc(context, deviceId) ?: return null
        return ref.addSnapshotListener { snap, _ ->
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
        val latestData = HashMap(base).apply {
            put("childIds", childIds)
        }
        latest.set(latestData)
            .addOnSuccessListener {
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
        )
    }
}
