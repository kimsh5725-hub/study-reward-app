package com.kimsh5725.studyreward.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.kimsh5725.studyreward.MainActivity
import com.kimsh5725.studyreward.R
import com.kimsh5725.studyreward.domain.MessageRecipient
import com.kimsh5725.studyreward.domain.OrderedIdSet
import com.kimsh5725.studyreward.guard.UsageMeter
import java.util.UUID

/**
 * In-app "부모님께 메시지 보내기" (v0.10.13, user direction): the child
 * types a message inside the app instead of opening the SMS app. The
 * message lands in families/{familyId}/timeRequests/{id}; the parent
 * app listens, shows a request card on the parent home and posts a
 * local notification, and the parent answers right there with a reply
 * text and/or a bonus grant. The child device listens for its own
 * requests: a granted bonus is applied to the local wallet exactly
 * once (claim-before-grant in SharedPreferences), and the reply is
 * surfaced as a notification/toast by the caller.
 *
 * There is no FCM in this app yet, so the parent notification fires
 * while the parent app process is alive (foreground/background with
 * the listener registered). A fully killed parent app sees the card
 * on next launch; push delivery is a later FCM step.
 */
object TimeRequests {

    const val STATUS_PENDING = "pending"
    const val STATUS_REPLIED = "replied"
    const val STATUS_GRANTED = "granted"
    const val STATUS_DISMISSED = "dismissed"

    private const val PREFS = "time_requests"
    private const val KEY_APPLIED_BONUS_IDS = "applied_bonus_ids"
    private const val KEY_NOTIFIED_PARENT_IDS = "notified_parent_ids"
    private const val KEY_NOTIFIED_CHILD_IDS = "notified_child_ids"
    private const val CHANNEL_ID = "time_requests"
    private const val NOTIFICATION_ID_PARENT = 4201
    private const val NOTIFICATION_ID_CHILD = 4202

    data class TimeRequest(
        val id: String,
        val childId: String,
        val childName: String,
        val deviceId: String,
        val message: String,
        val status: String,
        val replyText: String,
        val bonusMinutes: Int,
        val createdAtMs: Long,
        /** #198: which parent answered/granted (아빠/엄마). */
        val actorUid: String = "",
        val actorName: String = "",
        /** Who the child addressed: mom/dad/both (legacy = both). */
        val recipient: String = MessageRecipient.BOTH,
    ) {
        val isPending: Boolean get() = status == STATUS_PENDING
    }

    data class Result(val ok: Boolean, val message: String)

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun friendlyError(e: Exception): String {
        val code = (e as? FirebaseFirestoreException)?.code
        val hint = when (code) {
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "서버에 연결하지 못했어요. 네트워크를 확인하고 잠시 뒤 다시 시도해 주세요"
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "권한이 없어요. 부모와 연결(페어링)이 끝난 기기인지 확인해 주세요"
            FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                "로그인이 만료됐어요. 앱을 다시 열어 주세요"
            else -> "잠시 뒤 다시 시도해 주세요"
        }
        return if (code != null) "$hint (${code.name})" else hint
    }

    private fun collection(context: Context) =
        FirebaseSync.familyId(context)?.let { familyId ->
            FirebaseFirestore.getInstance()
                .collection("families").document(familyId)
                .collection("timeRequests")
        }

    /**
     * Child device: send [message] to the parents. Requires a paired
     * device (familyId + deviceId) because firestore.rules only accept
     * writes from the bound child device.
     */
    fun send(
        context: Context,
        childId: String,
        childName: String,
        deviceId: String,
        message: String,
        recipient: String = MessageRecipient.BOTH,
        onDone: (Result) -> Unit,
    ) {
        val to = MessageRecipient.normalize(recipient)
        val text = message.trim()
        when {
            text.isEmpty() -> {
                onDone(Result(false, "보낼 내용을 입력해 주세요.")); return
            }
            !FirebaseSync.isConfigured(context) -> {
                onDone(Result(false, "이 빌드에는 Firebase 설정이 없어요.")); return
            }
            FirebaseSync.familyId(context) == null || deviceId.isBlank() -> {
                onDone(
                    Result(
                        false,
                        "아직 부모님과 연결되지 않았어요. 먼저 부모와 연결하기(페어링)를 끝내 주세요.",
                    ),
                )
                return
            }
        }
        FirebaseSync.ensureAnonymousAuth(context) { uid ->
            if (uid == null) {
                onDone(Result(false, "Firebase 인증에 실패했어요. 네트워크를 확인해 주세요."))
                return@ensureAnonymousAuth
            }
            val id = "req-" + UUID.randomUUID().toString()
            collection(context)!!.document(id).set(
                mapOf(
                    "childId" to childId,
                    "childName" to childName.take(40),
                    "deviceId" to deviceId,
                    "message" to text.take(300),
                    "recipient" to to,
                    "status" to STATUS_PENDING,
                    "replyText" to "",
                    "bonusMinutes" to 0L,
                    "authUid" to uid,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "createdAtMs" to System.currentTimeMillis(),
                ),
            ).addOnSuccessListener {
                onDone(
                    Result(
                        true,
                        "${MessageRecipient.label(to)}께 메시지를 보냈어요. " +
                            "답장이 오면 알려 드릴게요.",
                    ),
                )
            }.addOnFailureListener { e ->
                onDone(Result(false, "메시지를 보내지 못했어요: ${friendlyError(e)}"))
            }
        }
    }

