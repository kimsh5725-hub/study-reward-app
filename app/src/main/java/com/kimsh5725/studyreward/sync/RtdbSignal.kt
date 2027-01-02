package com.kimsh5725.studyreward.sync

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import com.kimsh5725.studyreward.diag.DiagLog
import com.kimsh5725.studyreward.domain.RewardDayKey
import com.kimsh5725.studyreward.domain.SignalPolicy
import com.kimsh5725.studyreward.domain.StudyHistory
import com.kimsh5725.studyreward.domain.SyncDocument
import com.kimsh5725.studyreward.guard.LockReconciler
import com.kimsh5725.studyreward.guard.UsageMeter
import com.kimsh5725.studyreward.widget.WidgetUpdater

/**
 * RTDB hint signal (v0.10.215). Firestore stays the only source of
 * truth: a hint only says "new data landed, go look through the
 * existing download paths". The ledger, calculation and polling
 * are untouched, so a lost / denied / unconfigured signal only
 * costs latency until the next poll -- never correctness.
 *
 * Tree (separate namespace, cannot collide with the dalto app):
 *   /dapulgo_sync/v1/families/{familyId}/members/{uid}  role
 *   /dapulgo_sync/v1/families/{familyId}/devices/{id}   authUid
 *   /dapulgo_sync/v1/families/{familyId}/signal/policy
 *   /dapulgo_sync/v1/families/{familyId}/signal/event/{deviceId}
 *   /dapulgo_sync/v1/families/{familyId}/signal/usage/{deviceId}
 * Payload is minimal and carries no personal data:
 *   {v, kind, senderUid, seq, atMs(server timestamp)}
 * senderUid only lets a device ignore its own hint and dedupe
 * per sender; rules pin it to auth.uid. No ACK node: a hint is
 * not correctness, polling is the guarantee, and an ACK would
 * only add writes and a delete-vs-new-rev race.
 * database.rules.json mirrors Firestore membership through the
 * members node (RTDB rules cannot read Firestore); the parent app
 * refreshes the mirror, see [ensureMembersMirror].
 *
 * Degradation: builds without google-services.json, projects
 * without an RTDB instance (no databaseUrl in the config), and
 * rules that deny the write all leave the app exactly as before.
 */
object RtdbSignal {

    private const val PREFS = "rtdb_signal"
    private const val KEY_LAST_USAGE_MS = "last_usage_signal_ms"
    private const val KEY_PENDING_USAGE = "pending_usage_signal"
    private const val KEY_SEQ = "signal_seq"
    private const val KEY_MIRROR_DAY = "members_mirror_day"

    @Volatile
    private var listeningFamilyId: String? = null

    @Volatile
    private var refreshInFlight = false

    @Volatile
    private var lastRefreshStartMs = 0L

    @Volatile
    private var refreshQueued = false

    private fun prefs(context: Context) =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * RTDB root for this family, or null when the signal channel
     * is unavailable (no Firebase config, or the project has no
     * Realtime Database instance so the config carries no
     * databaseUrl). Never throws.
     */
    private fun familyRef(context: Context): DatabaseReference? {
        if (!FirebaseSync.isConfigured(context)) return null
        val fid = FirebaseSync.familyId(context) ?: return null
        // RTDB path segments cannot contain . # $ [ ] -- a family
        // id with one would throw instead of degrading.
        if (fid.any { it in ".#$[]" }) return null
        return try {
            val app = FirebaseApp.getInstance()
            val url = app.options.databaseUrl
            if (url.isNullOrBlank()) {
                null
            } else {
                FirebaseDatabase.getInstance(app, url)
                    .getReference("dapulgo_sync").child("v1")
                    .child("families").child(fid)
            }
        } catch (e: Exception) {
            DiagLog.log("rtdb_signal_unavailable", code = e.javaClass.simpleName)
            null
        }
    }

    private fun nextSeq(context: Context): Long {
        val p = prefs(context)
        val seq = p.getLong(KEY_SEQ, 0L) + 1L
        p.edit().putLong(KEY_SEQ, seq).apply()
        return seq
    }

