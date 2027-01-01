package com.kimsh5725.studyreward.sync

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.kimsh5725.studyreward.guard.DeviceRinger

/**
 * Parent -> child-device commands (#191 벨소리 울리기, 2026-12-25).
 *
 * One document per device, families/{familyId}/deviceCommands/{deviceId},
 * overwritten by the parent: {type:"ring", status, requestedAtMs,
 * requestedByUid, requestedByName, updatedAt}. The bound child device
 * listens to its own document; on a fresh "requested" it rings at alarm
 * volume (see [DeviceRinger]) and acks (status "acked") so the parent
 * screen can tell "받았어요" from "아직 응답 없어요 (오프라인일 수
 * 있어요)". Either side can stop: parent writes status "stopped", the
 * child writes "stopped"/"done" when stopped locally or timed out.
 *
 * No FCM: delivery needs the child app process alive — the foreground
 * app or the accessibility guard service both register the listener.
 * A request older than [STALE_MS] is ignored on receipt so a device
 * that was off for an hour does not suddenly ring on boot.
 */
object DeviceCommands {

    const val STATUS_REQUESTED = "requested"
    const val STATUS_ACKED = "acked"
    const val STATUS_STOPPED = "stopped"
    const val STATUS_DONE = "done"

    /** Requests older than this are stale and never ring. */
    const val STALE_MS = 2 * 60 * 1000L

    data class Result(val ok: Boolean, val message: String)

    data class RingState(
        val status: String,
        val requestedAtMs: Long,
        val requestedByName: String,
    )

    private fun doc(context: Context, deviceId: String) =
        FirebaseSync.familyId(context)?.let { familyId ->
            FirebaseFirestore.getInstance()
                .collection("families").document(familyId)
                .collection("deviceCommands").document(deviceId)
        }

    private fun friendlyError(e: Exception): String {
        val code = (e as? FirebaseFirestoreException)?.code
        val hint = when (code) {
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "서버에 연결하지 못했어요. 네트워크를 확인해 주세요"
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "권한이 없어요. 부모 Google 로그인과 가족 연결을 확인해 주세요"
            else -> "잠시 뒤 다시 시도해 주세요"
        }
        return if (code != null) "$hint (${code.name})" else hint
    }

    /** Parent: ask [deviceId] to ring now. */
    fun requestRing(
        context: Context,
        deviceId: String,
        onDone: (Result) -> Unit,
    ) {
        val ref = doc(context, deviceId)
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (ref == null || uid == null || !FamilyAuth.isParentSignedIn(context)) {
            onDone(Result(false, "부모 Google 로그인과 가족 연결이 먼저 필요해요."))
            return
        }
        ref.set(
            mapOf<String, Any>(
                "type" to "ring",
                "status" to STATUS_REQUESTED,
                "requestedAtMs" to System.currentTimeMillis(),
                "requestedByUid" to uid,
                "requestedByName" to
                    (FamilyAuth.parentDisplayName(context) ?: "부모님").take(40),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).addOnSuccessListener {
            onDone(Result(true, "벨소리를 보냈어요."))
        }.addOnFailureListener { e ->
            onDone(Result(false, friendlyError(e)))
        }
    }

    /** Parent: stop a ringing (or pending) request. */
    fun stopRing(
        context: Context,
        deviceId: String,
        onDone: (Result) -> Unit = {},
    ) {
        val ref = doc(context, deviceId)
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (ref == null || uid == null || !FamilyAuth.isParentSignedIn(context)) {
            onDone(Result(false, "부모 Google 로그인과 가족 연결이 먼저 필요해요."))
            return
        }
        // Keep the original request fields so the child can match the
        // stop to the request it is ringing for; only status changes.
        ref.update(
            mapOf<String, Any>(
                "status" to STATUS_STOPPED,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        ).addOnSuccessListener {
            onDone(Result(true, "벨소리를 껐어요."))
        }.addOnFailureListener { e ->
            onDone(Result(false, friendlyError(e)))
        }
    }

    /** Parent: watch one device's ring state (ack / stopped / done). */
    fun listenRingState(
        context: Context,
        deviceId: String,
        onState: (RingState?) -> Unit,
    ): ListenerRegistration? {
        if (FirebaseSync.quotaBackedOff(context)) return null
        val ref = doc(context, deviceId) ?: return null
        val appContext = context.applicationContext
        return ref.addSnapshotListener { snap, error ->
            if (error != null) {
                FirebaseSync.noteQuotaFailure(appContext, error)
                FirebaseSync.recordError(appContext, "벨소리 상태 수신", error)
                return@addSnapshotListener
            }
            if (snap == null || !snap.exists()) {
                onState(null)
                return@addSnapshotListener
            }
            onState(
                RingState(
                    status = snap.getString("status") ?: "",
                    requestedAtMs = snap.getLong("requestedAtMs") ?: 0L,
                    requestedByName = snap.getString("requestedByName") ?: "",
                ),
            )
        }
    }

    /**
     * Child device: listen for ring commands addressed to this paired
     * device and drive [DeviceRinger]. Safe to register from both the
     * activity and the guard service — the ringer dedupes by
     * requestedAtMs in-process. [onRingingChanged] lets a foreground
     * UI show/hide its stop dialog.
     */
    fun listenForRing(
        context: Context,
        onRingingChanged: (Boolean, String) -> Unit = { _, _ -> },
    ): ListenerRegistration? {
        if (!FirebaseSync.isConfigured(context)) return null
        val deviceId = FamilyAuth.pairedDeviceId(context) ?: return null
        if (FirebaseSync.quotaBackedOff(context)) return null
        val ref = doc(context, deviceId) ?: return null
        val appContext = context.applicationContext
        return ref.addSnapshotListener { snap, error ->
            if (error != null) {
                FirebaseSync.noteQuotaFailure(appContext, error)
                FirebaseSync.recordError(appContext, "벨소리 명령 수신", error)
                return@addSnapshotListener
            }
            if (snap == null || !snap.exists()) return@addSnapshotListener
            val status = snap.getString("status") ?: return@addSnapshotListener
            val requestedAtMs = snap.getLong("requestedAtMs") ?: 0L
            val byName = snap.getString("requestedByName")
                ?.takeIf { it.isNotBlank() } ?: "부모님"
            when (status) {
                STATUS_REQUESTED -> {
                    val ageMs = System.currentTimeMillis() - requestedAtMs
                    if (requestedAtMs <= 0L || ageMs > STALE_MS) {
                        return@addSnapshotListener
                    }
                    val started = DeviceRinger.start(
                        appContext, requestedAtMs, byName,
                    ) { reason -> markChildFinished(appContext, deviceId, reason) }
                    if (started) {
                        ref.update(
                            mapOf<String, Any>(
                                "status" to STATUS_ACKED,
                                "ackAtMs" to System.currentTimeMillis(),
                                "updatedAt" to FieldValue.serverTimestamp(),
                            ),
                        )
                        onRingingChanged(true, byName)
                    }
                }
                STATUS_STOPPED, STATUS_DONE -> {
                    if (DeviceRinger.stopIfRequest(requestedAtMs)) {
                        onRingingChanged(false, byName)
                    }
                }
            }
        }
    }

    /** Child device: report local stop / auto-timeout back to the parent. */
    private fun markChildFinished(
        context: Context,
        deviceId: String,
        reason: String,
    ) {
        val ref = doc(context, deviceId) ?: return
        ref.update(
            mapOf<String, Any>(
                "status" to if (reason == "timeout") STATUS_DONE
                else STATUS_STOPPED,
                "stoppedAtMs" to System.currentTimeMillis(),
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        )
    }
}
