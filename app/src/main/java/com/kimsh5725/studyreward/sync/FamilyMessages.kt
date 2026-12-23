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
import com.google.firebase.firestore.ListenerRegistration
import com.kimsh5725.studyreward.MainActivity
import com.kimsh5725.studyreward.R
import java.util.UUID

/**
 * In-app child -> parent messages (v0.10.13, user direction
 * 2026-12-23): the child types the request inside 풀고놀이 instead of
 * leaving for the SMS app. The message lands in
 * families/{familyId}/messages/{id}; the parent app listens, posts a
 * notification, and answers from the parent home with a reply and/or
 * bonus-minute buttons. The child device applies a granted bonus
 * exactly once (applied ids are kept locally) and shows the reply.
 *
 * No FCM: sending a push would need a server holding the FCM key, so
 * delivery is a Firestore snapshot listener while the app process is
 * alive plus a fetch whenever the parent/child home opens. A message
 * sent while the parent app is fully killed surfaces on next open.
 */
object FamilyMessages {

    private const val PREFS = "family_messages"
    private const val KEY_SEEN_IDS = "seen_message_ids"
    private const val KEY_APPLIED_IDS = "applied_bonus_ids"
    private const val KEY_SHOWN_REPLY_IDS = "shown_reply_ids"
    private const val CHANNEL_ID = "family_messages"

    data class Message(
        val id: String,
        val childId: String,
        val childName: String,
        val deviceId: String,
        val text: String,
        val status: String,
        val createdAtMs: Long,
        val replyText: String,
        val bonusMinutes: Int,
    ) {
        val pending: Boolean get() = status == "pending"
    }

    data class Result(val ok: Boolean, val message: String)

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun ids(context: Context, key: String): Set<String> =
        prefs(context).getStringSet(key, emptySet())?.toSet() ?: emptySet()

    private fun remember(context: Context, key: String, id: String) {
        // Keep the sets bounded; ids are UUIDs and only recent ones matter.
        val next = (ids(context, key) + id).toList().takeLast(200).toSet()
        prefs(context).edit().putStringSet(key, next).apply()
    }

    private fun collection(context: Context) =
        FirebaseSync.familyId(context)?.let { familyId ->
            FirebaseFirestore.getInstance()
                .collection("families").document(familyId)
                .collection("messages")
        }

    /** Child device: send [text] to the parents of this family. */
    fun send(
        context: Context,
        childId: String,
        childName: String,
        deviceId: String,
        text: String,
        onDone: (Result) -> Unit,
    ) {
        val body = text.trim()
        if (body.isEmpty()) {
            onDone(Result(false, "보낼 내용을 적어 주세요."))
            return
        }
        if (!FirebaseSync.isConfigured(context)) {
            onDone(Result(false, "이 빌드에는 Firebase 설정이 없어요."))
            return
        }
        val messages = collection(context)
        if (messages == null) {
            onDone(Result(false, "먼저 부모와 연결(페어링)해 주세요."))
            return
        }
        FirebaseSync.ensureAnonymousAuth(context) { uid ->
            if (uid == null) {
                onDone(Result(false, "Firebase 인증에 실패했어요. 네트워크를 확인해 주세요."))
                return@ensureAnonymousAuth
            }
            val id = "msg-" + UUID.randomUUID().toString()
            messages.document(id).set(
                mapOf(
                    "childId" to childId,
                    "childName" to childName.take(40),
                    "deviceId" to deviceId,
                    "authUid" to uid,
                    "text" to body.take(500),
                    "status" to "pending",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "createdAtMs" to System.currentTimeMillis(),
                ),
            ).addOnSuccessListener {
                onDone(Result(true, "부모님께 메시지를 보냈어요. 답장이 오면 알려드릴게요."))
            }.addOnFailureListener {
                onDone(Result(false, "메시지를 보내지 못했어요. 연결(페어링)과 네트워크를 확인해 주세요."))
            }
        }
    }

    private fun parse(id: String, data: Map<String, Any?>): Message = Message(
        id = id,
        childId = data["childId"] as? String ?: "",
        childName = data["childName"] as? String ?: "",
        deviceId = data["deviceId"] as? String ?: "",
        text = data["text"] as? String ?: "",
        status = data["status"] as? String ?: "pending",
        createdAtMs = (data["createdAtMs"] as? Number)?.toLong() ?: 0L,
        replyText = data["replyText"] as? String ?: "",
        bonusMinutes = (data["bonusMinutes"] as? Number)?.toInt() ?: 0,
    )