    /**
     * Parent device: live list of requests, newest first. New pending
     * requests post a local notification (once per request id).
     * Returns null when there is nothing to listen to yet.
     */
    fun listenForParent(
        context: Context,
        // This parent's kind (엄마/아빠), read per snapshot so a
        // kind change applies without re-registering. Unknown kind
        // sees everything, so a message is never lost.
        parentKind: () -> String? = { null },
        onUpdate: (List<TimeRequest>) -> Unit,
    ): ListenerRegistration? {
        if (!FirebaseSync.isConfigured(context)) return null
        val col = collection(context) ?: return null
        val appContext = context.applicationContext
        return col.addSnapshotListener { snapshot, _ ->
            if (snapshot == null) return@addSnapshotListener
            val kind = parentKind()
            val requests = snapshot.documents.mapNotNull { parse(it.id, it.data) }
                .filter { MessageRecipient.visibleTo(it.recipient, kind) }
                .sortedByDescending { it.createdAtMs }
            val fresh = requests.filter { it.isPending }
                .filter { claimOnce(appContext, KEY_NOTIFIED_PARENT_IDS, it.id) }
            if (fresh.isNotEmpty()) {
                val first = fresh.first()
                notify(
                    appContext,
                    NOTIFICATION_ID_PARENT,
                    "${first.childName}의 시간 요청 · ${MessageRecipient.label(first.recipient)}께",
                    first.message,
                )
            }
            onUpdate(requests)
        }
    }

    /**
     * Child device: watch this device's requests. A granted bonus is
     * applied to the local wallet exactly once; [onReply] fires once
     * per answered request so the caller can show the reply.
     */
    fun listenForChild(
        context: Context,
        deviceId: String,
        onReply: (TimeRequest) -> Unit,
    ): ListenerRegistration? {
        if (!FirebaseSync.isConfigured(context) || deviceId.isBlank()) return null
        val col = collection(context) ?: return null
        val appContext = context.applicationContext
        return col.whereEqualTo("deviceId", deviceId)
            .addSnapshotListener { snapshot, _ ->
                if (snapshot == null) return@addSnapshotListener
                val answered = snapshot.documents
                    .mapNotNull { parse(it.id, it.data) }
                    .filter { !it.isPending }
                    .sortedBy { it.createdAtMs }
                for (request in answered) {
                    if (request.status == STATUS_GRANTED &&
                        request.bonusMinutes > 0
                    ) {
                        // #18 P2-18: an unknown childId (old binding / other
                        // device) used to crash the listener in TimeWallet.
                        // Resolve the local profile first, then claim + grant
                        // inside runCatching.
                        val snapshot = runCatching { UsageMeter.snapshot(appContext) }.getOrNull()
                        if (snapshot?.wallet?.child(request.childId) != null &&
                            !hasClaimed(appContext, KEY_APPLIED_BONUS_IDS, request.id)
                        ) {
                            // Grant first, claim only on success: claiming
                            // first meant a grantBonus failure (or process
                            // death between the two) left the id marked
                            // applied and the bonus was never paid. The
                            // deterministic ledgerEntryId dedupes the
                            // entry, so two listeners racing the grant
                            // still pay exactly once.
                            val granted = runCatching {
                                UsageMeter.grantBonus(
                                    appContext, request.childId,
                                    request.bonusMinutes,
                                    actorName = request.actorName,
                                    ledgerEntryId =
                                        "bonus-request-" + request.id,
                                )
                            }.getOrDefault(false)
                            if (granted) {
                                claimOnce(appContext, KEY_APPLIED_BONUS_IDS, request.id)
                            }
                        }
                    }
                    if (claimOnce(appContext, KEY_NOTIFIED_CHILD_IDS, request.id)) {
                        val who = request.actorName.ifBlank { "부모님" }
                        val title = when {
                            request.status == STATUS_GRANTED &&
                                request.bonusMinutes > 0 ->
                                "${who}이(가) 보너스 ${request.bonusMinutes}분을 주셨어요"
                            request.status == STATUS_DISMISSED ->
                                "${who}이(가) 요청을 확인하셨어요"
                            else -> "${who}이(가) 답장하셨어요"
                        }
                        notify(
                            appContext, NOTIFICATION_ID_CHILD,
                            title, request.replyText.ifBlank { request.message },
                        )
                        onReply(request)
                    }
                }
            }
    }

