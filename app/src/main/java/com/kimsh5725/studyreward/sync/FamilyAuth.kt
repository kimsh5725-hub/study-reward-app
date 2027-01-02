package com.kimsh5725.studyreward.sync

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.kimsh5725.studyreward.domain.CarryoverConfig
import com.kimsh5725.studyreward.domain.FamilyAdminState
import com.kimsh5725.studyreward.domain.ManagedChild
import com.kimsh5725.studyreward.domain.ManagedDevice
import com.kimsh5725.studyreward.domain.PairingCode
import com.kimsh5725.studyreward.domain.PairingRequestDoc
import com.kimsh5725.studyreward.domain.ParentJoinCode
import com.kimsh5725.studyreward.domain.ParentPinRecord
import com.kimsh5725.studyreward.domain.ParentRestore
import com.kimsh5725.studyreward.domain.QuestionAppliedMarker
import com.kimsh5725.studyreward.domain.QuestionPromptHash
import com.kimsh5725.studyreward.domain.QuestionSettings
import com.kimsh5725.studyreward.domain.QuestionSettingsComposer
import com.kimsh5725.studyreward.guard.ParentPinGate
import java.util.UUID

/**
 * Parent Google sign-in, family creation and child-device pairing
 * approval (docs/FIREBASE.md).
 *
 * Flow:
 *  1. Parent signs in with Google. On a device that already holds the
 *     anonymous child identity we LINK the Google credential to that
 *     uid instead of replacing it, so an existing device binding
 *     (devices/{id}.authUid) keeps working. Only when that Google
 *     account already exists as its own Firebase user do we fall back
 *     to a plain sign-in (the anonymous uid is then retired).
 *  2. [ensureFamily] finds the parent's family through the
 *     parentFamilies/{uid} pointer (a query over families/ cannot be
 *     proven against the get()-based membership rules), or creates
 *     families/{newId} with parentUids=[uid], childUids=[] exactly as
 *     firestore.rules require, plus the pointer and children docs.
 *  3. A child device (anonymous) creates pairingRequests/{6-digit}
 *     carrying only its uid and a label. The parent enters the code,
 *     picks which registered device it is, and [approvePairing]
 *     writes childUids + devices/{deviceId}.authUid/childIds and
 *     marks the request approved with the family/device ids. The
 *     child polls [checkPairing] and stores both ids locally; from
 *     then on its SPEND/usage/lock uploads satisfy the bound-device
 *     rules. The code itself is short-lived (10 minutes) and grants
 *     nothing until a signed-in parent approves it.
 *
 * Every entry point is a no-op with a Korean explanation when the
 * build has no google-services.json, matching [FirebaseSync].
 */
object FamilyAuth {

    private const val PREFS = "firebase_sync"
    private const val KEY_PAIRED_DEVICE_ID = "paired_device_id"
    private const val KEY_PAIRING_CODE = "pairing_code"
    private const val KEY_PAIRED_CHILD_IDS = "paired_child_ids"
    private const val KEY_PARENT_JOIN_CODE = "parent_join_code"

    data class Result(
        val ok: Boolean,
        val message: String,
        /** #193: children/devices restored from the server in this call. */
        val restoredChildren: Int = 0,
        val restoredDevices: Int = 0,
        /** Family linked but the roster download failed; retry before
         * adding a child, or a duplicate profile may be created. */
        val restoreFailed: Boolean = false,
    )

    /** Profile decided by the parent at approval time. The child
     * device creates no standalone profile first (2026-12-23), so
     * this payload is how the profile arrives there. */
    data class PairedProfile(
        val id: String,
        val name: String,
        val grade: Int,
        val level: Int,
        val colorName: String,
        val baseMinutesByWeekday: List<Int>,
    )