    /**
     * Recent messages, newest first. No orderBy in the query: a
     * composite index would be needed with the status filter, and the
     * family volume is tiny, so sort client-side.
     */
    fun fetchRecent(context: Context, onDone: (List<Message>) -> Unit) {
        val messages = collection(context)
        if (messages == null || !FirebaseSync.isConfigured(context)) {
            onDone(emptyList())
            return
        }
        messages.limit(50).get()
            .addOnSuccessListener { snap ->
                onDone(
                    snap.documents.map { parse(it.id, it.data ?: emptyMap()) }
                        .sortedByDescending { it.createdAtMs },
                )
            }
            .addOnFailureListener { onDone(emptyList()) }
    }

    /**
     * Live listener for the parent home / lock screen. Returns null
     * when unconfigured or unpaired. Caller must remove it.
     */
    fun listen(
        context: Context,
        onMessages: (List<Message>) -> Unit,
    ): ListenerRegistration? {
        val messages = collection(context) ?: return null
        if (!FirebaseSync.isConfigured(context)) return null
        return messages.limit(50).addSnapshotListener { snap, _ ->
            if (snap == null) return@addSnapshotListener
            onMessages(
                snap.documents.map { parse(it.id, it.data ?: emptyMap()) }
                    .sortedByDescending { it.createdAtMs },
            )
        }
    }

    /** Parent: answer with a reply and/or bonus minutes (0 = none). */
    fun answer(
        context: Context,
        message: Message,
        replyText: String,
        bonusMinutes: Int,
        onDone: (Result) -> Unit,
    ) {
        val messages = collection(context)
        if (messages == null) {
            onDone(Result(false, "가족 연결 정보를 찾지 못했어요."))
            return
        }
        if (replyText.isBlank() && bonusMinutes <= 0) {
            onDone(Result(false, "답장을 적거나 보너스 버튼을 눌러 주세요."))
            return
        }
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        messages.document(message.id).update(
            mapOf<String, Any>(
                "status" to "answered",
                "replyText" to replyText.trim().take(500),
                "bonusMinutes" to bonusMinutes.toLong(),
                "answeredByUid" to (uid ?: ""),
                "answeredAt" to FieldValue.serverTimestamp(),
                "answeredAtMs" to System.currentTimeMillis(),
            ),
        ).addOnSuccessListener {
            onDone(
                Result(
                    true,
                    if (bonusMinutes > 0) {
                        "${message.childName}에게 보너스 ${bonusMinutes}분을 보냈어요."
                    } else {
                        "${message.childName}에게 답장을 보냈어요."
                    },
                ),
            )
        }.addOnFailureListener {
            onDone(Result(false, "답장을 보내지 못했어요. 부모 로그인·네트워크를 확인해 주세요."))
        }
    }

    /** True the first time a pending message is seen on this device. */
    fun markSeenIfNew(context: Context, message: Message): Boolean {
        if (message.id in ids(context, KEY_SEEN_IDS)) return false
        remember(context, KEY_SEEN_IDS, message.id)
        return true
    }

    /** Bonus ids already applied to this device's wallet. */
    fun bonusApplied(context: Context, messageId: String): Boolean =
        messageId in ids(context, KEY_APPLIED_IDS)

    fun markBonusApplied(context: Context, messageId: String) =
        remember(context, KEY_APPLIED_IDS, messageId)

    /** Reply ids already shown to the child on this device. */
    fun replyShown(context: Context, messageId: String): Boolean =
        messageId in ids(context, KEY_SHOWN_REPLY_IDS)

    fun markReplyShown(context: Context, messageId: String) =
        remember(context, KEY_SHOWN_REPLY_IDS, messageId)

    /** Heads-up notification for a new child message (parent device). */
    fun notifyParent(context: Context, message: Message) {
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, "자녀 메시지",
                    NotificationManager.IMPORTANCE_HIGH,
                ),
            )
        }
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            context, 4105, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            android.app.Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") android.app.Notification.Builder(context)
        }
        val notification = builder
            .setSmallIcon(R.drawable.ic_stat_remaining)
            .setContentTitle("${message.childName}의 메시지")
            .setContentText(message.text)
            .setStyle(
                android.app.Notification.BigTextStyle().bigText(message.text),
            )
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            manager.notify(4105, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted; parent home still lists it.
        }
    }
}