    private fun writeHint(
        context: Context,
        decision: SignalPolicy.PublishDecision,
    ) {
        val appContext = context.applicationContext
        val uid = FirebaseSync.currentUid(appContext) ?: return
        val root = familyRef(appContext) ?: return
        val signal = root.child("signal")
        val ref = when (decision.channel) {
            SignalPolicy.Channel.POLICY -> signal.child("policy")
            SignalPolicy.Channel.EVENT -> {
                val deviceId = FamilyAuth.pairedDeviceId(appContext)
                    ?: return
                signal.child("event").child(deviceId)
            }
            SignalPolicy.Channel.USAGE -> {
                val deviceId = FamilyAuth.pairedDeviceId(appContext)
                    ?: return
                signal.child("usage").child(deviceId)
            }
        }
        val payload = mapOf<String, Any>(
            "v" to 1L,
            "kind" to decision.kind,
            "senderUid" to uid,
            "seq" to nextSeq(appContext),
            "atMs" to ServerValue.TIMESTAMP,
        )
        try {
            ref.setValue(payload)
                .addOnFailureListener { e ->
                    // Denied (rules / mirror not ready yet) or
                    // offline: polling still covers delivery.
                    DiagLog.log(
                        "rtdb_signal_publish_fail",
                        code = e.javaClass.simpleName,
                    )
                }
        } catch (e: Exception) {
            DiagLog.log(
                "rtdb_signal_publish_fail",
                code = e.javaClass.simpleName,
            )
        }
    }

    /**
     * One finished upload round publishes at most one hint.
     * [landed] are the documents Firestore confirmed (created or
     * already present); failed documents publish nothing, so a
     * hint never points at data that is not there yet.
     */
    fun publishAfterUpload(context: Context, landed: List<SyncDocument>) {
        val appContext = context.applicationContext
        if (landed.isEmpty()) {
            flushPendingUsage(appContext)
            return
        }
        val isParent = !FirebaseSync.isAnonymous(appContext)
        val ledgerKinds = landed
            .filter { it.id.startsWith("ledger:") }
            .associate { doc ->
                doc.id to (doc.fields["kind"] as? String ?: "")
            }
        val decision = SignalPolicy.classify(
            landed.map { it.id }, ledgerKinds, isParent,
        ) ?: return
        val now = System.currentTimeMillis()
        val p = prefs(appContext)
        if (!SignalPolicy.mayPublish(
                decision, p.getLong(KEY_LAST_USAGE_MS, 0L), now,
            )
        ) {
            // Spend inside the 5-minute window: remember it and
            // flush on the first round after the window.
            p.edit().putBoolean(KEY_PENDING_USAGE, true).apply()
            return
        }
        writeHint(appContext, decision)
        // An immediate event hint also covers any spend in the
        // same round, so it resets the usage throttle too.
        p.edit()
            .putLong(KEY_LAST_USAGE_MS, now)
            .putBoolean(KEY_PENDING_USAGE, false)
            .apply()
    }

    /** Parent-side immediate event (allowed apps / lock switch). */
    fun publishPolicyEvent(context: Context, kind: String) {
        writeHint(
            context.applicationContext,
            SignalPolicy.PublishDecision(
                SignalPolicy.Channel.POLICY, true, kind,
            ),
        )
    }

    private fun flushPendingUsage(context: Context) {
        val p = prefs(context)
        if (!p.getBoolean(KEY_PENDING_USAGE, false)) return
        val now = System.currentTimeMillis()
        val decision = SignalPolicy.PublishDecision(
            SignalPolicy.Channel.USAGE, false, "usage",
        )
        if (!SignalPolicy.mayPublish(
                decision, p.getLong(KEY_LAST_USAGE_MS, 0L), now,
            )
        ) {
            return
        }
        writeHint(context, decision)
        p.edit()
            .putLong(KEY_LAST_USAGE_MS, now)
            .putBoolean(KEY_PENDING_USAGE, false)
            .apply()
    }

    /**
     * Start listening for the other side's hints. Idempotent per
     * family; safe to call from every sync entry point. The first
     * snapshot of each node is the current value, not a new event:
     * it is recorded as seen without a refresh (the regular poll
     * that brought us here already covers it), so a restart does
     * not replay old hints.
     */
    fun ensureListening(context: Context) {
        val appContext = context.applicationContext
        val fid = FirebaseSync.familyId(appContext) ?: return
        if (listeningFamilyId == fid) return
        val root = familyRef(appContext) ?: return
        if (FirebaseSync.currentUid(appContext) == null) return
        listeningFamilyId = fid
        ensureMembersMirror(appContext)
        val signal = root.child("signal")
        // Everyone hears parent policy events (a second parent
        // hears the first parent's bonus too; own hints are
        // filtered by senderUid). Only parents listen to child
        // usage/event nodes -- rules also keep a child from
        // reading a sibling device's usage timing.
        listenNode(appContext, signal.child("policy"), "policy")
        if (FirebaseSync.isAnonymous(appContext)) return
        listenNode(appContext, signal.child("usage"), "usage")
        listenNode(appContext, signal.child("event"), "event")
    }