    /** Parent: reply text only, no bonus. */
    fun reply(
        context: Context,
        request: TimeRequest,
        replyText: String,
        actorName: String = "",
        onDone: (Result) -> Unit,
    ) = answer(context, request, STATUS_REPLIED, replyText, 0, actorName, onDone)
    /** Parent: grant bonus minutes (and an optional reply) for a request. */
    fun grant(
        context: Context,
        request: TimeRequest,
        minutes: Int,
        replyText: String,
        actorName: String = "",
        onDone: (Result) -> Unit,
    ) = answer(
        context, request, STATUS_GRANTED, replyText,
        minutes.coerceIn(1, 180), actorName, onDone,
    )

    /** Parent: close a request without a reply or bonus. */
    fun dismiss(
        context: Context,
        request: TimeRequest,
        actorName: String = "",
        onDone: (Result) -> Unit,
    ) = answer(context, request, STATUS_DISMISSED, "", 0, actorName, onDone)

    private fun answer(
        context: Context,
        request: TimeRequest,
        status: String,
        replyText: String,
        bonusMinutes: Int,
        actorName: String,
        onDone: (Result) -> Unit,
    ) {
        val col = collection(context)
        val uid = if (FirebaseSync.isConfigured(context)) {
            FirebaseAuth.getInstance().currentUser?.uid
        } else {
            null
        }
        if (col == null || uid == null) {
            onDone(Result(false, "부모 계정으로 로그인한 뒤 다시 시도해 주세요."))
            return
        }
        col.document(request.id).update(
            mapOf<String, Any>(
                "status" to status,
                "replyText" to replyText.trim().take(300),
                "bonusMinutes" to bonusMinutes.toLong(),
                "repliedByUid" to uid,
                // #198 actor: rules bind actorUid to the auth uid;
                // actorName is the display name (아빠/엄마).
                "actorUid" to uid,
                "actorName" to actorName.take(40),
                "repliedAt" to FieldValue.serverTimestamp(),
            ),
        ).addOnSuccessListener {
            onDone(
                Result(
                    true,
                    when (status) {
                        STATUS_GRANTED -> "보너스 ${bonusMinutes}분을 지급했어요."
                        STATUS_DISMISSED -> "요청을 닫았어요."
                        else -> "답장을 보냈어요."
                    },
                ),
            )
        }.addOnFailureListener { e ->
            onDone(Result(false, "처리하지 못했어요: ${friendlyError(e)}"))
        }
    }

    private fun parse(id: String, data: Map<String, Any?>?): TimeRequest? {
        if (data == null) return null
        val childId = data["childId"] as? String ?: return null
        val deviceId = data["deviceId"] as? String ?: return null
        return TimeRequest(
            id = id,
            childId = childId,
            childName = (data["childName"] as? String)?.takeIf { it.isNotBlank() }
                ?: "아이",
            deviceId = deviceId,
            message = data["message"] as? String ?: "",
            status = data["status"] as? String ?: STATUS_PENDING,
            replyText = data["replyText"] as? String ?: "",
            bonusMinutes = (data["bonusMinutes"] as? Number)?.toInt() ?: 0,
            createdAtMs = (data["createdAtMs"] as? Number)?.toLong() ?: 0L,
            actorUid = (data["actorUid"] as? String)
                ?: (data["repliedByUid"] as? String) ?: "",
            actorName = (data["actorName"] as? String)?.take(40) ?: "",
            recipient = MessageRecipient.normalize(data["recipient"] as? String),
        )
    }

    /**
     * Atomically remember [id] under [key]; true only the first time.
     * commit() (not apply) so MainActivity and LockActivity listeners
     * cannot both claim the same bonus/reply.
     */
    @Synchronized
    private fun hasClaimed(context: Context, key: String, id: String): Boolean =
        id in claimedIds(context, key)

    private fun claimedIds(context: Context, key: String): List<String> {
        val p = prefs(context)
        val raw = p.getString("${key}_ordered", null)
        // One-time migration from the legacy unordered StringSet: sort
        // once so the carried-over ids are deterministic.
        return if (raw != null) {
            OrderedIdSet.parse(raw)
        } else {
            p.getStringSet(key, emptySet())?.toList()?.sorted() ?: emptyList()
        }
    }

    @Synchronized
    private fun claimOnce(context: Context, key: String, id: String): Boolean {
        val p = prefs(context)
        val orderedKey = "${key}_ordered"
        val existing = claimedIds(context, key)
        val (next, added) = OrderedIdSet.add(existing, id)
        if (!added) return false
        // commit() (not apply) so MainActivity and LockActivity listeners
        // cannot both claim the same bonus/reply. Permanent, no eviction
        // (#11 P1-7): evicting an old id could re-pay an old bonus.
        p.edit().putString(orderedKey, OrderedIdSet.encode(next)).commit()
        return true
    }

    private fun notify(context: Context, id: Int, title: String, body: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, "시간 요청", NotificationManager.IMPORTANCE_HIGH,
                ),
            )
        }
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            context, id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            android.app.Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") android.app.Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(R.drawable.ic_dapulgo_stat_time)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(android.app.Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            manager.notify(id, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted; the in-app card still shows.
        }
    }
}