    data class PairingStatus(
        val approved: Boolean,
        val message: String,
        val code: String? = null,
        /** Parent-registered child ids bound to this device (v0.10.13). */
        val childIds: List<String> = emptyList(),
        val deviceId: String? = null,
        val profiles: List<PairedProfile> = emptyList(),
        /**
         * How the pairingRequests document was read (v0.10.37 review
         * MEDIUM 3): the child waiting screen keeps waiting on PENDING
         * and reports any other non-approved state instead of dropping
         * it silently. Null when the answer did not come from a doc read
         * (e.g. minting a request).
         */
        val state: PairingRequestDoc.State? = null,
        /** True when the read/listen failed (network, permission). */
        val error: Boolean = false,
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Raw Firebase messages ("Failed to get document because the
     * client is offline") mean nothing to parents; map the common
     * codes to short Korean guidance, keeping the code for support.
     */
    private fun friendlyError(e: Exception): String {
        val code = (e as? FirebaseFirestoreException)?.code
        val hint = when (code) {
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "서버에 연결하지 못했어요. 네트워크를 확인하고 잠시 뒤 다시 시도해 주세요"
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "권한이 없어요. 기기 날짜/시간 자동 설정과 로그인 상태를 확인해 주세요"
            FirebaseFirestoreException.Code.NOT_FOUND ->
                "찾는 정보가 없어요. 잠시 뒤 다시 시도해 주세요"
            FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                "로그인이 만료됐어요. 다시 로그인해 주세요"
            else -> "잠시 뒤 다시 시도해 주세요"
        }
        return if (code != null) "$hint (${code.name})" else hint
    }

    /** True when a non-anonymous (Google) parent account is signed in. */
    fun isParentSignedIn(context: Context): Boolean {
        if (!FirebaseSync.isConfigured(context)) return false
        val user = FirebaseAuth.getInstance().currentUser ?: return false
        return !user.isAnonymous
    }

    fun parentDisplayName(context: Context): String? {
        if (!isParentSignedIn(context)) return null
        return FirebaseAuth.getInstance().currentUser?.displayName
            ?.takeIf { it.isNotBlank() }
    }

    fun pairedDeviceId(context: Context): String? =
        prefs(context).getString(KEY_PAIRED_DEVICE_ID, null)
            ?.takeIf { it.isNotBlank() }

    /** Child ids the parent bound to this device at pairing approval. */
    fun pairedChildIds(context: Context): List<String> =
        prefs(context).getString(KEY_PAIRED_CHILD_IDS, null)
            ?.split(",")?.filter { it.isNotBlank() } ?: emptyList()

    fun pendingPairingCode(context: Context): String? =
        prefs(context).getString(KEY_PAIRING_CODE, null)
            ?.takeIf { PairingCode.isValid(it) }

    /**
     * Drops the stored pending code once it expired or no longer exists
     * on the server (v0.10.37 MEDIUM 3), so the waiting screen asks for
     * a fresh code instead of watching a dead one.
     */
    fun clearPendingPairingCode(context: Context) {
        prefs(context).edit().remove(KEY_PAIRING_CODE).apply()
    }

    /** Co-parent join request minted on this device, if any. */
    data class ParentJoinStatus(
        val approved: Boolean,
        val message: String,
        val code: String? = null,
        val familyId: String? = null,
    )

    /** What the approving parent sees before deciding. Name only:
     * the request document deliberately carries no email. */
    data class ParentJoinRequestInfo(
        val code: String,
        val requesterName: String,
        val expiresAtMs: Long,
    )

    fun pendingParentJoinCode(context: Context): String? =
        prefs(context).getString(KEY_PARENT_JOIN_CODE, null)
            ?.takeIf { ParentJoinCode.isValid(it) }

    @Volatile
    private var signInInFlight = false

    fun signInParent(activity: Activity, onDone: (Result) -> Unit) {
        if (!FirebaseSync.isConfigured(activity)) {
            onDone(Result(false, "이 빌드에는 Firebase 설정이 없어요."))
            return
        }
        if (isParentSignedIn(activity)) {
            onDone(Result(true, "이미 부모 계정으로 로그인돼 있어요."))
            return
        }
        // Double-tap / re-render must not launch the Google sheet twice.
        if (signInInFlight) return
        signInInFlight = true
        val finish: (Result) -> Unit = { result ->
            signInInFlight = false
            onDone(result)
        }
        val provider = OAuthProvider.newBuilder("google.com")
            .setScopes(listOf("email", "profile"))
            .addCustomParameter("prompt", "select_account")
            .build()
        val auth = FirebaseAuth.getInstance()
        val anonymous = auth.currentUser?.takeIf { it.isAnonymous }
        if (anonymous != null) {
            anonymous.startActivityForLinkWithProvider(activity, provider)
                .addOnSuccessListener {
                    finish(Result(true, "부모 Google 계정을 연결했어요."))
                }
                .addOnFailureListener { e ->
                    // The Google account is already a Firebase user of
                    // its own: linking is impossible, sign in as that
                    // user instead (anonymous uid is retired; pairing
                    // bindings for it must be re-approved).
                    if ((e as? FirebaseAuthException)?.errorCode ==
                        "ERROR_CREDENTIAL_ALREADY_IN_USE"
                    ) {
                        // Reuse the credential from the sheet the user
                        // just completed; launching a second sign-in
                        // sheet here is what made Google login appear
                        // twice. Only fall back to a new sheet when the
                        // collision carries no credential.
                        val credential =
                            (e as? FirebaseAuthUserCollisionException)
                                ?.updatedCredential
                        if (credential != null) {
                            auth.signInWithCredential(credential)
                                .addOnSuccessListener {
                                    finish(Result(true, "부모 Google 계정으로 로그인했어요."))
                                }
                                .addOnFailureListener { e2 ->
                                    finish(Result(false, "로그인에 실패했어요: ${friendlyError(e2)}"))
                                }
                        } else {
                        auth.startActivityForSignInWithProvider(activity, provider)
                            .addOnSuccessListener {
                                finish(Result(true, "부모 Google 계정으로 로그인했어요."))
                            }
                            .addOnFailureListener { e2 ->
                                finish(Result(false, "로그인에 실패했어요: ${friendlyError(e2)}"))
                            }
                        }
                    } else {
                        finish(Result(false, "로그인에 실패했어요: ${friendlyError(e)}"))
                    }
                }
        } else {
            auth.startActivityForSignInWithProvider(activity, provider)
                .addOnSuccessListener {
                    finish(Result(true, "부모 Google 계정으로 로그인했어요."))
                }
                .addOnFailureListener { e ->
                    finish(Result(false, "로그인에 실패했어요: ${friendlyError(e)}"))
                }
        }
    }

    /**
     * After parent sign-in: resolve or create this parent's family and
     * store its id locally. Children docs are (re)written so a family
     * created before a child was added still converges.
     *
     * #193 order matters: for a known family the server children/devices
     * roster is downloaded and merged into the local list FIRST, and
     * only the merged list is written back. Writing first (or not
     * restoring at all) left a data-cleared / spouse device with an
     * empty list, so the parent created a duplicate child id and had
     * to re-pair. A roster download failure still links the family but
     * reports [Result.restoreFailed] so the UI can warn before the
     * parent adds a child.
     */
    fun ensureFamily(
        context: Context,
        familyName: String,
        children: List<ManagedChild>,
        onDone: (Result) -> Unit,
    ) {
        if (!isParentSignedIn(context)) {
            onDone(Result(false, "먼저 부모 Google 로그인이 필요해요."))
            return
        }
        val uid = FirebaseAuth.getInstance().currentUser!!.uid
        val db = FirebaseFirestore.getInstance()
        db.collection("parentFamilies").document(uid).get()
            .addOnSuccessListener { pointer ->
                val knownId = pointer.getString("familyId")
                    ?.takeIf { it.isNotBlank() }
                if (knownId != null) {
                    FirebaseSync.setFamilyId(context, knownId)
                    restoreFamilyRoster(context) { restored, error ->
                        if (restored == null) {
                            // Link stands; push local children as before
                            // but flag that the roster is unknown.
                            writeChildren(db, knownId, children) {
                                onDone(
                                    Result(
                                        true,
                                        "가족에 연결됐지만 서버 자녀·기기 목록을 " +
                                            "내려받지 못했어요. 자녀를 새로 만들기 전에 " +
                                            "공통 설정에서 목록 복원을 다시 시도해 주세요. " +
                                            "(${error ?: "네트워크 확인"})",
                                        restoreFailed = true,
                                    ),
                                )
                            }
                        } else {
                            writeChildren(db, knownId, restored.state.children) {
                                val note = restoreNote(restored)
                                onDone(
                                    Result(
                                        true,
                                        "가족에 연결됐어요." +
                                            if (note.isBlank()) "" else " $note",
                                        restoredChildren =
                                            restored.restoredChildIds.size,
                                        restoredDevices =
                                            restored.restoredDeviceIds.size,
                                    ),
                                )
                            }
                        }
                    }
                } else {
                    createFamily(context, db, uid, familyName, children, onDone)
                }
            }
            .addOnFailureListener { e ->
                onDone(Result(false, "가족 정보를 확인하지 못했어요: ${friendlyError(e)}"))
            }
    }

    private fun createFamily(
        context: Context,
        db: FirebaseFirestore,
        uid: String,
        familyName: String,
        children: List<ManagedChild>,
        onDone: (Result) -> Unit,
    ) {
        val familyId = "family-" + UUID.randomUUID().toString()
        val batch = db.batch()
        batch.set(
            db.collection("families").document(familyId),
            mapOf(
                "familyName" to familyName.ifBlank { "우리 가족" },
                "parentUids" to listOf(uid),
                "childUids" to emptyList<String>(),
                "createdAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.set(
            db.collection("parentFamilies").document(uid),
            mapOf(
                "familyId" to familyId,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.commit()
            .addOnSuccessListener {
                FirebaseSync.setFamilyId(context, familyId)
                writeChildren(db, familyId, children) {
                    onDone(Result(true, "가족을 만들었어요. 이제 자녀 기기를 페어링할 수 있어요."))
                }
            }
            .addOnFailureListener { e ->
                onDone(Result(false, "가족을 만들지 못했어요: ${friendlyError(e)}"))
            }
    }

    /**
     * Profile-only fields (name/grade/level/colour) for a child document.
     * A profile edit must not overwrite base time / carryover / reward
     * settings with possibly stale values from this device (#6 review
     * MEDIUM): those live in [childPolicyFields] and only change through
     * [publishChildPolicy] or pairing approval.
     */
    private fun childProfileFields(child: ManagedChild): Map<String, Any?> = mapOf(
        "name" to child.name,
        "grade" to child.grade.toLong(),
        "level" to child.level.toLong(),
        "colorName" to child.colorName,
        "updatedAt" to FieldValue.serverTimestamp(),
    )

    /**
     * Policy document fields for one child (#6 P1-2): profile + weekday
     * base minutes, carryover rule and a client timestamp the child
     * device compares against what it already applied.
     */
    private fun childPolicyFields(
        child: ManagedChild,
        nowMs: Long,
    ): Map<String, Any?> = childProfileFields(child) + mapOf(
        "baseMinutesByWeekday" to child.baseMinutesByWeekday.map { it.toLong() },
        "carryoverEnabled" to child.carryoverConfig.enabled,
        "carryoverRatioPercent" to child.carryoverConfig.ratioPercent.toLong(),
        "carryoverMinScorePercent" to (child.carryoverConfig.minScorePercent ?: 0).toLong(),
        "policyUpdatedAtMs" to nowMs,
    )

    /**
     * Parent: push one child's full policy (base time, carryover, reward
     * settings) to families/{familyId}/children/{childId} (#6 P1-2).
     * Only a signed-in parent can write; the child device picks it up in
     * [fetchChildrenPolicy] on its next sync.
     */
    fun publishChildPolicy(
        context: Context,
        child: ManagedChild,
        rewardSettings: Map<String, Any?> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        onDone: (Boolean) -> Unit = {},
    ) {
        val fid = FirebaseSync.familyId(context)
        if (!isParentSignedIn(context) || fid == null) {
            onDone(false)
            return
        }
        val fields = childPolicyFields(child, nowMs).toMutableMap()
        if (rewardSettings.isNotEmpty()) fields["rewardSettings"] = rewardSettings
        FirebaseFirestore.getInstance()
            .collection("families").document(fid)
            .collection("children").document(child.id)
            .set(fields, SetOptions.merge())
            .addOnSuccessListener { onDone(true) }
            .addOnFailureListener { onDone(false) }
    }

    // v0.10.200 (Firestore quota): slow-changing collections were
    // re-read in full on every 30s auto-sync round. Throttle each
    // fetcher to its own TTL (stamped on success, so a failure
    // still retries next round) and pause all of them while the
    // global quota backoff runs.
    private fun fetchThrottled(
        context: Context,
        key: String,
        ttlMs: Long,
    ): Boolean {
        if (FirebaseSync.quotaBackedOff(context)) return true
        val last = context.getSharedPreferences(
            "quota_throttle", Context.MODE_PRIVATE,
        ).getLong(key, 0L)
        return System.currentTimeMillis() - last < ttlMs
    }

    private fun stampFetch(context: Context, key: String) {
        context.getSharedPreferences("quota_throttle", Context.MODE_PRIVATE)
            .edit().putLong(key, System.currentTimeMillis()).apply()
    }

    /**
     * Child device: download children policy documents changed since the
     * last applied timestamp and apply them to the local family state
     * (base minutes + carryover) and reward settings prefs (#6 P1-2).
     * Returns how many child documents were applied.
     */
    fun fetchChildrenPolicy(
        context: Context,
        onDone: (Int) -> Unit = {},
    ) {
        val fid = FirebaseSync.familyId(context)
        if (!FirebaseSync.isConfigured(context) || fid == null) {
            onDone(0)
            return
        }
        if (fetchThrottled(context, "children_policy", 180_000L)) {
            onDone(0)
            return
        }
        FirebaseFirestore.getInstance()
            .collection("families").document(fid)
            .collection("children").get()
            .addOnSuccessListener { snap ->
                stampFetch(context, "children_policy")
                var applied = 0
                val syncPrefs = context.getSharedPreferences(
                    "policy_sync", Context.MODE_PRIVATE,
                )
                for (doc in snap.documents) {
                    val childId = doc.id
                    val updatedAtMs =
                        (doc.get("policyUpdatedAtMs") as? Number)?.toLong() ?: 0L
                    val data = doc.data ?: continue
                    // Apply when the content changed, not only when
                    // the timestamp advanced: the timestamp gate
                    // could strand a reward-setting change forever
                    // when the parent clock ran behind the child's
                    // applied watermark (2026-12-28: 공부 문제 보상
                    // +10분이 자녀 기기에 닿지 않아 다 맞아도
                    // 지급되지 않음).
                    // Canonical content, not HashMap.toString()
                    // .hashCode(): map order is unspecified, the
                    // timestamp meta field must not count as a
                    // change, and a 32-bit hash can collide and
                    // strand a real change (Gemini review
                    // 2026-12-28). Keys are sorted recursively and
                    // policyUpdatedAtMs is excluded.
                    val contentKey = canonicalPolicyContent(data)
                    val appliedKey =
                        syncPrefs.getString("applied_content_$childId", null)
                    val appliedAt =
                        syncPrefs.getLong("applied_ms_$childId", 0L)
                    if (contentKey == appliedKey &&
                        updatedAtMs <= appliedAt
                    ) {
                        continue
                    }
                    if (applyRemotePolicy(context, childId, data)) {
                        syncPrefs.edit()
                            .putLong("applied_ms_$childId", updatedAtMs)
                            .putString("applied_content_$childId", contentKey)
                            .apply()
                        applied++
                    }
                }
                onDone(applied)
            }
            .addOnFailureListener { e ->
                FirebaseSync.noteQuotaFailure(context, e)
                onDone(0)
            }
    }

    /** Sorted, timestamp-free rendering of a policy doc for change detection. */
    internal fun canonicalPolicyContent(data: Map<String, Any?>): String {
        fun render(value: Any?): String = when (value) {
            null -> "null"
            is Map<*, *> -> value.entries
                .filter { it.key != "policyUpdatedAtMs" }
                .sortedBy { it.key.toString() }
                .joinToString(",", "{", "}") {
                    "${it.key}=${render(it.value)}"
                }
            is List<*> -> value.joinToString(",", "[", "]") { render(it) }
            is Number -> {
                val d = value.toDouble()
                if (d == d.toLong().toDouble()) d.toLong().toString()
                else d.toString()
            }
            else -> value.toString()
        }
        return render(data)
    }

    /** Applies one downloaded child policy; false when this device has no such child. */
    private fun applyRemotePolicy(
        context: Context,
        childId: String,
        data: Map<String, Any?>,
    ): Boolean {
        val prefs: SharedPreferences =
            context.getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
        val family = FamilyAdminState.deserialize(prefs.getString("family_admin_v1", null))
        val local = family.child(childId) ?: return false
        val base = (data["baseMinutesByWeekday"] as? List<*>)
            ?.mapNotNull { (it as? Number)?.toInt() }
            ?.takeIf { it.size == 7 }
            ?.map { it.coerceIn(0, 1439) }
            ?: local.baseMinutesByWeekday
        val hasCarry = data.containsKey("carryoverEnabled") ||
            data.containsKey("carryoverRatioPercent") ||
            data.containsKey("carryoverMinScorePercent")
        val carry = if (hasCarry) {
            CarryoverConfig(
                enabled = data["carryoverEnabled"] as? Boolean
                    ?: local.carryoverConfig.enabled,
                ratioPercent = (data["carryoverRatioPercent"] as? Number)
                    ?.toInt()?.coerceIn(0, 100)
                    ?: local.carryoverConfig.ratioPercent,
                minScorePercent = (data["carryoverMinScorePercent"] as? Number)
                    ?.toInt()?.takeIf { it in 1..100 },
            )
        } else {
            local.carryoverConfig
        }
        val updatedFamily = family.withRemotePolicy(childId, base, carry)
        if (updatedFamily != family) {
            prefs.edit().putString("family_admin_v1", updatedFamily.serialize()).apply()
        }
        @Suppress("UNCHECKED_CAST")
        val reward = data["rewardSettings"] as? Map<String, Any?>
        if (reward != null) {
            val editor = prefs.edit()
            fun str(key: String) {
                reward[key]?.let { editor.putString("$key@$childId", it.toString()) }
            }
            fun num(key: String) {
                (reward[key] as? Number)?.toInt()?.let {
                    editor.putInt("$key@$childId", it)
                }
            }
            fun flag(key: String) {
                (reward[key] as? Boolean)?.let {
                    editor.putBoolean("$key@$childId", it)
                }
            }
            str("reward_mode")
            str("minutes_per_point")
            str("threshold_score")
            str("threshold_minutes")
            str("score_bands")
            str("cap_minutes_per_attempt")
            str("cap_minutes_per_day")
            num("questions_per_run")
            flag("perfect_bonus_enabled")
            num("perfect_bonus_minutes")
            num("perfect_bonus_won")
            flag("perfect_bonus_cap_exempt")
            flag("allowance_enabled")
            str("allowance_won_per_point")
            str("allowance_cap_per_attempt")
            flag("challenge_enabled")
            num("challenge_bonus_minutes")
            num("study_completion_minutes")
            num("study_problem_minutes")
            num("study_completion_won")
            num("study_problem_won")
            // 문항 설정 본체·#203 프롬프트 (2026-12-27): 단원/난이도 체크,
            // 프롬프트·해석 규칙·반영 상태를 직렬화한 한 문자열로 동기화한다.
            // 뮤즈 리뷰 HIGH 1: 같은 프롬프트인데 원격이 PENDING이면 이미 APPLIED인
            // 이 기기의 상태를 되돌리지 않는다(부모 자동저장 재게시로 자녀/부모 로컬이
            // 다시 PENDING으로 되덮이지 않게). 다른 프롬프트면 원격을 그대로 따른다.
            val qsKey = "question_settings@$childId"
            val qsRaw = reward["question_settings"] as? String
            if (qsRaw != null) {
                if (qsRaw.isBlank()) {
                    editor.putString(qsKey, qsRaw)
                } else {
                    val localSettings = QuestionSettings.deserialize(
                        prefs.getString(qsKey, null) ?: prefs.getString("question_settings", null),
                    )
                    val merged = QuestionSettingsComposer.mergeIncomingPolicy(
                        localSettings, QuestionSettings.deserialize(qsRaw),
                    )
                    editor.putString(qsKey, merged.serialize())
                }
            }
            editor.apply()
        }
        return true
    }

    /**
     * Child device: record that [settings]'s prompt was actually applied to a quiz,
     * so the parent phone can show "반영 완료" (뮤즈 리뷰 HIGH 1).
     *
     * A child device cannot call [publishChildPolicy] (parent-only guard), but it can
     * create `families/{fid}/attempts/{id}` (firestore.rules: isChild + childUid +
     * submittedAt=server timestamp + int counts). No rules change is needed.
     * Document id is deterministic per (child, promptHash), so retries are idempotent;
     * the write is skipped when the document already exists.
     */
    fun publishQuestionApplied(
        context: Context,
        childId: String,
        settings: QuestionSettings,
        onDone: (Boolean) -> Unit = {},
    ) {
        val fid = FirebaseSync.familyId(context)
        if (!FirebaseSync.isConfigured(context) || fid == null) {
            onDone(false)
            return
        }
        val marker = QuestionSettingsComposer.appliedMarker(settings, childId) ?: run {
            onDone(false)
            return
        }
        val uid = FirebaseSync.currentUid(context)
        if (uid.isNullOrBlank()) {
            onDone(false)
            return
        }
        val db = FirebaseFirestore.getInstance()
        val ref = db.collection("families").document(fid)
            .collection("attempts")
            .document("qsa-$childId-${marker.promptHash}")
        ref.get()
            .addOnSuccessListener { existing ->
                if (existing.exists()) {
                    markQuestionAppliedSynced(context, childId, marker)
                    onDone(true)
                    return@addOnSuccessListener
                }
                ref.set(
                    mapOf(
                        "childUid" to uid,
                        "submittedAt" to FieldValue.serverTimestamp(),
                        "correctCount" to 0L,
                        "totalCount" to 0L,
                        "childId" to childId,
                        "deviceId" to (pairedDeviceId(context) ?: ""),
                        "kind" to KIND_QUESTION_SETTINGS_APPLIED,
                        "question_settings_applied" to marker.toMap(),
                    ),
                )
                    .addOnSuccessListener {
                        markQuestionAppliedSynced(context, childId, marker)
                        onDone(true)
                    }
                    .addOnFailureListener { onDone(false) }
            }
            .addOnFailureListener { onDone(false) }
    }

    /**
     * Parent device: read child-written `question_settings_applied` markers and merge
     * them into the local `question_settings@childId` prefs (PENDING → APPLIED).
     * Returns how many children's local settings changed.
     */
    fun fetchQuestionApplied(
        context: Context,
        onDone: (Int) -> Unit = {},
    ) {
        val fid = FirebaseSync.familyId(context)
        if (!FirebaseSync.isConfigured(context) || fid == null) {
            onDone(0)
            return
        }
        // Markers only accumulate; re-reading all of them every
        // 30s round was a pure quota leak. 10-minute TTL.
        if (fetchThrottled(context, "question_applied", 600_000L)) {
            onDone(0)
            return
        }
        FirebaseFirestore.getInstance()
            .collection("families").document(fid)
            .collection("attempts")
            .whereEqualTo("kind", KIND_QUESTION_SETTINGS_APPLIED)
            .get()
            .addOnSuccessListener { snap ->
                stampFetch(context, "question_applied")
                val markersByChild = mutableMapOf<String, MutableList<QuestionAppliedMarker>>()
                for (doc in snap.documents) {
                    val data = doc.data ?: continue
                    val childId = (data["childId"] as? String)?.takeIf { it.isNotBlank() }
                        ?: continue
                    val marker = QuestionAppliedMarker.fromMap(
                        childId, data["question_settings_applied"],
                    ) ?: continue
                    markersByChild.getOrPut(childId) { mutableListOf() } += marker
                }
                val prefs = context.getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
                val editor = prefs.edit()
                var changed = 0
                for ((childId, markers) in markersByChild) {
                    val key = "question_settings@$childId"
                    val local = QuestionSettings.deserialize(
                        prefs.getString(key, null) ?: prefs.getString("question_settings", null),
                    )
                    // 현재 부모 화면의 프롬프트와 같은 해시의 마커 중 가장 최근 것을 쓴다.
                    val hash = if (local.prompt.isBlank()) "" else QuestionPromptHash.of(local.prompt)
                    val marker = markers.filter { it.promptHash == hash }
                        .maxByOrNull { it.appliedAtMs }
                    if (marker != null) {
                        val merged = QuestionSettingsComposer.mergeRemoteApplied(local, marker)
                        if (merged != local) {
                            editor.putString(key, merged.serialize())
                            changed++
                        }
                    }
                    // 다음 자동저장이 같은 프롬프트를 다시 PENDING으로 덮지 않도록
                    // 마지막 적용 마커를 해시와 상관없이 캐시해 둔다.
                    markers.maxByOrNull { it.appliedAtMs }?.let {
                        editor.putString("question_applied_marker@$childId", it.serialize())
                    }
                }
                editor.apply()
                onDone(changed)
            }
            .addOnFailureListener { e ->
                FirebaseSync.noteQuotaFailure(context, e)
                onDone(0)
            }
    }

    /** 마지막으로 확인한 자녀 기기의 적용 마커(로컬 캐시). 없으면 null. */
    fun cachedAppliedMarker(context: Context, childId: String): QuestionAppliedMarker? =
        QuestionAppliedMarker.deserialize(
            context.getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
                .getString("question_applied_marker@$childId", null),
        )

    private fun markQuestionAppliedSynced(
        context: Context,
        childId: String,
        marker: QuestionAppliedMarker,
    ) {
        context.getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
            .edit()
            .putString("question_applied_synced@$childId", marker.promptHash)
            .apply()
    }

    /** 이 프롬프트 해시를 이미 자녀 기기에 적용했다고 기록했는지(재시도 생략용). */
    fun isQuestionAppliedSynced(context: Context, childId: String, promptHash: String): Boolean =
        context.getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
            .getString("question_applied_synced@$childId", null) == promptHash

    private const val KIND_QUESTION_SETTINGS_APPLIED = "question_settings_applied"

    private fun writeChildren(
        db: FirebaseFirestore,
        familyId: String,
        children: List<ManagedChild>,
        onDone: () -> Unit,
    ) {
        if (children.isEmpty()) {
            onDone()
            return
        }
        val batch = db.batch()
        for (child in children) {
            batch.set(
                db.collection("families").document(familyId)
                    .collection("children").document(child.id),
                // Merge profile-only fields: editing a name/grade/colour
                // must never overwrite base time / carryover / rewardSettings
                // with stale values (#6 review MEDIUM).
                childProfileFields(child),
                SetOptions.merge(),
            )
        }
        // Children docs are best-effort convergence; the family link
        // itself already succeeded, so report success either way and
        // let the next ensureFamily retry.
        batch.commit()
            .addOnSuccessListener { onDone() }
            .addOnFailureListener { onDone() }
    }

    /** Server children/devices roster as downloaded (#193). */
    data class FamilyRoster(
        val children: List<ParentRestore.RemoteChild>,
        val devices: List<ParentRestore.RemoteDevice>,
    )

    private fun restoreNote(result: ParentRestore.MergeResult): String {
        val parts = mutableListOf<String>()
        if (result.restoredChildIds.isNotEmpty()) {
            parts += "서버 자녀 ${result.restoredChildIds.size}명을 복원했어요"
        }
        if (result.restoredDeviceIds.isNotEmpty()) {
            parts += "기기 ${result.restoredDeviceIds.size}대를 복원했어요"
        }
        if (result.removedArchivedChildIds.isNotEmpty()) {
            parts += "보관된 자녀 ${result.removedArchivedChildIds.size}명은 목록에서 뺐어요"
        }
        return if (parts.isEmpty()) "" else parts.joinToString(", ") + "."
    }

    /**
     * Parent: download families/{familyId}/children + devices. Reads
     * only; merging into local state is [restoreFamilyRoster]'s job.
     * Archived (soft-deleted) docs are included so the 정리 screen can
     * show and un-archive them.
     */
    fun fetchFamilyRoster(
        context: Context,
        onDone: (FamilyRoster?, String?) -> Unit,
    ) {
        val fid = FirebaseSync.familyId(context)
        if (!isParentSignedIn(context) || fid == null) {
            onDone(null, "먼저 부모 Google 로그인과 가족 연결이 필요해요.")
            return
        }
        val familyRef = FirebaseFirestore.getInstance()
            .collection("families").document(fid)
        familyRef.collection("children").get()
            .addOnSuccessListener { childSnap ->
                val children = childSnap.documents.mapNotNull { doc ->
                    val name = doc.getString("name")
                        ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    @Suppress("UNCHECKED_CAST")
                    val base = (doc.get("baseMinutesByWeekday") as? List<*>)
                        ?.mapNotNull { (it as? Number)?.toInt() }
                        ?.takeIf { it.size == 7 }
                        ?: FamilyAdminState.DEFAULT_BASE_MINUTES
                    ParentRestore.RemoteChild(
                        id = doc.id,
                        name = name,
                        grade = (doc.getLong("grade") ?: 1L).toInt(),
                        level = (doc.getLong("level") ?: 1L).toInt(),
                        colorName = doc.getString("colorName") ?: "coral",
                        baseMinutesByWeekday = base,
                        carryoverConfig = CarryoverConfig(
                            enabled = doc.getBoolean("carryoverEnabled") ?: true,
                            ratioPercent = (doc.getLong("carryoverRatioPercent")
                                ?: 50L).toInt().coerceIn(0, 100),
                            minScorePercent =
                                (doc.getLong("carryoverMinScorePercent") ?: 0L)
                                    .toInt().takeIf { it in 1..100 },
                        ),
                        archived = doc.getBoolean("archived") == true,
                    )
                }
                familyRef.collection("devices").get()
                    .addOnSuccessListener { deviceSnap ->
                        // v0.10.228: backfill archived=false on
                        // legacy device docs that predate the field,
                        // so the frequent heartbeat fetch can exclude
                        // archived devices server-side
                        // (whereEqualTo archived=false misses docs
                        // without the field). Parent-only path.
                        for (doc in deviceSnap.documents) {
                            if (!doc.contains("archived")) {
                                doc.reference.update(
                                    mapOf<String, Any>(
                                        "archived" to false,
                                    ),
                                ).addOnFailureListener { }
                            }
                        }
                        val devices = deviceSnap.documents.mapNotNull { doc ->
                            val name = doc.getString("name")
                                ?.takeIf { it.isNotBlank() }
                                ?: return@mapNotNull null
                            @Suppress("UNCHECKED_CAST")
                            val childIds =
                                (doc.get("childIds") as? List<*>)
                                    ?.filterIsInstance<String>()
                                    ?: emptyList()
                            ParentRestore.RemoteDevice(
                                id = doc.id,
                                name = name,
                                deviceType =
                                    doc.getString("deviceType") ?: "tablet",
                                childIds = childIds,
                                paired = !doc.getString("authUid")
                                    .isNullOrBlank(),
                                archived = doc.getBoolean("archived") == true,
                            )
                        }
                        onDone(FamilyRoster(children, devices), null)
                    }
                    .addOnFailureListener { e ->
                        onDone(null, friendlyError(e))
                    }
            }
            .addOnFailureListener { e -> onDone(null, friendlyError(e)) }
    }

    /**
     * Parent: download the roster and merge it into the local
     * family_admin_v1 state by server id (#193), persisting the merged
     * state. Reward settings ride along via [fetchChildrenPolicy]
     * afterwards (a fresh device has no applied policy timestamp, so
     * the stored policy applies in full).
     */
    fun restoreFamilyRoster(
        context: Context,
        onDone: (ParentRestore.MergeResult?, String?) -> Unit,
    ) {
        fetchFamilyRoster(context) { roster, error ->
            if (roster == null) {
                onDone(null, error)
                return@fetchFamilyRoster
            }
            val prefs = context.getSharedPreferences(
                "parent_settings", Context.MODE_PRIVATE,
            )
            val local = FamilyAdminState.deserialize(
                prefs.getString("family_admin_v1", null),
            )
            // Sample children (child-1/child-2) on a never-edited
            // install must not survive a real restore or be pushed to
            // the server as duplicates.
            val base = if (prefs.getString("family_admin_v1", null) == null) {
                FamilyAdminState()
            } else {
                local
            }
            val merged = ParentRestore.merge(
                base, roster.children, roster.devices,
                System.currentTimeMillis(),
            )
            prefs.edit()
                .putString("family_admin_v1", merged.state.serialize())
                .apply()
            // onDone only after the policy (reward settings) lands:
            // opening the UI first let a parent open reward settings
            // on defaults and overwrite the server copy (Gemini
            // review 2026-12-25).
            fetchChildrenPolicy(context) { onDone(merged, null) }
        }
    }

    /**
     * Parent: archive (soft-delete) one child (#193). Hard delete is
     * denied by firestore.rules (children/devices delete: false, and
     * family childUids can only grow), so the doc stays with
     * archived=true, device links to it are removed (a device left
     * with no child is archived too), and the reward ledger entries
     * under the old child id are deliberately left untouched — the UI
     * says so before confirming. Un-archive restores the same id, so
     * the ledger reconnects.
     */
    fun setChildArchived(
        context: Context,
        childId: String,
        archived: Boolean,
        onDone: (Result) -> Unit,
    ) {
        val fid = FirebaseSync.familyId(context)
        if (!isParentSignedIn(context) || fid == null) {
            onDone(Result(false, "먼저 부모 Google 로그인과 가족 연결이 필요해요."))
            return
        }
        val db = FirebaseFirestore.getInstance()
        val familyRef = db.collection("families").document(fid)
        familyRef.collection("devices").get()
            .addOnSuccessListener { deviceSnap ->
                val batch = db.batch()
                batch.set(
                    familyRef.collection("children").document(childId),
                    mapOf(
                        "archived" to archived,
                        "archivedAt" to if (archived) {
                            FieldValue.serverTimestamp()
                        } else {
                            null
                        },
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                    SetOptions.merge(),
                )
                if (archived) {
                    for (doc in deviceSnap.documents) {
                        @Suppress("UNCHECKED_CAST")
                        val childIds = (doc.get("childIds") as? List<*>)
                            ?.filterIsInstance<String>() ?: continue
                        if (childId !in childIds) continue
                        val remaining = childIds.filterNot { it == childId }
                        batch.set(
                            doc.reference,
                            mapOf(
                                "childIds" to remaining,
                                "archived" to remaining.isEmpty(),
                                "updatedAt" to FieldValue.serverTimestamp(),
                            ),
                            SetOptions.merge(),
                        )
                    }
                }
                batch.commit()
                    .addOnSuccessListener {
                        onDone(
                            Result(
                                true,
                                if (archived) {
                                    "자녀를 보관했어요. 보상 원장 기록은 " +
                                        "그대로 남아 있고, 보관 목록에서 " +
                                        "복원하면 같은 기록으로 다시 연결돼요."
                                } else {
                                    "자녀를 복원했어요. 기기 연결은 다시 " +
                                        "페어링해야 해요."
                                },
                            ),
                        )
                    }
                    .addOnFailureListener { e ->
                        onDone(
                            Result(
                                false,
                                "서버에 반영하지 못했어요: ${friendlyError(e)}",
                            ),
                        )
                    }
            }
            .addOnFailureListener { e ->
                onDone(Result(false, "기기 목록을 읽지 못했어요: ${friendlyError(e)}"))
            }
    }

    /**
     * Child device: mint a pairing code. Refuses while a parent
     * account is signed in, because the request must carry the
     * anonymous uid that will later upload as the bound device.
     */
    fun createPairingRequest(
        context: Context,
        deviceLabel: String,
        onDone: (PairingStatus) -> Unit,
    ) {
        if (!FirebaseSync.isConfigured(context)) {
            onDone(PairingStatus(false, "이 빌드에는 Firebase 설정이 없어요."))
            return
        }
        if (isParentSignedIn(context)) {
            onDone(
                PairingStatus(
                    false,
                    "부모 계정이 로그인된 기기예요. 자녀 기기에서 코드를 받아 주세요.",
                ),
            )
            return
        }
        FirebaseSync.ensureAnonymousAuth(context) { uid ->
            if (uid == null) {
                onDone(PairingStatus(false, "Firebase 인증에 실패했어요. 네트워크를 확인해 주세요."))
                return@ensureAnonymousAuth
            }
            mintCode(context, uid, deviceLabel, attemptsLeft = 5, onDone)
        }
    }

    private fun mintCode(
        context: Context,
        uid: String,
        deviceLabel: String,
        attemptsLeft: Int,
        onDone: (PairingStatus) -> Unit,
    ) {
        val code = PairingCode.generate()
        val db = FirebaseFirestore.getInstance()
        val ref = db.collection("pairingRequests").document(code)
        val nowMs = System.currentTimeMillis()
        // Create-only via a plain set(), never a transaction get():
        // reading a not-yet-existing pairingRequests doc is denied by
        // the rules (resource is null), which surfaced on the child
        // tablet as PERMISSION_DENIED before any write happened
        // (2026-12-23). If the code collides with an existing request,
        // the update rules (authUid immutable, owner may only cancel)
        // deny the set, and we retry with a fresh code.
        ref.set(
            mapOf(
                "authUid" to uid,
                "deviceLabel" to deviceLabel.take(40),
                "status" to "pending",
                "createdAt" to FieldValue.serverTimestamp(),
                "expiresAtMs" to nowMs + PairingCode.ISSUE_TTL_MS,
            ),
        ).addOnSuccessListener {
            prefs(context).edit().putString(KEY_PAIRING_CODE, code).apply()
            onDone(
                PairingStatus(
                    false,
                    "부모님 기기에서 이 코드를 입력해 승인해 주세요. 9분 동안 유효해요.",
                    code = code,
                ),
            )
        }.addOnFailureListener { e ->
            val denied = (e as? FirebaseFirestoreException)?.code ==
                FirebaseFirestoreException.Code.PERMISSION_DENIED
            if (denied && attemptsLeft > 1) {
                mintCode(context, uid, deviceLabel, attemptsLeft - 1, onDone)
            } else {
                onDone(PairingStatus(false, "페어링 요청에 실패했어요: ${friendlyError(e)}"))
            }
        }
    }

    /**
     * Backward compatibility (2026-12-23): an older parent build
     * approves without the childProfiles payload, but it has always
     * written families/{familyId}/children/{childId}. A new child
     * build reads the profile from there instead of ending up with
     * no profile. New fields are only ever added; old builds ignore
     * them and keep using childIds.
     */
    private fun fetchProfiles(
        familyId: String,
        childIds: List<String>,
        onDone: (List<PairedProfile>) -> Unit,
    ) {
        if (childIds.isEmpty()) {
            onDone(emptyList())
            return
        }
        val db = FirebaseFirestore.getInstance()
        val found = mutableListOf<PairedProfile>()
        fun next(index: Int) {
            if (index >= childIds.size) {
                onDone(found)
                return
            }
            val childId = childIds[index]
            db.collection("families").document(familyId)
                .collection("children").document(childId).get()
                .addOnSuccessListener { doc ->
                    val name = doc.getString("name")
                    if (!name.isNullOrBlank()) {
                        @Suppress("UNCHECKED_CAST")
                        val base = (doc.get("baseMinutesByWeekday") as? List<Number>)
                            ?.map { it.toInt().coerceIn(0, 1439) }
                            ?.takeIf { it.size == 7 }
                            ?: listOf(20, 20, 20, 20, 30, 60, 60)
                        found.add(
                            PairedProfile(
                                id = childId,
                                name = name,
                                grade = (doc.getLong("grade") ?: 1L)
                                    .toInt().coerceIn(1, 6),
                                level = (doc.getLong("level") ?: 1L)
                                    .toInt().coerceIn(1, 5),
                                colorName = doc.getString("colorName") ?: "coral",
                                baseMinutesByWeekday = base,
                            ),
                        )
                    }
                    next(index + 1)
                }
                .addOnFailureListener { next(index + 1) }
        }
        next(0)
    }

    /** Child device: has the parent approved our pending code yet? */
    fun checkPairing(context: Context, onDone: (PairingStatus) -> Unit) {
        val code = pendingPairingCode(context)
        if (code == null) {
            onDone(PairingStatus(false, "대기 중인 페어링 코드가 없어요."))
            return
        }
        if (!FirebaseSync.isConfigured(context)) {
            onDone(PairingStatus(false, "이 빌드에는 Firebase 설정이 없어요.", code))
            return
        }
        FirebaseFirestore.getInstance()
            .collection("pairingRequests").document(code).get()
            .addOnSuccessListener { doc ->
                resolvePairingDocument(context, doc, code, onDone)
            }
            .addOnFailureListener { e ->
                onDone(
                    PairingStatus(
                        false,
                        "승인 여부를 확인하지 못했어요: ${friendlyError(e)}",
                        code,
                        error = true,
                    ),
                )
            }
    }

    /**
     * Child device: live approval watcher for the foreground waiting
     * screen (v0.10.36). A single-document snapshot listener fires as
     * soon as the parent approves, so the child device finishes pairing
     * without a manual "승인 확인" tap. Callers hold the returned
     * registration only while the waiting screen is in the foreground
     * and remove() it on pause / screen change / destroy (battery: no
     * listener while the app is in the background).
     *
     * Returns null when Firebase is not configured or [code] is not a
     * valid pending code.
     */
    fun listenPairing(
        context: Context,
        code: String,
        onStatus: (PairingStatus) -> Unit,
    ): ListenerRegistration? {
        if (!PairingCode.isValid(code)) return null
        if (!FirebaseSync.isConfigured(context)) return null
        val appContext = context.applicationContext
        return FirebaseFirestore.getInstance()
            .collection("pairingRequests").document(code)
            .addSnapshotListener { doc, error ->
                if (error != null) {
                    onStatus(
                        PairingStatus(
                            false,
                            "승인 여부를 확인하지 못했어요: ${friendlyError(error)}",
                            code,
                            error = true,
                        ),
                    )
                    return@addSnapshotListener
                }
                if (doc == null) return@addSnapshotListener
                resolvePairingDocument(appContext, doc, code, onStatus)
            }
    }

    /**
     * Shared decision for [checkPairing] and [listenPairing]: read a
     * pairingRequests/{code} document and, once the parent approved it,
     * store the family/device binding locally and report the approved
     * profiles (falling back to the children docs for an older parent
     * build that sends no childProfiles payload).
     */
    private fun resolvePairingDocument(
        context: Context,
        doc: DocumentSnapshot,
        code: String,
        onDone: (PairingStatus) -> Unit,
    ) {
        val parsed = PairingRequestDoc.parse(
            if (doc.exists()) doc.data else null,
            System.currentTimeMillis(),
        )
        when (parsed.state) {
            PairingRequestDoc.State.MISSING ->
                onDone(
                    PairingStatus(
                        false, "페어링 요청을 찾지 못했어요. 코드를 다시 받아 주세요.", code,
                        state = parsed.state,
                    ),
                )
            PairingRequestDoc.State.INCOMPLETE ->
                onDone(
                    PairingStatus(
                        false,
                        "승인 정보가 완전하지 않아요. 부모님께 다시 승인해 달라고 해 주세요.",
                        code,
                        state = parsed.state,
                    ),
                )
            PairingRequestDoc.State.EXPIRED ->
                onDone(
                    PairingStatus(
                        false, "코드가 만료됐어요. 새 코드를 받아 주세요.", code,
                        state = parsed.state,
                    ),
                )
            PairingRequestDoc.State.PENDING ->
                onDone(
                    PairingStatus(
                        false, "아직 승인 대기 중이에요.", code,
                        state = parsed.state,
                    ),
                )
            PairingRequestDoc.State.APPROVED -> {
                val familyId = parsed.familyId!!
                val deviceId = parsed.deviceId!!
                FirebaseSync.setFamilyId(context, familyId)
                prefs(context).edit()
                    .putString(KEY_PAIRED_DEVICE_ID, deviceId)
                    .putString(KEY_PAIRED_CHILD_IDS, parsed.childIds.joinToString(","))
                    .remove(KEY_PAIRING_CODE)
                    .apply()
                fun finish(resolved: List<PairedProfile>) {
                    onDone(
                        PairingStatus(
                            true,
                            "페어링이 완료됐어요. 이제 기록이 가족으로 동기화돼요.",
                            code,
                            childIds = parsed.childIds,
                            deviceId = deviceId,
                            profiles = resolved,
                            state = parsed.state,
                        ),
                    )
                }
                if (parsed.profiles.isNotEmpty()) {
                    finish(parsed.profiles.map { it.toPairedProfile() })
                } else {
                    // Older parent build: no payload, read the children
                    // docs it already wrote.
                    fetchProfiles(familyId, parsed.childIds) { finish(it) }
                }
            }
        }
    }

    private fun PairingRequestDoc.Profile.toPairedProfile() = PairedProfile(
        id = id,
        name = name,
        grade = grade,
        level = level,
        colorName = colorName,
        baseMinutesByWeekday = baseMinutesByWeekday,
    )

    /**
     * Parent device: approve [code] as registered [device]. Writes
     * the membership + device binding the rules check, in one batch.
     */
    fun approvePairing(
        context: Context,
        code: String,
        device: ManagedDevice,
        children: List<ManagedChild>,
        onDone: (Result) -> Unit,
    ) {
        val normalized = code.trim()
        if (!PairingCode.isValid(normalized)) {
            onDone(Result(false, "코드는 숫자 6자리예요."))
            return
        }
        if (!isParentSignedIn(context)) {
            onDone(Result(false, "먼저 부모 Google 로그인이 필요해요."))
            return
        }
        val familyId = FirebaseSync.familyId(context)
        if (familyId == null) {
            onDone(Result(false, "먼저 가족을 만들어 주세요."))
            return
        }
        val db = FirebaseFirestore.getInstance()
        val requestRef = db.collection("pairingRequests").document(normalized)
        requestRef.get()
            .addOnSuccessListener { request ->
                val childUid = request.getString("authUid")
                when {
                    !request.exists() || childUid.isNullOrBlank() ->
                        onDone(Result(false, "그 코드의 페어링 요청을 찾지 못했어요."))
                    request.getString("status") != "pending" ->
                        onDone(Result(false, "이미 처리된 코드예요. 자녀 기기에서 새 코드를 받아 주세요."))
                    (request.getLong("expiresAtMs") ?: 0L) < System.currentTimeMillis() ->
                        onDone(Result(false, "코드가 만료됐어요. 자녀 기기에서 새 코드를 받아 주세요."))
                    else -> {
                        val familyRef = db.collection("families").document(familyId)
                        familyRef.get()
                            .addOnSuccessListener { family ->
                                @Suppress("UNCHECKED_CAST")
                                val parentUids =
                                    (family.get("parentUids") as? List<String>) ?: emptyList()
                                @Suppress("UNCHECKED_CAST")
                                val childUids =
                                    (family.get("childUids") as? List<String>) ?: emptyList()
                                val batch = db.batch()
                                batch.update(
                                    familyRef,
                                    mapOf<String, Any>(
                                        "parentUids" to parentUids,
                                        "childUids" to (childUids + childUid).distinct(),
                                    ),
                                )
                                batch.set(
                                    familyRef.collection("devices").document(device.id),
                                    mapOf(
                                        "name" to device.name,
                                        "deviceType" to device.deviceType,
                                        "childIds" to device.childIds,
                                        "authUid" to childUid,
                                        "pairedAt" to FieldValue.serverTimestamp(),
                                        // Re-pairing an archived device
                                        // (child archived -> device
                                        // archived) must un-archive it,
                                        // or ParentRestore skips it on
                                        // every later login (Gemini
                                        // review 2026-12-25).
                                        "archived" to false,
                                    ),
                                    // Merge: re-pairing must not wipe the
                                    // per-device allowed-app policy or the
                                    // published installed-app list.
                                    SetOptions.merge(),
                                )
                                for (child in children.filter { it.id in device.childIds }) {
                                    batch.set(
                                        familyRef.collection("children").document(child.id),
                                        // archived=false: pairing a child
                                        // back in un-archives it too, same
                                        // reason as the device above.
                                        childPolicyFields(
                                            child,
                                            nowMs = System.currentTimeMillis(),
                                        ) + mapOf<String, Any?>("archived" to false),
                                        // Merge: pairing approval must not wipe
                                        // rewardSettings published earlier.
                                        SetOptions.merge(),
                                    )
                                }
                                batch.update(
                                    requestRef,
                                    mapOf(
                                        "status" to "approved",
                                        "familyId" to familyId,
                                        "deviceId" to device.id,
                                        "childIds" to device.childIds,
                                        // Profile(s) travel with the approval:
                                        // the child device has no standalone
                                        // profile before pairing (2026-12-23).
                                        "childProfiles" to children
                                            .filter { it.id in device.childIds }
                                            .map { child ->
                                                mapOf(
                                                    "id" to child.id,
                                                    "name" to child.name,
                                                    "grade" to child.grade.toLong(),
                                                    "level" to child.level.toLong(),
                                                    "colorName" to child.colorName,
                                                    "baseMinutesByWeekday" to
                                                        child.baseMinutesByWeekday
                                                            .map { it.toLong() },
                                                )
                                            },
                                        "approvedAt" to FieldValue.serverTimestamp(),
                                    ),
                                )
                                batch.commit()
                                    .addOnSuccessListener {
                                        onDone(
                                            Result(
                                                true,
                                                "${device.name} 페어링을 승인했어요. " +
                                                    "자녀 기기가 승인을 자동으로 받아 연결돼요.",
                                            ),
                                        )                                    }
                                    .addOnFailureListener { e ->
                                        onDone(Result(false, "승인에 실패했어요: ${friendlyError(e)}"))
                                    }
                            }
                            .addOnFailureListener { e ->
                                onDone(Result(false, "가족 정보를 읽지 못했어요: ${friendlyError(e)}"))
                            }
                    }
                }
            }
            .addOnFailureListener { e ->
                onDone(Result(false, "페어링 요청을 읽지 못했어요: ${friendlyError(e)}"))
            }
    }


    /**
     * Joining parent: mint a "P-" join-request code instead of
     * creating a second family. An existing parent enters the code
     * in 공통 설정 and approves; until then this account has no
     * access to that family. Initial implementation only
     * (2026-12-24): real spouse testing waits for stabilization.
     */
    fun createParentJoinRequest(
        context: Context,
        onDone: (ParentJoinStatus) -> Unit,
    ) {
        if (!FirebaseSync.isConfigured(context)) {
            onDone(ParentJoinStatus(false, "이 빌드에는 Firebase 설정이 없어요."))
            return
        }
        if (!isParentSignedIn(context)) {
            onDone(ParentJoinStatus(false, "먼저 부모 Google 로그인이 필요해요."))
            return
        }
        val user = FirebaseAuth.getInstance().currentUser!!
        mintJoinCode(context, user.uid, user.displayName ?: "", attemptsLeft = 5, onDone)
    }

    private fun mintJoinCode(
        context: Context,
        uid: String,
        displayName: String,
        attemptsLeft: Int,
        onDone: (ParentJoinStatus) -> Unit,
    ) {
        val code = ParentJoinCode.generate()
        val ref = FirebaseFirestore.getInstance()
            .collection("parentJoinRequests").document(code)
        // Create-only set(), same collision-retry pattern as pairing:
        // if the code already exists the update rules deny the set.
        ref.set(
            mapOf(
                "requesterUid" to uid,
                "requesterName" to displayName.take(40),
                "status" to "pending",
                "createdAt" to FieldValue.serverTimestamp(),
                "expiresAtMs" to System.currentTimeMillis() + ParentJoinCode.ISSUE_TTL_MS,
            ),
        ).addOnSuccessListener {
            prefs(context).edit().putString(KEY_PARENT_JOIN_CODE, code).apply()
            onDone(
                ParentJoinStatus(
                    false,
                    "기존 가족 구성원에게 이 코드를 알려 주세요. 9분 동안 유효해요.",
                    code = code,
                ),
            )
        }.addOnFailureListener { e ->
            val denied = (e as? FirebaseFirestoreException)?.code ==
                FirebaseFirestoreException.Code.PERMISSION_DENIED
            if (denied && attemptsLeft > 1) {
                mintJoinCode(context, uid, displayName, attemptsLeft - 1, onDone)
            } else {
                onDone(ParentJoinStatus(false, "가입 요청에 실패했어요: ${friendlyError(e)}"))
            }
        }
    }

    /** Joining parent: has an existing parent approved our code yet? */
    fun checkParentJoin(context: Context, onDone: (ParentJoinStatus) -> Unit) {
        val code = pendingParentJoinCode(context)
        if (code == null) {
            onDone(ParentJoinStatus(false, "대기 중인 가입 요청 코드가 없어요."))
            return
        }
        if (!isParentSignedIn(context)) {
            onDone(ParentJoinStatus(false, "먼저 부모 Google 로그인이 필요해요.", code))
            return
        }
        val uid = FirebaseAuth.getInstance().currentUser!!.uid
        val db = FirebaseFirestore.getInstance()
        db.collection("parentJoinRequests").document(code).get()
            .addOnSuccessListener { doc ->
                when {
                    !doc.exists() ->
                        onDone(ParentJoinStatus(false, "가입 요청을 찾지 못했어요. 코드를 다시 받아 주세요.", code))
                    doc.getString("status") == "approved" -> {
                        val familyId = doc.getString("familyId")
                        if (familyId.isNullOrBlank()) {
                            onDone(ParentJoinStatus(false, "승인 정보가 완전하지 않아요. 다시 요청해 주세요.", code))
                        } else {
                            // Point this account at the joined family.
                            // If this account had already created its
                            // own empty family, the pointer switch
                            // abandons it (initial implementation).
                            FirebaseSync.setFamilyId(context, familyId)
                            prefs(context).edit().remove(KEY_PARENT_JOIN_CODE).apply()
                            db.collection("parentFamilies").document(uid).set(
                                mapOf(
                                    "familyId" to familyId,
                                    "updatedAt" to FieldValue.serverTimestamp(),
                                ),
                            ).addOnSuccessListener {
                                // #193: a joining spouse starts with an
                                // empty local list; restore the server
                                // children/devices before reporting done
                                // so they do not create duplicates.
                                restoreFamilyRoster(context) { restored, _ ->
                                    val note = restored?.let { restoreNote(it) }
                                        .orEmpty()
                                    onDone(
                                        ParentJoinStatus(
                                            true,
                                            "가족에 공동 부모로 합류했어요." +
                                                when {
                                                    note.isNotBlank() -> " $note"
                                                    restored == null ->
                                                        " 서버 자녀·기기 목록을 " +
                                                            "내려받지 못했으니 자녀를 " +
                                                            "새로 만들기 전에 공통 " +
                                                            "설정에서 목록 복원을 " +
                                                            "다시 시도해 주세요."
                                                    else -> ""
                                                },
                                            familyId = familyId,
                                        ),
                                    )
                                }
                            }.addOnFailureListener {
                                onDone(
                                    ParentJoinStatus(
                                        true,
                                        "가족에 합류했어요. (연결 정보 저장만 실패했으니 다음 로그인 때 다시 확인해 주세요)",
                                        familyId = familyId,
                                    ),
                                )
                            }
                        }
                    }
                    doc.getString("status") == "rejected" -> {
                        prefs(context).edit().remove(KEY_PARENT_JOIN_CODE).apply()
                        onDone(ParentJoinStatus(false, "가입 요청이 거절됐어요. 코드를 다시 받아 주세요."))
                    }
                    (doc.getLong("expiresAtMs") ?: 0L) < System.currentTimeMillis() ->
                        onDone(ParentJoinStatus(false, "코드가 만료됐어요. 새 코드를 받아 주세요.", code))
                    else ->
                        onDone(ParentJoinStatus(false, "아직 승인 대기 중이에요.", code))
                }
            }
            .addOnFailureListener { e ->
                onDone(ParentJoinStatus(false, "승인 여부를 확인하지 못했어요: ${friendlyError(e)}", code))
            }
    }

    /** Existing parent: who is asking to join with [code]? */
    fun lookupParentJoin(
        context: Context,
        code: String,
        onDone: (ParentJoinRequestInfo?, String) -> Unit,
    ) {
        val normalized = ParentJoinCode.normalize(code)
        if (normalized == null) {
            onDone(null, "공동 부모 코드는 P- 뒤 숫자 8자리예요. 자녀 기기 코드(숫자 6자리)와 달라요.")
            return
        }
        if (!isParentSignedIn(context)) {
            onDone(null, "먼저 부모 Google 로그인이 필요해요.")
            return
        }
        FirebaseFirestore.getInstance()
            .collection("parentJoinRequests").document(normalized).get()
            .addOnSuccessListener { doc ->
                when {
                    !doc.exists() ->
                        onDone(null, "그 코드의 가입 요청을 찾지 못했어요.")
                    doc.getString("status") != "pending" ->
                        onDone(null, "이미 처리된 코드예요. 새 코드를 받아 주세요.")
                    (doc.getLong("expiresAtMs") ?: 0L) < System.currentTimeMillis() ->
                        onDone(null, "코드가 만료됐어요. 새 코드를 받아 주세요.")
                    else -> onDone(
                        ParentJoinRequestInfo(
                            code = normalized,
                            requesterName = doc.getString("requesterName")
                                ?.takeIf { it.isNotBlank() } ?: "(이름 없음)",
                            expiresAtMs = doc.getLong("expiresAtMs") ?: 0L,
                        ),
                        "",
                    )
                }
            }
            .addOnFailureListener { e ->
                onDone(null, "가입 요청을 읽지 못했어요: ${friendlyError(e)}")
            }
    }

    /**
     * Existing parent: approve or reject a co-parent join request.
     * Approval adds exactly the requester to parentUids and marks
     * the request approved with this familyId, in one batch; the
     * rules re-check both halves.
     */
    fun decideParentJoin(
        context: Context,
        code: String,
        approve: Boolean,
        onDone: (Result) -> Unit,
    ) {
        val normalized = ParentJoinCode.normalize(code)
        if (normalized == null) {
            onDone(Result(false, "공동 부모 코드는 P- 뒤 숫자 8자리예요."))
            return
        }
        if (!isParentSignedIn(context)) {
            onDone(Result(false, "먼저 부모 Google 로그인이 필요해요."))
            return
        }
        val familyId = FirebaseSync.familyId(context)
        if (familyId == null) {
            onDone(Result(false, "먼저 가족을 만들어 주세요."))
            return
        }
        val myUid = FirebaseAuth.getInstance().currentUser!!.uid
        val db = FirebaseFirestore.getInstance()
        val requestRef = db.collection("parentJoinRequests").document(normalized)
        requestRef.get()
            .addOnSuccessListener { request ->
                val requesterUid = request.getString("requesterUid")
                when {
                    !request.exists() || requesterUid.isNullOrBlank() ->
                        onDone(Result(false, "그 코드의 가입 요청을 찾지 못했어요."))
                    requesterUid == myUid ->
                        onDone(Result(false, "내 가입 요청은 내가 승인할 수 없어요."))
                    request.getString("status") != "pending" ->
                        onDone(Result(false, "이미 처리된 코드예요."))
                    (request.getLong("expiresAtMs") ?: 0L) < System.currentTimeMillis() ->
                        onDone(Result(false, "코드가 만료됐어요. 새 코드를 받아 주세요."))
                    !approve -> requestRef.update(
                        "status", "rejected",
                        "familyId", familyId,
                        "decidedByUid", myUid,
                        "decidedAt", FieldValue.serverTimestamp(),
                    ).addOnSuccessListener {
                        onDone(Result(true, "가입 요청을 거절했어요."))
                    }.addOnFailureListener { e ->
                        onDone(Result(false, "거절에 실패했어요: ${friendlyError(e)}"))
                    }
                    else -> {
                        val familyRef = db.collection("families").document(familyId)
                        familyRef.get()
                            .addOnSuccessListener { family ->
                                @Suppress("UNCHECKED_CAST")
                                val parentUids =
                                    (family.get("parentUids") as? List<String>) ?: emptyList()
                                val batch = db.batch()
                                batch.update(
                                    familyRef,
                                    "parentUids",
                                    (parentUids + requesterUid).distinct(),
                                )
                                batch.update(
                                    requestRef,
                                    mapOf(
                                        "status" to "approved",
                                        "familyId" to familyId,
                                        "decidedByUid" to myUid,
                                        "decidedAt" to FieldValue.serverTimestamp(),
                                    ),
                                )
                                batch.commit()
                                    .addOnSuccessListener {
                                        onDone(
                                            Result(
                                                true,
                                                "공동 부모로 추가했어요. 배우자 기기에서 승인 확인을 눌러 주세요.",
                                            ),
                                        )
                                    }
                                    .addOnFailureListener { e ->
                                        onDone(Result(false, "승인에 실패했어요: ${friendlyError(e)}"))
                                    }
                            }
                            .addOnFailureListener { e ->
                                onDone(Result(false, "가족 정보를 읽지 못했어요: ${friendlyError(e)}"))
                            }
                    }
                }
            }
            .addOnFailureListener { e ->
                onDone(Result(false, "가입 요청을 읽지 못했어요: ${friendlyError(e)}"))
            }
    }

    /** Signed-in parent's uid, or null (anonymous child / signed out). */
    fun parentUid(context: Context): String? =
        if (isParentSignedIn(context)) {
            FirebaseAuth.getInstance().currentUser?.uid
        } else {
            null
        }

    /**
     * #198: publish this parent's own PIN record (PBKDF2 hash only,
     * never the PIN) to families/{familyId}/parentPins/{uid}. Rules
     * allow writing only your own record, so one parent cannot
     * replace the other's PIN. Overwriting is also how a PIN change
     * invalidates the old PIN on every device that syncs next.
     */
    fun publishParentPin(
        context: Context,
        record: ParentPinRecord,
        onDone: (Result) -> Unit = {},
    ) {
        val fid = FirebaseSync.familyId(context)
        val uid = parentUid(context)
        if (fid == null || uid == null) {
            onDone(Result(false, "부모 로그인과 가족 연결 후 PIN이 동기화돼요."))
            return
        }
        if (record.actorUid != uid) {
            onDone(Result(false, "내 PIN만 동기화할 수 있어요."))
            return
        }
        FirebaseFirestore.getInstance()
            .collection("families").document(fid)
            .collection("parentPins").document(uid)
            .set(
                mapOf(
                    "actorUid" to record.actorUid,
                    "actorName" to record.actorName,
                    "saltHex" to record.saltHex,
                    "hashHex" to record.hashHex,
                    "iterations" to record.iterations.toLong(),
                    "updatedAtMs" to record.updatedAtMs,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            .addOnSuccessListener {
                onDone(Result(true, "내 PIN을 동기화했어요. 자녀 기기에서 바로 쓸 수 있어요."))
            }
            .addOnFailureListener { e ->
                onDone(Result(false, "PIN 동기화에 실패했어요: ${friendlyError(e)}"))
            }
    }

    /**
     * #198: download every parent's PIN record and replace the local
     * cache wholesale (ParentPinGate.applyServerRecords). This is
     * what makes a PIN change or a family departure invalidate the
     * old PIN on this device. Members only in rules; a child device
     * reads with its anonymous identity. onDone(-1) on failure —
     * the cache is left untouched so offline unlock keeps working.
     */
    fun fetchParentPins(context: Context, onDone: (Int) -> Unit = {}) =
        fetchParentPins(context, attempt = 0, onDone)

    private fun fetchParentPins(
        context: Context,
        attempt: Int,
        onDone: (Int) -> Unit,
    ) {
        // A fresh paired device has no cached record, so a failed
        // first fetch (e.g. Firestore quota 429) leaves every real
        // parent PIN unverifiable. Retry once shortly after, and
        // record the failure so the UI can say why (2026-12-30).
        fun failed() {
            ParentPinGate.noteFetchResult(context, ok = false)
            if (attempt == 0 && !ParentPinGate.isPinSet(context)) {
                android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(
                        { fetchParentPins(context, attempt = 1, onDone) },
                        4_000L,
                    )
            } else {
                onDone(-1)
            }
        }
        val fid = FirebaseSync.familyId(context)
        if (!FirebaseSync.isConfigured(context) || fid == null) {
            failed()
            return
        }
        // A device with a cached PIN record does not need the
        // full parentPins re-read every 30s round; 5-minute TTL.
        // No cache yet (fresh pairing) always fetches.
        if (attempt == 0 && ParentPinGate.isPinSet(context) &&
            fetchThrottled(context, "parent_pins", 300_000L)
        ) {
            onDone(0)
            return
        }
        FirebaseSync.ensureAnonymousAuth(context) { uid ->
            if (uid == null) {
                failed()
                return@ensureAnonymousAuth
            }
            FirebaseFirestore.getInstance()
                .collection("families").document(fid)
                .collection("parentPins").get()
                .addOnSuccessListener { snap ->
                    val records = snap.documents.mapNotNull { doc ->
                        try {
                            val actorUid = doc.getString("actorUid")
                                ?.takeIf { it == doc.id } ?: return@mapNotNull null
                            ParentPinRecord(
                                actorUid = actorUid,
                                actorName = doc.getString("actorName")
                                    ?.takeIf { it.isNotBlank() }
                                    ?: return@mapNotNull null,
                                saltHex = doc.getString("saltHex")
                                    ?: return@mapNotNull null,
                                hashHex = doc.getString("hashHex")
                                    ?: return@mapNotNull null,
                                iterations = (doc.getLong("iterations") ?: 0L)
                                    .toInt(),
                                updatedAtMs = doc.getLong("updatedAtMs") ?: 0L,
                            )
                        } catch (e: Exception) {
                            null
                        }
                    }
                    ParentPinGate.applyServerRecords(
                        context, records, parentUid(context) ?: "",
                    )
                    ParentPinGate.noteFetchResult(context, ok = true)
                    stampFetch(context, "parent_pins")
                    onDone(records.size)
                }
                .addOnFailureListener { e ->
                    FirebaseSync.noteQuotaFailure(context, e)
                    failed()
                }
        }
    }

    /**
     * #197: permanently delete an ARCHIVED child and every record
     * that points at it — ledger, study history, time requests,
     * usage deltas, archived devices linked only to it, and finally
     * the child document itself (last, because rules check the
     * archived flag on it while records are deleted). Active
     * children can never be hard-deleted here; archive first.
     * The UI gates this behind PIN + typing the child's name.
     */
    fun deleteArchivedChild(
        context: Context,
        childId: String,
        onDone: (Result) -> Unit,
    ) {
        val fid = FirebaseSync.familyId(context)
        if (!isParentSignedIn(context) || fid == null) {
            onDone(Result(false, "먼저 부모 Google 로그인과 가족 연결이 필요해요."))
            return
        }
        val db = FirebaseFirestore.getInstance()
        val familyRef = db.collection("families").document(fid)
        val childRef = familyRef.collection("children").document(childId)
        childRef.get()
            .addOnSuccessListener { childDoc ->
                if (!childDoc.exists() ||
                    childDoc.getBoolean("archived") != true
                ) {
                    onDone(
                        Result(
                            false,
                            "보관된 자녀만 완전히 삭제할 수 있어요. " +
                                "먼저 보관해 주세요.",
                        ),
                    )
                    return@addOnSuccessListener
                }
                collectChildRecordRefs(familyRef, childId) { refs, error ->
                    if (refs == null) {
                        onDone(
                            Result(
                                false,
                                "기록 목록을 읽지 못했어요: ${error ?: "네트워크 확인"}",
                            ),
                        )
                        return@collectChildRecordRefs
                    }
                    deleteRefsInBatches(db, refs) { deleted, failError ->
                        if (failError != null) {
                            onDone(
                                Result(
                                    false,
                                    "삭제 중 실패했어요 (${deleted}건 삭제됨): " +
                                        "$failError 다시 시도하면 남은 기록만 지워요.",
                                ),
                            )
                            return@deleteRefsInBatches
                        }
                        childRef.delete()
                            .addOnSuccessListener {
                                onDone(
                                    Result(
                                        true,
                                        "자녀와 기록 ${deleted}건을 완전히 " +
                                            "삭제했어요. 되돌릴 수 없어요.",
                                    ),
                                )
                            }
                            .addOnFailureListener { e ->
                                onDone(
                                    Result(
                                        false,
                                        "기록은 지웠지만 자녀 문서를 지우지 " +
                                            "못했어요: ${friendlyError(e)}",
                                    ),
                                )
                            }
                    }
                }
            }
            .addOnFailureListener { e ->
                onDone(Result(false, "자녀 정보를 읽지 못했어요: ${friendlyError(e)}"))
            }
    }

    /** Every document reference that belongs to [childId] (#197). */
    private fun collectChildRecordRefs(
        familyRef: com.google.firebase.firestore.DocumentReference,
        childId: String,
        onDone: (List<com.google.firebase.firestore.DocumentReference>?, String?) -> Unit,
    ) {
        val refs = mutableListOf<com.google.firebase.firestore.DocumentReference>()
        val dayKeys = sortedSetOf<String>()
        var failure: String? = null
        // ledger / studyHistory / timeRequests share the childId field.
        val collections = listOf("ledger", "studyHistory", "timeRequests")
        fun nextCollection(index: Int) {
            if (failure != null) {
                onDone(null, failure)
                return
            }
            if (index >= collections.size) {
                collectUsageDeltaRefs(familyRef, childId, dayKeys) { deltaRefs ->
                    refs += deltaRefs
                    // Archived devices linked to this child go too; a
                    // still-active linked device blocks the delete so
                    // a live pairing is never silently broken.
                    familyRef.collection("devices").get()
                        .addOnSuccessListener { snap ->
                            for (doc in snap.documents) {
                                @Suppress("UNCHECKED_CAST")
                                val childIds = (doc.get("childIds") as? List<*>)
                                    ?.filterIsInstance<String>() ?: continue
                                if (childId !in childIds) continue
                                if (doc.getBoolean("archived") == true) {
                                    refs += doc.reference
                                } else {
                                    onDone(
                                        null,
                                        "아직 연결된 기기가 있어요. 기기를 " +
                                            "먼저 해제·보관해 주세요.",
                                    )
                                    return@addOnSuccessListener
                                }
                            }
                            onDone(refs, null)
                        }
                        .addOnFailureListener { e ->
                            onDone(null, friendlyError(e))
                        }
                }
                return
            }
            familyRef.collection(collections[index])
                .whereEqualTo("childId", childId).get()
                .addOnSuccessListener { snap ->
                    for (doc in snap.documents) {
                        refs += doc.reference
                        doc.getString("dayKey")?.let { dayKeys += it }
                    }
                    nextCollection(index + 1)
                }
                .addOnFailureListener { e ->
                    failure = friendlyError(e)
                    nextCollection(index + 1)
                }
        }
        nextCollection(0)
    }

    /**
     * Usage deltas live under usageLedger/{dayKey}/deltas. A
     * collection-group query finds them all at once (needs the
     * deltas.childId collection-group index in
     * firestore.indexes.json, deployed separately); until that
     * index/rules path is live the query fails and we fall back
     * to scanning day keys: every day the child's other records
     * span plus the last 400 days, in parallel chunks.
     */
    private fun collectUsageDeltaRefs(
        familyRef: com.google.firebase.firestore.DocumentReference,
        childId: String,
        knownDayKeys: Set<String>,
        onDone: (List<com.google.firebase.firestore.DocumentReference>) -> Unit,
    ) {
        val db = FirebaseFirestore.getInstance()
        db.collectionGroup("deltas").whereEqualTo("childId", childId).get()
            .addOnSuccessListener { snap ->
                onDone(
                    snap.documents
                        .filter { it.reference.path.startsWith(familyRef.path) }
                        .map { it.reference },
                )
            }
            .addOnFailureListener {
                val days = dayKeyRange(knownDayKeys)
                val found =
                    mutableListOf<com.google.firebase.firestore.DocumentReference>()
                fun nextChunk(index: Int) {
                    if (index >= days.size) {
                        onDone(found)
                        return
                    }
                    val chunk = days.subList(
                        index, minOf(index + 40, days.size),
                    )
                    val tasks = chunk.map { day ->
                        familyRef.collection("usageLedger").document(day)
                            .collection("deltas")
                            .whereEqualTo("childId", childId).get()
                    }
                    com.google.android.gms.tasks.Tasks.whenAllComplete(tasks)
                        .addOnCompleteListener {
                            for (task in tasks) {
                                if (task.isSuccessful) {
                                    found += task.result.documents
                                        .map { it.reference }
                                }
                            }
                            nextChunk(index + chunk.size)
                        }
                }
                nextChunk(0)
            }
    }

    /**
     * Day keys to scan for usage deltas: the span of the child's
     * known records plus the last 400 days (usage-only days may
     * have no other record), capped to keep the scan bounded.
     */
    private fun dayKeyRange(knownDayKeys: Set<String>): List<String> {
        val format = java.text.SimpleDateFormat(
            "yyyy-MM-dd", java.util.Locale.KOREAN,
        )
        val days = sortedSetOf<String>()
        days += knownDayKeys
        val cal = java.util.Calendar.getInstance()
        repeat(400) {
            days += format.format(cal.time)
            cal.add(java.util.Calendar.DAY_OF_YEAR, -1)
        }
        val first = knownDayKeys.minOrNull()?.let {
            try { format.parse(it) } catch (e: Exception) { null }
        }
        val last = knownDayKeys.maxOrNull()?.let {
            try { format.parse(it) } catch (e: Exception) { null }
        }
        if (first != null && last != null) {
            cal.time = first
            var guard = 0
            while (cal.timeInMillis <= last.time && guard < 800) {
                days += format.format(cal.time)
                cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
                guard++
            }
        }
        return days.toList()
    }

    private fun deleteRefsInBatches(
        db: FirebaseFirestore,
        refs: List<com.google.firebase.firestore.DocumentReference>,
        onDone: (Int, String?) -> Unit,
    ) {
        var deleted = 0
        fun next(from: Int) {
            if (from >= refs.size) {
                onDone(deleted, null)
                return
            }
            val chunk = refs.subList(from, minOf(from + 400, refs.size))
            val batch = db.batch()
            chunk.forEach { batch.delete(it) }
            batch.commit()
                .addOnSuccessListener {
                    deleted += chunk.size
                    next(from + chunk.size)
                }
                .addOnFailureListener { e -> onDone(deleted, friendlyError(e)) }
        }
        next(0)
    }

    /**
     * #198: leave the family. The parent's PIN record is deleted
     * first (so the old PIN stops working on child devices at their
     * next sync), then the uid leaves parentUids and the pointer is
     * dropped. The last remaining parent cannot leave — the family
     * would be orphaned with children still paired to it.
     */
    fun leaveFamily(context: Context, onDone: (Result) -> Unit) {
        val fid = FirebaseSync.familyId(context)
        val uid = parentUid(context)
        if (fid == null || uid == null) {
            onDone(Result(false, "먼저 부모 Google 로그인과 가족 연결이 필요해요."))
            return
        }
        val db = FirebaseFirestore.getInstance()
        val familyRef = db.collection("families").document(fid)
        familyRef.get()
            .addOnSuccessListener { doc ->
                @Suppress("UNCHECKED_CAST")
                val parentUids = (doc.get("parentUids") as? List<*>)
                    ?.filterIsInstance<String>() ?: emptyList()
                if (uid !in parentUids) {
                    onDone(Result(false, "이 가족의 구성원이 아니에요."))
                    return@addOnSuccessListener
                }
                if (parentUids.size < 2) {
                    onDone(
                        Result(
                            false,
                            "마지막 부모는 가족을 나갈 수 없어요. " +
                                "다른 부모가 먼저 합류해야 해요.",
                        ),
                    )
                    return@addOnSuccessListener
                }
                familyRef.collection("parentPins").document(uid).delete()
                    .addOnCompleteListener {
                        // PIN doc may not exist; leaving proceeds either
                        // way, the membership removal is what matters.
                        familyRef.update(
                            "parentUids", FieldValue.arrayRemove(uid),
                        ).addOnSuccessListener {
                            db.collection("parentFamilies").document(uid)
                                .delete()
                            ParentPinGate.removeRecord(context, uid)
                            FirebaseSync.setFamilyId(context, null)
                            onDone(
                                Result(
                                    true,
                                    "가족에서 나왔어요. 내 PIN은 자녀 기기에서 " +
                                        "더 이상 쓸 수 없어요.",
                                ),
                            )
                        }.addOnFailureListener { e ->
                            onDone(
                                Result(
                                    false,
                                    "가족에서 나가지 못했어요: ${friendlyError(e)}",
                                ),
                            )
                        }
                    }
            }
            .addOnFailureListener { e ->
                onDone(Result(false, "가족 정보를 읽지 못했어요: ${friendlyError(e)}"))
            }
    }

    /**
     * Sign the parent out and return this device to a fresh anonymous
     * identity. The family link stays stored; if this device was also
     * a paired child device, its old binding no longer matches the
     * new anonymous uid and pairing must be approved again.
     */
    fun signOutParent(context: Context, onDone: (Result) -> Unit) {
        if (!FirebaseSync.isConfigured(context)) {
            onDone(Result(false, "이 빌드에는 Firebase 설정이 없어요."))
            return
        }
        FirebaseAuth.getInstance().signOut()
        prefs(context).edit()
            .remove(KEY_PAIRED_DEVICE_ID)
            .remove(KEY_PAIRED_CHILD_IDS)
            // Codes minted under the old uid cannot be redeemed by
            // the next account/anonymous identity (2026-12-24).
            .remove(KEY_PAIRING_CODE)
            .remove(KEY_PARENT_JOIN_CODE)
            .apply()
        FirebaseSync.ensureAnonymousAuth(context) {
            onDone(Result(true, "부모 로그아웃했어요. 이 기기는 자녀 기기 신원으로 돌아갔어요."))
        }
    }
}