    private fun listenNode(
        context: Context,
        ref: DatabaseReference,
        node: String,
    ) {
        var first = true
        try {
            ref.addValueEventListener(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val hints = mutableListOf<Map<*, *>>()
                    val value = snapshot.value
                    if (value is Map<*, *>) {
                        if (value.containsKey("kind")) {
                            hints += value
                        } else {
                            // usage/{deviceId} children.
                            for (child in snapshot.children) {
                                (child.value as? Map<*, *>)?.let {
                                    hints += it
                                }
                            }
                        }
                    }
                    val isFirst = first
                    first = false
                    for (hint in hints) {
                        handleHint(context, node, hint, isFirst)
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    DiagLog.log(
                        "rtdb_signal_listen_fail", code = error.code.toString(),
                    )
                    // Allow a later ensureListening to retry.
                    listeningFamilyId = null
                }
            })
        } catch (e: Exception) {
            DiagLog.log(
                "rtdb_signal_listen_fail", code = e.javaClass.simpleName,
            )
            listeningFamilyId = null
        }
    }

    private fun handleHint(
        context: Context,
        node: String,
        hint: Map<*, *>,
        isFirstSnapshot: Boolean,
    ) {
        val senderUid = hint["senderUid"] as? String ?: return
        if (senderUid == FirebaseSync.currentUid(context)) return
        val atMs = (hint["atMs"] as? Number)?.toLong() ?: return
        val seq = (hint["seq"] as? Number)?.toLong() ?: 0L
        val kind = hint["kind"] as? String ?: return
        val p = prefs(context)
        val lastAtKey = "seen_at:$node:$senderUid"
        val lastSeqKey = "seen_seq:$node:$senderUid"
        val fresh = SignalPolicy.isFresh(
            atMs, seq,
            p.getLong(lastAtKey, 0L), p.getLong(lastSeqKey, 0L),
        )
        if (!fresh) return
        p.edit()
            .putLong(lastAtKey, atMs)
            .putLong(lastSeqKey, seq)
            .apply()
        if (isFirstSnapshot) return
        refreshFromHint(context, kind)
    }

    /**
     * A fresh hint triggers the existing Firestore download paths
     * only -- no new calculation. Ledger merge runs before usage
     * deltas apply (same ordering as MainActivity.autoSyncNow).
     */
    private fun refreshFromHint(context: Context, kind: String) {
        val now = System.currentTimeMillis()
        synchronized(this) {
            // A hint kind can be lied about (spend labelled as an
            // event), so coalesce refreshes: at most one start
            // per few seconds, with one trailing refresh queued
            // so a real event right after a spend hint is not
            // lost until the next poll.
            if (refreshInFlight || now - lastRefreshStartMs < 5_000L) {
                if (!refreshQueued) {
                    refreshQueued = true
                    android.os.Handler(
                        android.os.Looper.getMainLooper(),
                    ).postDelayed({
                        synchronized(this) { refreshQueued = false }
                        refreshFromHint(context, kind)
                    }, 5_000L)
                }
                return
            }
            refreshInFlight = true
            lastRefreshStartMs = now
        }
        val appContext = context.applicationContext
        var branchesLeft = 3
        fun branchDone() {
            synchronized(this) {
                branchesLeft -= 1
                if (branchesLeft > 0) return
                refreshInFlight = false
            }
            LockReconciler.reconcile(appContext)
            WidgetUpdater.refreshAll(appContext)
        }
        var ledgerDone = false
        var deltas: List<com.kimsh5725.studyreward.domain.UsageDelta>? = null
        var deltasDone = false
        fun applyWallet() {
            if (!ledgerDone || !deltasDone) return
            val remote = deltas
            if (remote != null && remote.isNotEmpty()) {
                val pairedId = FamilyAuth.pairedDeviceId(appContext)
                UsageMeter.applyRemoteDeltas(
                    appContext,
                    remote.filter { it.deviceId != pairedId },
                )
            }
            branchDone()
        }
        FirebaseSync.fetchLedgerEntries(appContext) { remote ->
            if (remote != null && remote.isNotEmpty()) {
                UsageMeter.mergeRemoteLedger(appContext, remote)
            }
            ledgerDone = true
            applyWallet()
        }
        val dayKeys = listOf(
            RewardDayKey.of(System.currentTimeMillis()),
            RewardDayKey.of(
                System.currentTimeMillis() - 24 * 60 * 60 * 1000L,
            ),
        )
        FirebaseSync.fetchUsageDeltas(appContext, dayKeys) { remote ->
            deltas = remote
            deltasDone = true
            applyWallet()
        }
        FirebaseSync.fetchStudyHistory(appContext) { remote ->
            if (remote.isNotEmpty()) {
                val settings = appContext.getSharedPreferences(
                    "parent_settings", Context.MODE_PRIVATE,
                )
                val local = StudyHistory.deserialize(
                    settings.getString("study_history_v1", null),
                )
                val (merged, fresh) = local.mergedWith(remote)
                if (fresh > 0) {
                    settings.edit()
                        .putString("study_history_v1", merged.serialize())
                        .apply()
                }
            }
            branchDone()
        }
        if (kind == "allowed" || kind == "lock_switch" ||
            kind == "policy"
        ) {
            // Parent changed device policy: pull it through the
            // existing device-doc path and apply at once.
            FamilyAuth.pairedDeviceId(appContext)?.let { deviceId ->
                DeviceAppPolicySync.load(appContext, deviceId) { result ->
                    val policy = result.policy
                    if (result.ok && policy != null) {
                        DeviceAppPolicySync.applyAllowedPolicy(
                            appContext, policy,
                        )
                        DeviceAppPolicySync.applyLockPolicy(
                            appContext, policy,
                        )
                        LockReconciler.reconcile(appContext)
                    }
                }
            }
            FamilyAuth.fetchChildrenPolicy(appContext) { }
        }
    }

    /**
     * RTDB rules cannot read Firestore membership, so the parent
     * app mirrors parentUids/childUids and devices.authUid into
     * /dapulgo_sync/v1/families/{familyId}/{members,devices} once
     * a day. Only a parent device writes the mirror (a child must
     * never self-approve its pairing); rules let an existing
     * parent member rewrite it, and let a non-anonymous account
     * bootstrap it when no mirror exists yet. Until a parent
     * device on the new version has mirrored, signal reads/writes
     * are denied and polling covers delivery -- fail-closed.
     * Firestore is read first and the mirror second, so access
     * never opens before membership is confirmed there.
     */
    private fun ensureMembersMirror(context: Context) {
        if (FirebaseSync.isAnonymous(context)) return
        val today = RewardDayKey.of(System.currentTimeMillis())
        val p = prefs(context)
        if (p.getString(KEY_MIRROR_DAY, null) == today) return
        val root = familyRef(context) ?: return
        val fid = FirebaseSync.familyId(context) ?: return
        val db = com.google.firebase.firestore.FirebaseFirestore
            .getInstance()
        FirebaseSync.countReads(context, 1, "signal_mirror")
        db.collection("families").document(fid).get()
            .addOnSuccessListener { family ->
                val parents = (family.get("parentUids") as? List<*>)
                    ?.filterIsInstance<String>().orEmpty()
                val children = (family.get("childUids") as? List<*>)
                    ?.filterIsInstance<String>().orEmpty()
                if (parents.isEmpty() && children.isEmpty()) {
                    return@addOnSuccessListener
                }
                FirebaseSync.countReads(context, 1, "signal_mirror")
                db.collection("families").document(fid)
                    .collection("devices").get()
                    .addOnSuccessListener { devices ->
                        val members = mutableMapOf<String, Any>()
                        for (uid in parents) members[uid] = "parent"
                        for (uid in children) {
                            if (uid !in members) members[uid] = "child"
                        }
                        val deviceMap = mutableMapOf<String, Any>()
                        for (doc in devices.documents) {
                            val authUid = doc.getString("authUid")
                            if (!authUid.isNullOrBlank() &&
                                authUid in members
                            ) {
                                deviceMap[doc.id] = authUid
                            }
                        }
                        val update = mutableMapOf<String, Any>(
                            "members" to members,
                        )
                        if (deviceMap.isNotEmpty()) {
                            update["devices"] = deviceMap
                        }
                        try {
                            root.updateChildren(update)
                                .addOnSuccessListener {
                                    p.edit()
                                        .putString(KEY_MIRROR_DAY, today)
                                        .apply()
                                }
                                .addOnFailureListener { e ->
                                    DiagLog.log(
                                        "rtdb_signal_mirror_fail",
                                        code = e.javaClass.simpleName,
                                    )
                                }
                        } catch (e: Exception) {
                            DiagLog.log(
                                "rtdb_signal_mirror_fail",
                                code = e.javaClass.simpleName,
                            )
                        }
                    }
                    .addOnFailureListener { e ->
                        DiagLog.log(
                            "rtdb_signal_mirror_fail",
                            code = e.javaClass.simpleName,
                        )
                    }
            }
            .addOnFailureListener { e ->
                DiagLog.log(
                    "rtdb_signal_mirror_fail",
                    code = e.javaClass.simpleName,
                )
            }
    }
}
