package com.kimsh5725.studyreward.sync

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.kimsh5725.studyreward.domain.SyncDocument

/**
 * Executes a [com.kimsh5725.studyreward.domain.SyncPlan] against
 * Firestore (docs/FIREBASE.md).
 *
 * Safety properties, in order:
 *  - No `google-services.json` in the build -> no FirebaseApp ->
 *    every entry point is a no-op and the local queue is kept as-is.
 *    Plain CI builds therefore behave exactly like the pre-Firebase app.
 *  - Uploads are create-if-absent transactions on deterministic ids, so
 *    a retry after a partial upload never duplicates or overwrites.
 *  - A document is marked synced locally only after Firestore confirms
 *    it (created now, or already present from an earlier attempt).
 *  - One rejected document does not block the rest: e.g. CREDIT/PENALTY
 *    ledger entries are parent-only in firestore.rules, so on a child
 *    device they stay pending while SPEND/usage/lock docs upload.
 *    They upload later from a parent-authenticated device.
 *
 * Auth model (2026-12-23): child devices sign in anonymously; the
 * parent approves pairing by writing this uid into
 * families/{familyId}/devices/{deviceId}.authUid, and the rules check
 * that binding on every child write. Parent Google sign-in is a later
 * step and should link to this uid instead of replacing it where the
 * same device is used.
 */
object FirebaseSync {

    private const val PREFS = "firebase_sync"
    private const val KEY_FAMILY_ID = "family_id"
    private const val KEY_SYNCED_IDS = "synced_ids"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"

    data class UploadResult(
        val uploaded: Int,
        val alreadyPresent: Int,
        val failed: Int,
        val message: String,
    )

    fun isConfigured(context: Context): Boolean = try {
        FirebaseApp.getApps(context).isNotEmpty()
    } catch (e: Exception) {
        false
    }

    fun currentUid(context: Context): String? =
        if (isConfigured(context)) FirebaseAuth.getInstance().currentUser?.uid else null

    fun isAnonymous(context: Context): Boolean =
        isConfigured(context) &&
            FirebaseAuth.getInstance().currentUser?.isAnonymous == true

    /**
     * Child-device identity. No-op when unconfigured or already signed
     * in (anonymous or, later, a linked parent account).
     */
    fun ensureAnonymousAuth(context: Context, onDone: (String?) -> Unit = {}) {
        if (!isConfigured(context)) {
            onDone(null)
            return
        }
        val auth = FirebaseAuth.getInstance()
        val existing = auth.currentUser
        if (existing != null) {
            onDone(existing.uid)
            return
        }
        auth.signInAnonymously()
            .addOnSuccessListener { onDone(it.user?.uid) }
            .addOnFailureListener { onDone(null) }
    }

    fun familyId(context: Context): String? =
        prefs(context).getString(KEY_FAMILY_ID, null)?.takeIf { it.isNotBlank() }

    /** Interim manual link until the pairing flow sets this itself. */
    fun setFamilyId(context: Context, familyId: String?): Boolean {
        val value = familyId?.trim().orEmpty()
        if (value.isNotEmpty() && ('/' in value || value.length > 128)) return false
        prefs(context).edit().apply {
            if (value.isEmpty()) remove(KEY_FAMILY_ID) else putString(KEY_FAMILY_ID, value)
        }.apply()
        return true
    }

    fun syncedIds(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_SYNCED_IDS, emptySet())?.toSet() ?: emptySet()

    fun lastSyncMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_SYNC_MS, 0L)

    private fun markSynced(context: Context, id: String) {
        val next = syncedIds(context) + id
        prefs(context).edit().putStringSet(KEY_SYNCED_IDS, next).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Upload [docs] one by one. [onDone] runs on the main thread
     * (Firebase Tasks default executor) exactly once.
     */
    fun uploadPending(
        context: Context,
        docs: List<SyncDocument>,
        onDone: (UploadResult) -> Unit,
    ) {
        if (!isConfigured(context)) {
            onDone(
                UploadResult(
                    0, 0, docs.size,
                    "이 빌드에는 Firebase 설정이 없어요. 기록은 기기에 그대로 쌓여요.",
                ),
            )
            return
        }
        if (docs.isEmpty()) {
            onDone(UploadResult(0, 0, 0, "동기화할 기록이 없어요."))
            return
        }
        ensureAnonymousAuth(context) { uid ->
            if (uid == null) {
                onDone(
                    UploadResult(
                        0, 0, docs.size,
                        "Firebase 인증에 실패했어요. 네트워크를 확인해 주세요.",
                    ),
                )
                return@ensureAnonymousAuth
            }
            uploadNext(context, docs, 0, uid, 0, 0, 0, onDone)
        }
    }

    private fun uploadNext(
        context: Context,
        docs: List<SyncDocument>,
        index: Int,
        uid: String,
        uploaded: Int,
        alreadyPresent: Int,
        failed: Int,
        onDone: (UploadResult) -> Unit,
    ) {
        if (index >= docs.size) {
            if (uploaded + alreadyPresent > 0) {
                prefs(context).edit()
                    .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                    .apply()
            }
            val message = buildString {
                append("동기화 완료: 새로 ${uploaded}건")
                if (alreadyPresent > 0) append(", 이미 있음 ${alreadyPresent}건")
                if (failed > 0) {
                    append(", 대기 유지 ${failed}건")
                    append(" (부모 인증이 필요한 기록이거나 규칙·네트워크 문제예요)")
                }
            }
            onDone(UploadResult(uploaded, alreadyPresent, failed, message))
            return
        }
        val doc = docs[index]
        val ref = FirebaseFirestore.getInstance().document(doc.path)
        // authUid + server uploadedAt are what firestore.rules verify;
        // the plan itself stays pure/offline-testable.
        val fields = doc.fields + mapOf(
            "authUid" to uid,
            "uploadedAt" to FieldValue.serverTimestamp(),
        )
        FirebaseFirestore.getInstance().runTransaction { tx ->
            if (tx.get(ref).exists()) {
                false
            } else {
                tx.set(ref, fields)
                true
            }
        }.addOnSuccessListener { created ->
            markSynced(context, doc.id)
            uploadNext(
                context, docs, index + 1, uid,
                uploaded + if (created) 1 else 0,
                alreadyPresent + if (created) 0 else 1,
                failed, onDone,
            )
        }.addOnFailureListener {
            // Keep going: one parent-only CREDIT must not starve the
            // SPEND/usage/lock documents behind it. The failed id is
            // not marked synced, so the next run retries it.
            uploadNext(
                context, docs, index + 1, uid,
                uploaded, alreadyPresent, failed + 1, onDone,
            )
        }
    }
}
