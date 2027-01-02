package com.kimsh5725.studyreward.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.kimsh5725.studyreward.domain.ManagedDevice
import com.kimsh5725.studyreward.domain.RewardEntry
import com.kimsh5725.studyreward.domain.RewardEntryKind
import com.kimsh5725.studyreward.domain.StudyRecord
import com.kimsh5725.studyreward.domain.UsageDelta
import com.kimsh5725.studyreward.diag.DiagLog
import com.kimsh5725.studyreward.domain.StudyHistory
import com.kimsh5725.studyreward.domain.SyncDocument
import com.kimsh5725.studyreward.domain.SyncPlan
import com.kimsh5725.studyreward.domain.UnifiedLog
import com.kimsh5725.studyreward.guard.GuardState
import com.kimsh5725.studyreward.guard.ParentPinGate
import com.kimsh5725.studyreward.guard.UsageMeter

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
 * that binding on every child write. Parent Google sign-in, family
 * creation and pairing approval live in [FamilyAuth].
 */
object FirebaseSync {

    private const val PREFS = "firebase_sync"
    private const val KEY_FAMILY_ID = "family_id"
    private const val KEY_SYNCED_IDS = "synced_ids"
    private const val KEY_LAST_SYNC_MS = "last_sync_ms"
    private const val KEY_LAST_ERROR = "last_sync_error"
    private const val KEY_LAST_ERROR_MS = "last_sync_error_ms"
    private const val KEY_LAST_DIAG_MS = "last_diag_upload_ms"
    private const val DIAG_THROTTLE_MS = 10 * 60_000L

    // v0.10.174 (Firestore quota): autoSync runs every 30s while a
    // home screen is open, and the ledger / usage-delta / study-
    // history downloads used to re-read their whole collections on
    // every round, burning the Spark daily read quota (50k) in
    // under an hour. Downloads are now incremental on the server
    // `uploadedAt` timestamp every upload stamps (uploadNext), so
    // a record created offline and uploaded late still arrives.
    // A 15-second overlap re-reads the newest slice each round so
    // a merge/apply skipped or interrupted after the cursor moved
    // is retried; merges dedupe by id, so replays pay nothing
    // twice. (Was 10 minutes, then 2, then 1 until v0.10.228: at
    // a 30s auto-sync round a 1-minute overlap re-read every new
    // document about twice more per device. uploadedAt is a
    // server timestamp, so a document that commits after a query
    // always lands after the cursor; 15s only has to cover the
    // interrupted-merge retry, and the daily window pass below
    // is the backstop for anything older.)
    // v0.10.228: the daily FULL reconciliation is gone. It
    // re-read the whole ledger on every device every day, so
    // cost grew with history forever. Only a first run (no
    // cursor yet, e.g. a new device) reads everything; after
    // that a once-a-day recent-window pass (48h by creation
    // time) covers legacy documents without uploadedAt and
    // interrupted merges, and a parent backfills uploadedAt on
    // the legacy documents it sees so they join the incremental
    // stream for every other device.
    private const val KEY_LEDGER_CURSOR_MS = "ledger_cursor_ms"
    private const val KEY_USAGE_CURSOR_MS = "usage_cursor_ms"
    private const val KEY_STUDY_CURSOR_MS = "study_cursor_ms"
    private const val CURSOR_OVERLAP_MS = 15_000L
    // A cursor is a server timestamp; a device clock running a
    // little behind the server legitimately stores a cursor in
    // its own near future. Only a cursor far ahead is poisoned
    // (see cursorMs) -- this tolerance is deliberately separate
    // from the small overlap above, or a slow clock would drop
    // the cursor and force a whole-collection re-read.
    private const val CURSOR_FUTURE_TOLERANCE_MS = 5 * 60_000L
    private const val RECONCILE_MS = 24 * 60 * 60_000L
    private const val RECONCILE_WINDOW_MS = 48 * 60 * 60_000L
    // Usage deltas are one document per minute per device, so a
    // 48h window pass re-reads up to ~2,880 of them per device
    // every day -- by far the most expensive reconciliation.
    // 24h still covers a full reward day of interrupted merges;
    // ledger/study documents are sparse, so they keep 48h.
    private const val USAGE_RECONCILE_WINDOW_MS = 24 * 60 * 60_000L

    private fun cursorMs(context: Context, key: String, fid: String): Long {
        val value = prefs(context).getLong("$key:$fid", 0L)
        // 17: a cursor poisoned ahead of server time (device clock
        // skew / reconnect) would hide new entries until the daily
        // full pass. Drop it and re-read the window; merges dedupe.
        if (value > System.currentTimeMillis() +
            CURSOR_FUTURE_TOLERANCE_MS
        ) {
            prefs(context).edit().remove("$key:$fid").apply()
            return 0L
        }
        return value
    }

    // 12: download failure backoff (30s doubling to 10m), shared by
    // the ledger / usage / study fetchers so a dead channel is not
    // hammered every 30s auto-sync round.
    private fun downloadBackedOff(context: Context, op: String): Boolean =
        System.currentTimeMillis() <
            prefs(context).getLong("dl_backoff_until:$op", 0L)

    private fun noteDownloadFailure(context: Context, op: String) {
        val p = prefs(context)
        val fails = p.getInt("dl_backoff_fails:$op", 0) + 1
        val delayMs = minOf(30_000L shl minOf(fails - 1, 4), 600_000L)
        p.edit()
            .putInt("dl_backoff_fails:$op", fails)
            .putLong(
                "dl_backoff_until:$op",
                System.currentTimeMillis() + delayMs,
            )
            .apply()
    }

    private fun noteDownloadSuccess(context: Context, op: String) {
        // A download that reached the server proves the READ
        // quota is back: clear only the read 429 streak so the
        // next read failure starts at the short pause again
        // (2027-01-02 전수점검). The write streak is separate --
        // a successful read must not reset a write-quota backoff
        // that is still escalating (2027-01-02 review); a
        // successful write clears it in [clearError].
        prefs(context).edit()
            .remove("dl_backoff_fails:$op")
            .remove("dl_backoff_until:$op")
            .remove("quota_429_streak:read")
            .remove("quota_429_streak")
            .apply()
    }

    // v0.10.200: global quota backoff. When any download hits
    // RESOURCE_EXHAUSTED the Spark daily read quota is gone until
    // the Pacific-midnight reset (17:00 KST); retrying every 30s
    // auto-sync round only keeps every screen silently stale and
    // re-hammers the moment the quota returns. Downloads pause
    // until just after the reset; uploads are NOT gated (a parent
    // bonus must still be recorded). The sync-delay badge
    // (backlog #301) reads [quotaBackoffUntilMs].
    private const val KEY_QUOTA_UNTIL_MS = "quota_backoff_until_ms"

    fun quotaBackoffUntilMs(context: Context): Long =
        prefs(context).getLong(KEY_QUOTA_UNTIL_MS, 0L)

    fun quotaBackedOff(context: Context): Boolean =
        System.currentTimeMillis() < quotaBackoffUntilMs(context)

    // v0.10.201/204: local usage meter + runaway guard
    // (QuotaMeter). Counts documents this device asked Firestore
    // for, per call path and per Pacific quota day, so a quota
    // incident names the device, path and count without the
    // Firebase console. Crossing the soft cap uploads the meter
    // once via diagnostics; crossing the hard cap pauses
    // non-essential downloads/listeners until the reset (see
    // [nonEssentialQuotaBlocked]) so one looping device cannot
    // burn the family-wide Spark quota. Essential lock/policy
    // paths are never gated by the guard. Estimate only: cache
    // hits may not bill, cold paths may be uncounted.
    private val quotaMeterLock = Any()

    private fun meterDay(context: Context): String {
        val day = com.kimsh5725.studyreward.domain.QuotaMeter
            .dayKey(System.currentTimeMillis())
        val p = prefs(context)
        if (p.getString("quota_meter_day", null) != day) {
            val edit = p.edit().putString("quota_meter_day", day)
            for (key in p.all.keys) {
                if (key.startsWith("quota_meter_") &&
                    key != "quota_meter_day"
                ) {
                    edit.remove(key)
                }
            }
            edit.apply()
        }
        return day
    }

    private fun meterTotal(context: Context, kind: String): Long {
        meterDay(context)
        return prefs(context).getLong("quota_meter_$kind", 0L)
    }

    private fun countMeter(
        context: Context,
        kind: String,
        docs: Int,
        path: String,
    ) {
        if (docs <= 0) return
        val label = com.kimsh5725.studyreward.domain.QuotaMeter
            .label(path)
        var report: String? = null
        synchronized(quotaMeterLock) {
            meterDay(context)
            val p = prefs(context)
            val edit = p.edit()
            edit.putLong(
                "quota_meter_$kind",
                p.getLong("quota_meter_$kind", 0L) + docs,
            )
            edit.putLong(
                "quota_meter_${kind}_$label",
                p.getLong("quota_meter_${kind}_$label", 0L) + docs,
            )
            edit.apply()
            // apply() updates the in-memory prefs at once, so
            // these totals already include this count.
            val reads = p.getLong("quota_meter_reads", 0L)
            val writes = p.getLong("quota_meter_writes", 0L)
            val meter = com.kimsh5725.studyreward.domain.QuotaMeter
            // Report once per threshold per quota day; the flag is
            // set before uploading so the diagnostics write itself
            // cannot retrigger the report.
            if (meter.hardTripped(reads, writes) &&
                !p.getBoolean("quota_meter_hard_reported", false)
            ) {
                p.edit().putBoolean("quota_meter_hard_reported", true)
                    .apply()
                report = "quota_guard"
            } else if (meter.softTripped(reads, writes) &&
                !p.getBoolean("quota_meter_soft_reported", false)
            ) {
                p.edit().putBoolean("quota_meter_soft_reported", true)
                    .apply()
                report = "quota_soft"
            } else if (reads >= 1_000L &&
                p.getString("quota_meter_daily_reported", null) !=
                meterDay(context)
            ) {
                // v0.10.228: one meter report per quota day even
                // without a failure or cap trip, so per-device /
                // per-path reads are visible on the server before
                // the next incident, not only during one.
                p.edit().putString(
                    "quota_meter_daily_reported", meterDay(context),
                ).apply()
                report = "quota_daily"
            }
        }
        report?.let { uploadDiagnostics(context, reason = it, force = true) }
    }

    // Firestore bills a query that returns nothing as one read,
    // so query callers pass maxOf(1, size): metering empty rounds
    // as 0 hid the real cost of the 30s auto-sync loop (v0.10.229).
    fun countReads(context: Context, docs: Int, path: String = "other") =
        countMeter(context, "reads", docs, path)

    fun countWrites(context: Context, docs: Int, path: String = "other") =
        countMeter(context, "writes", docs, path)

    fun quotaMeterToday(context: Context): Long =
        meterTotal(context, "reads")

    fun quotaWritesToday(context: Context): Long =
        meterTotal(context, "writes")

    fun quota429Today(context: Context): Long =
        meterTotal(context, "quota429")

    /** True once this device passed its hard daily cap. */
    fun quotaGuardTripped(context: Context): Boolean =
        com.kimsh5725.studyreward.domain.QuotaMeter.hardTripped(
            quotaMeterToday(context),
            quotaWritesToday(context),
        )

    /**
     * Gate for non-essential downloads/listeners: the 429 backoff
     * or this device's own hard cap. Lock/policy paths keep using
     * [quotaBackedOff] only, so a tripped guard never blocks a
     * lock release.
     */
    fun nonEssentialQuotaBlocked(context: Context): Boolean =
        quotaBackedOff(context) || quotaGuardTripped(context)

    /** "ledger_sync:r120/w3,policy:r40" style top-path summary. */
    fun quotaByPathSummary(context: Context): String {
        meterDay(context)
        val p = prefs(context)
        val paths = sortedSetOf<String>()
        for (key in p.all.keys) {
            for (kind in listOf("reads", "writes", "quota429")) {
                val prefix = "quota_meter_${kind}_"
                if (key.startsWith(prefix)) {
                    paths += key.removePrefix(prefix)
                }
            }
        }
        return paths.map { path ->
            val r = p.getLong("quota_meter_reads_$path", 0L)
            val w = p.getLong("quota_meter_writes_$path", 0L)
            val q = p.getLong("quota_meter_quota429_$path", 0L)
            Triple(path, r + w, "$path:r$r/w$w" +
                if (q > 0) "/429:$q" else "")
        }.sortedByDescending { it.second }
            .take(12)
            .joinToString(",") { it.third }
            .take(600)
    }

    /**
     * Record a quota failure; true when [e] was
     * RESOURCE_EXHAUSTED. [kind] is "read" or "write": the
     * consecutive-failure streaks are kept apart so a success
     * on one side never resets the other side's staged backoff
     * (2027-01-02 review). Callers that only listen/download
     * keep the "read" default.
     */
    internal fun noteQuotaFailure(
        context: Context,
        e: Exception,
        path: String = "other",
        kind: String = "read",
    ): Boolean {
        val code = (e as? FirebaseFirestoreException)?.code
        if (code != FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED) {
            return false
        }
        countMeter(context, "quota429", 1, path)
        // Consecutive-failure streak drives the staged backoff;
        // cleared by the next success of the same kind. The
        // legacy single key migrates into the read streak.
        val p = prefs(context)
        val streak = p.getInt(
            "quota_429_streak:$kind",
            if (kind == "read") p.getInt("quota_429_streak", 0) else 0,
        ) + 1
        p.edit()
            .putInt("quota_429_streak:$kind", streak)
            .remove("quota_429_streak")
            .apply()
        val until = com.kimsh5725.studyreward.domain.QuotaBackoff
            .untilMs(System.currentTimeMillis(), streak)
        if (until > quotaBackoffUntilMs(context)) {
            prefs(context).edit().putLong(KEY_QUOTA_UNTIL_MS, until).apply()
        }
        return true
    }

    private fun saveCursorMs(
        context: Context,
        key: String,
        fid: String,
        value: Long,
    ) {
        if (value <= 0L) return
        val fullKey = "$key:$fid"
        if (value > prefs(context).getLong(fullKey, 0L)) {
            prefs(context).edit().putLong(fullKey, value).apply()
        }
    }

    /**
     * True when [key]'s download may go incremental for [fid]:
     * any existing cursor qualifies (v0.10.228 removed the daily
     * full pass that used to force a whole-collection re-read).
     * No cursor yet means first run / new device: full read.
     */
    private fun incrementalOk(
        context: Context,
        key: String,
        fid: String,
    ): Boolean = cursorMs(context, key, fid) > 0L

    /** Once-a-day recent-window reconciliation is due. */
    private fun reconcileDue(
        context: Context,
        key: String,
        fid: String,
        now: Long,
    ): Boolean {
        if (cursorMs(context, key, fid) <= 0L) return false
        val last = prefs(context).getLong("$key-full:$fid", 0L)
        return now - last >= RECONCILE_MS
    }

    private fun markReconciled(
        context: Context,
        key: String,
        fid: String,
        now: Long,
    ) {
        prefs(context).edit().putLong("$key-full:$fid", now).apply()
    }

    /**
     * Parent-only uploadedAt backfill for legacy documents the
     * recent/full pass surfaces without one (rules allow a parent
     * to add exactly that field). Capped per pass so a large
     * legacy tail cannot storm writes; the rest backfill on
     * later passes. Child devices never attempt it.
     */
    private fun backfillUploadedAt(
        context: Context,
        docs: List<DocumentSnapshot>,
    ) {
        if (isAnonymous(context)) return
        var sent = 0
        for (doc in docs) {
            if (sent >= 100) break
            if (uploadedAtMs(doc) > 0L) continue
            sent += 1
            doc.reference.update(
                mapOf<String, Any>(
                    "uploadedAt" to FieldValue.serverTimestamp(),
                ),
            ).addOnSuccessListener {
                countWrites(context, 1, "backfill")
            }.addOnFailureListener { }
        }
    }

    private fun uploadedAtMs(doc: DocumentSnapshot): Long = try {
        doc.getTimestamp("uploadedAt")?.toDate()?.time ?: 0L
    } catch (e: Exception) {
        0L
    }

    private fun cursorTimestamp(cursor: Long): Timestamp =
        Timestamp(java.util.Date(cursor - CURSOR_OVERLAP_MS))

    // Last listenLedger full-backfill (500-cap page-through) time.
    @Volatile
    private var lastLedgerBackfillMs: Long = 0L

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

    /** Manual link kept for recovery; pairing sets this itself. */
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
     * Last write failure, kept for diagnosis (v0.10.31): the parent
     * home heartbeat badge alone cannot tell PERMISSION_DENIED from
     * a network failure or a write that never ran, so the failing
     * operation + Firestore error code stay on the device and show
     * in 개발자 설정. Cleared by the next successful write.
     */
    fun lastError(context: Context): String? =
        prefs(context).getString(KEY_LAST_ERROR, null)?.takeIf { it.isNotBlank() }

    fun lastErrorMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_ERROR_MS, 0L)

    internal fun recordError(
        context: Context,
        op: String,
        e: Exception,
        alreadyCountedQuota: Boolean = false,
    ) {
        if (!alreadyCountedQuota) {
            // Heartbeat/upload are writes; every other op here
            // is a download/listen read.
            val kind = if (op.contains("하트비트") || op.contains("업로드")) {
                "write"
            } else {
                "read"
            }
            noteQuotaFailure(context, e, kind = kind)
        }
        val code = (e as? FirebaseFirestoreException)?.code?.name
            ?: e.javaClass.simpleName
        prefs(context).edit()
            .putString(KEY_LAST_ERROR, "$op 실패 · $code")
            .putLong(KEY_LAST_ERROR_MS, System.currentTimeMillis())
            .apply()
        // Structured log (v0.10.32): whitelisted event + error code
        // only, then a throttled diagnostics/latest summary attempt.
        // The summary can still fail when the sync channel itself is
        // down; the local JSONL + settings copy/share is the fallback.
        DiagLog.init(context)
        DiagLog.log(
            if (op.contains("하트비트")) "heartbeat_fail" else "sync_fail",
            role = if (isAnonymous(context)) "child" else "parent",
            code = code,
        )
        uploadDiagnostics(context, reason = "sync_fail")
    }

    private fun clearError(context: Context) {
        val hadError = lastError(context) != null
        // Only write successes (heartbeat/upload) call this, so
        // it also clears the write 429 streak -- never the read
        // one (2027-01-02 review).
        prefs(context).edit().remove(KEY_LAST_ERROR)
            .remove(KEY_LAST_ERROR_MS)
            .remove("quota_429_streak:write")
            .apply()
        if (hadError) {
            DiagLog.init(context)
            DiagLog.log(
                "sync_ok",
                role = if (isAnonymous(context)) "child" else "parent",
            )
            uploadDiagnostics(context, reason = "recovered")
        }
    }

    /**
     * diagnostics/{deviceId} summary (v0.10.32, per-device since
     * v0.10.228): newest whitelisted log
     * lines only, attempted on failure/recovery and from the
     * developer-settings button ([force]). Throttled so a failing
     * channel cannot storm Firestore. Never records its own failure
     * through [recordError] (that would recurse).
     */
    fun uploadDiagnostics(
        context: Context,
        reason: String,
        force: Boolean = false,
        onDone: (Boolean) -> Unit = {},
    ) {
        val fid = familyId(context)
        if (!isConfigured(context) || fid == null) {
            onDone(false)
            return
        }
        val now = System.currentTimeMillis()
        if (!force &&
            now - prefs(context).getLong(KEY_LAST_DIAG_MS, 0L) < DIAG_THROTTLE_MS
        ) {
            onDone(false)
            return
        }
        prefs(context).edit().putLong(KEY_LAST_DIAG_MS, now).apply()
        DiagLog.init(context)
        ensureAnonymousAuth(context) { uid ->
            if (uid == null) {
                DiagLog.log("diag_upload_fail", code = "AUTH")
                onDone(false)
                return@ensureAnonymousAuth
            }
            val role = if (isAnonymous(context)) "child" else "parent"
            val version = try {
                context.packageManager
                    .getPackageInfo(context.packageName, 0).versionName ?: "?"
            } catch (e: Exception) {
                "?"
            }
            // v0.10.228: one diagnostics document PER DEVICE.
            // The old family-wide "latest" was overwritten by
            // every device, so per-device meter comparison was
            // impossible even when an upload landed. A parent
            // phone has no paired device id, so it keeps a stable
            // random install id (no account identifier in it).
            val diagDeviceId = FamilyAuth.pairedDeviceId(context)
                ?: prefs(context).getString("diag_device_id", null)
                ?: ("parent-" + java.util.UUID.randomUUID()
                    .toString().take(18)).also { generated ->
                    prefs(context).edit()
                        .putString("diag_device_id", generated).apply()
                }
            FirebaseFirestore.getInstance()
                .collection("families").document(fid)
                .collection("diagnostics").document(diagDeviceId)
                .set(
                    mapOf<String, Any>(
                        "deviceId" to diagDeviceId,
                        "role" to role,
                        "appVersion" to version.take(20),
                        "reason" to reason.take(24),
                        "summary" to DiagLog.summaryText(context).take(8_000),
                        // v0.10.204: quota meter rides diagnostics so
                        // a runaway names device/path/count at once.
                        "quotaDay" to com.kimsh5725.studyreward.domain
                            .QuotaMeter.dayKey(System.currentTimeMillis()),
                        "quotaReads" to quotaMeterToday(context),
                        "quotaWrites" to quotaWritesToday(context),
                        "quota429" to quota429Today(context),
                        "quotaGuard" to quotaGuardTripped(context),
                        "quotaByPath" to quotaByPathSummary(context),
                        "updatedAtMs" to System.currentTimeMillis(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                        "authUid" to uid,
                    ),
                )
                .addOnSuccessListener {
                    DiagLog.log("diag_upload_ok", role = role)
                    onDone(true)
                }
                .addOnFailureListener { e ->
                    val code = (e as? FirebaseFirestoreException)?.code?.name
                        ?: e.javaClass.simpleName
                    DiagLog.log("diag_upload_fail", role = role, code = code)
                    onDone(false)
                }
        }
    }

    /**
     * Child device heartbeat (v0.10.31): written onto the bound
     * device document the parent already reads, immediately on
     * pairing completion and on every app resume — never only on
     * the 120-minute interval, which left a freshly paired tablet
     * showing 확인 필요 on the parent phone. Rules allow the bound
     * device to touch only these heartbeat fields (plus the
     * installed-app list).
     */
    fun sendHeartbeat(
        context: Context,
        deviceId: String,
        reason: String,
        intervalMinutes: Int,
        onDone: (Boolean) -> Unit = {},
    ) {
        val fid = familyId(context)
        if (!isConfigured(context) || fid == null || deviceId.isBlank()) {
            onDone(false)
            return
        }
        ensureAnonymousAuth(context) { uid ->
            if (uid == null) {
                prefs(context).edit()
                    .putString(KEY_LAST_ERROR, "하트비트 실패 · 인증 실패")
                    .putLong(KEY_LAST_ERROR_MS, System.currentTimeMillis())
                    .apply()
                onDone(false)
                return@ensureAnonymousAuth
            }
            // L10: 설치 버전·위치 상태를 같이 올려 하위 호환성과
            // 수집 조건을 부모가 서버에서 확인할 수 있게 한다.
            val pkg = try {
                context.packageManager
                    .getPackageInfo(context.packageName, 0)
            } catch (e: Exception) {
                null
            }
            val fine = ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_COARSE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
            val background =
                Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.ACCESS_BACKGROUND_LOCATION,
                    ) == PackageManager.PERMISSION_GRANTED
            val locationConsent = context.getSharedPreferences(
                "location_consent", Context.MODE_PRIVATE,
            ).getBoolean("local_enabled", false)
            FirebaseFirestore.getInstance()
                .collection("families").document(fid)
                .collection("devices").document(deviceId)
                .update(
                    mapOf<String, Any>(
                        "lastHeartbeatAtMs" to System.currentTimeMillis(),
                        "lastHeartbeatAt" to FieldValue.serverTimestamp(),
                        "heartbeatReason" to reason.take(24),
                        "heartbeatIntervalMinutes" to intervalMinutes.toLong(),
                        "appVersion" to (pkg?.versionName ?: "?").take(20),
                        "versionCode" to if (pkg == null) {
                            0L
                        } else if (
                            Build.VERSION.SDK_INT >=
                            Build.VERSION_CODES.P
                        ) {
                            pkg.longVersionCode
                        } else {
                            @Suppress("DEPRECATION")
                            pkg.versionCode.toLong()
                        },
                        "locationConsent" to locationConsent,
                        "locationPermission" to when {
                            (fine || coarse) && background -> "always"
                            fine || coarse -> "foreground"
                            else -> "none"
                        },
                    ),
                )
                .addOnSuccessListener {
                    clearError(context)
                    DiagLog.init(context)
                    DiagLog.log("heartbeat_ok", role = "child")
                    onDone(true)
                }
                .addOnFailureListener { e ->
                    recordError(context, "하트비트", e)
                    onDone(false)
                }
        }
    }

    // v0.10.200: heartbeats and device app info used to each run
    // their own full `devices` collection get() on every 30s
    // auto-sync round (2 x N reads/round/device). One shared
    // cache serves both (5 minutes since v0.10.228); heartbeat
    // writes land at most every 15 minutes, so that staleness
    // is invisible.
    private const val DEVICES_CACHE_MS = 300_000L

    @Volatile
    private var devicesCacheAtMs: Long = 0L

    @Volatile
    private var devicesCache: List<Pair<String, Map<String, Any?>>>? = null

    private val devicesWaiters =
        mutableListOf<(List<Pair<String, Map<String, Any?>>>) -> Unit>()

    private fun fetchDevices(
        context: Context,
        onDone: (List<Pair<String, Map<String, Any?>>>) -> Unit,
    ) {
        val fid = familyId(context)
        if (!isConfigured(context) || fid == null) {
            onDone(emptyList())
            return
        }
        val now = System.currentTimeMillis()
        val cached = devicesCache
        if (cached != null && now - devicesCacheAtMs < DEVICES_CACHE_MS) {
            onDone(cached)
            return
        }
        if (quotaBackedOff(context)) {
            onDone(cached ?: emptyList())
            return
        }
        val appContext = context.applicationContext
        synchronized(devicesWaiters) {
            val joinExisting = devicesWaiters.isNotEmpty()
            devicesWaiters += onDone
            if (joinExisting) return
        }
        // v0.10.228: archived devices are excluded server-side;
        // they were most of the list and every cached refresh
        // re-read them. Legacy docs without the archived field
        // are backfilled by the parent roster fetch; until then
        // an empty filtered result falls back to one unfiltered
        // read so a legacy-only family never goes blank.
        val devicesRef = FirebaseFirestore.getInstance()
            .collection("families").document(fid)
            .collection("devices")
        fun deliver(
            docs: List<Pair<String, Map<String, Any?>>>,
        ) {
            devicesCache = docs
            devicesCacheAtMs = System.currentTimeMillis()
            val waiters = synchronized(devicesWaiters) {
                val copy = devicesWaiters.toList()
                devicesWaiters.clear()
                copy
            }
            waiters.forEach { it(docs) }
        }
        fun fail(e: Exception) {
            recordError(appContext, "기기 목록 조회", e)
            val waiters = synchronized(devicesWaiters) {
                val copy = devicesWaiters.toList()
                devicesWaiters.clear()
                copy
            }
            waiters.forEach { it(devicesCache ?: emptyList()) }
        }
        devicesRef.whereEqualTo("archived", false).get()
            .addOnSuccessListener { snap ->
                countReads(
                    appContext,
                    maxOf(1, snap.documents.size), "devices",
                )
                if (snap.documents.isNotEmpty()) {
                    deliver(
                        snap.documents.map { doc ->
                            doc.id to (doc.data ?: emptyMap<String, Any?>())
                        },
                    )
                    return@addOnSuccessListener
                }
                devicesRef.get()
                    .addOnSuccessListener { all ->
                        countReads(
                            appContext,
                            maxOf(1, all.documents.size), "devices",
                        )
                        // v0.10.230: backfill archived=false on
                        // legacy docs (parent only; rules allow a
                        // parent device update). Without this the
                        // filtered query stays empty and every
                        // cache refresh pays the filtered read
                        // plus this unfiltered fallback, forever.
                        if (!isAnonymous(appContext)) {
                            all.documents
                                .filter {
                                    !it.contains("archived")
                                }
                                .take(50)
                                .forEach { doc ->
                                    doc.reference.update(
                                        mapOf<String, Any>(
                                            "archived" to false,
                                        ),
                                    ).addOnSuccessListener {
                                        countWrites(
                                            appContext, 1, "devices",
                                        )
                                    }.addOnFailureListener { }
                                }
                        }
                        deliver(
                            all.documents
                                .filter {
                                    it.getBoolean("archived") != true
                                }
                                .map { doc ->
                                    doc.id to
                                        (doc.data ?: emptyMap<String, Any?>())
                                },
                        )
                    }
                    .addOnFailureListener { e -> fail(e) }
            }
            .addOnFailureListener { e -> fail(e) }
    }

    /** Parent side: last heartbeat per device id (empty on failure). */
    fun fetchDeviceHeartbeats(
        context: Context,
        onDone: (Map<String, Long>) -> Unit,
    ) {
        fetchDevices(context) { docs ->
            onDone(
                docs.mapNotNull { (id, data) ->
                    val at = (data["lastHeartbeatAtMs"] as? Number)
                        ?.toLong() ?: return@mapNotNull null
                    if (at > 0) id to at else null
                }.toMap(),
            )
        }
    }

    /** Parent side: installed version + location state per device. */
    fun fetchDeviceAppInfo(
        context: Context,
        onDone: (Map<String, String>) -> Unit,
    ) {
        fetchDevices(context) { docs ->
            onDone(
                docs.mapNotNull { (id, data) ->
                    val version = data["appVersion"] as? String
                        ?: return@mapNotNull null
                    val code = (data["versionCode"] as? Number)?.toLong()
                    val permission = when (data["locationPermission"]) {
                        "always" -> "위치 항상 허용"
                        "foreground" -> "위치 사용 중만 허용"
                        "none" -> "위치 권한 없음"
                        else -> null
                    }
                    val consent = when (data["locationConsent"]) {
                        true -> "공유 허용 켜짐"
                        false -> "공유 허용 꺼짐"
                        else -> null
                    }
                    val label = listOfNotNull(
                        "설치 v$version" +
                            (code?.let { " ($it)" } ?: ""),
                        permission,
                        consent,
                    ).joinToString(" · ")
                    id to label
                }.toMap(),
            )
        }
    }

    /**
     * This device's own registry record (v0.10.34): name, type and
     * linked children as the parent registered them. The child
     * device uses it to heal local state that pairing never filled
     * in, so the home screen stops showing the no-device fallback.
     */
    fun fetchPairedDevice(
        context: Context,
        deviceId: String,
        onDone: (ManagedDevice?) -> Unit,
    ) {
        val fid = familyId(context)
        if (!isConfigured(context) || fid == null || deviceId.isBlank()) {
            onDone(null)
            return
        }
        ensureAnonymousAuth(context) { uid ->
            if (uid == null) {
                onDone(null)
                return@ensureAnonymousAuth
            }
            FirebaseFirestore.getInstance()
                .collection("families").document(fid)
                .collection("devices").document(deviceId).get()
                .addOnSuccessListener { doc ->
                    countReads(context, 1, "devices")
                    val data = doc.data
                    if (!doc.exists() || data == null) {
                        onDone(null)
                        return@addOnSuccessListener
                    }
                    @Suppress("UNCHECKED_CAST")
                    val childIds = (data["childIds"] as? List<String>)
                        ?.filter { it.isNotBlank() } ?: emptyList()
                    val name = (data["name"] as? String)
                        ?.takeIf { it.isNotBlank() } ?: "자녀 기기"
                    val type = (data["deviceType"] as? String)
                        ?.takeIf { it == "tablet" || it == "phone" }
                        ?: "phone"
                    onDone(
                        if (childIds.isEmpty()) {
                            null
                        } else {
                            ManagedDevice(
                                id = deviceId,
                                name = name.take(40),
                                deviceType = type,
                                childIds = childIds,
                            )
                        },
                    )
                }
                .addOnFailureListener { e ->
                    recordError(context, "기기 정보 조회", e)
                    onDone(null)
                }
        }
    }

    /**
     * Download the family reward ledger (v0.10.31). Until now the
     * ledger only ever uploaded (and only from a manual button), so
     * a child's study credit never appeared on the parent phone and
     * a parent bonus never reached the tablet. Callers merge by
     * sessionId ([com.kimsh5725.studyreward.domain.RewardLedger.mergedWith]).
     */
    // v0.10.230: overlapping download rounds (30s auto-sync,
    // manual sync, listener backfill) each ran their own
    // incremental query -- and an empty query still bills the
    // 1-read minimum, per path, per round. Coalesce identical
    // in-flight downloads: waiters share the running result,
    // and the next round picks up anything newer. Essential
    // sync is unchanged; only the duplicate query is removed.
    private val ledgerWaiters =
        mutableListOf<(List<RewardEntry>?) -> Unit>()
    private val studyWaiters =
        mutableListOf<(List<StudyRecord>) -> Unit>()
    private val usageWaiters =
        mutableListOf<Pair<List<String>, (List<UsageDelta>?) -> Unit>>()

    @Volatile
    private var lastUsageFetchOkMs: Long = 0L

    fun fetchLedgerEntries(
        context: Context,
        onDone: (List<RewardEntry>?) -> Unit,
    ) {
        synchronized(ledgerWaiters) {
            val joinExisting = ledgerWaiters.isNotEmpty()
            ledgerWaiters += onDone
            if (joinExisting) return
        }
        fetchLedgerEntriesOnce(context) { result ->
            val waiters = synchronized(ledgerWaiters) {
                val copy = ledgerWaiters.toList()
                ledgerWaiters.clear()
                copy
            }
            waiters.forEach { it(result) }
        }
    }

    private fun fetchLedgerEntriesOnce(
        context: Context,
        onDone: (List<RewardEntry>?) -> Unit,
    ) {
        val fid = familyId(context)
        if (!isConfigured(context) || fid == null) {
            onDone(emptyList())
            return
        }
        // v0.10.48: page past the old hard 500 cap with a cursor;
        // a long-lived family ledger silently lost its oldest
        // entries on fresh installs. v0.10.174: incremental on
        // uploadedAt, with a daily recent-window reconciliation (see the
        // cursor constants above) instead of paging the whole
        // ledger every 30s auto-sync round.
        // Ledger is essential (parent bonus/penalty delivery):
        // only a real 429 backoff gates it, not this device's
        // estimated hard-cap guard (2027-01-01 stale child home).
        if (quotaBackedOff(context) ||
            downloadBackedOff(context, "ledger")
        ) {
            onDone(null)
            return
        }
        val startedAt = System.currentTimeMillis()
        val cursor = cursorMs(context, KEY_LEDGER_CURSOR_MS, fid)
        val incremental =
            incrementalOk(context, KEY_LEDGER_CURSOR_MS, fid)
        val reconcile =
            reconcileDue(context, KEY_LEDGER_CURSOR_MS, fid, startedAt)
        var maxUploadedMs = 0L
        val found = mutableListOf<RewardEntry>()
        fun page(after: DocumentSnapshot?) {
            val base = FirebaseFirestore.getInstance()
                .collection("families").document(fid)
                .collection("ledger")
            var query = (when {
                reconcile -> base.whereGreaterThanOrEqualTo(
                    "createdAtMs", startedAt - RECONCILE_WINDOW_MS,
                ).orderBy("createdAtMs", Query.Direction.DESCENDING)
                incremental -> base.whereGreaterThan(
                    "uploadedAt", cursorTimestamp(cursor),
                ).orderBy("uploadedAt", Query.Direction.DESCENDING)
                else -> base.orderBy(
                    "createdAtMs", Query.Direction.DESCENDING,
                )
            }).limit(500)
            if (after != null) query = query.startAfter(after)
            query.get()
                .addOnSuccessListener { snap ->
                    countReads(
                        context,
                        maxOf(1, snap.documents.size),
                        "ledger_sync",
                    )
                    if (!incremental || reconcile) {
                        backfillUploadedAt(context, snap.documents)
                    }
                    for (doc in snap.documents) {
                        val uploaded = uploadedAtMs(doc)
                        if (uploaded > maxUploadedMs) {
                            maxUploadedMs = uploaded
                        }
                    }
                    found += snap.documents.mapNotNull { doc ->
                        parseLedgerEntry(doc.id, doc.data ?: emptyMap())
                    }
                    if (snap.documents.size >= 500) {
                        page(snap.documents.last())
                    } else {
                        saveCursorMs(
                            context, KEY_LEDGER_CURSOR_MS, fid,
                            when {
                                maxUploadedMs > 0L -> maxUploadedMs
                                (incremental || reconcile) -> cursor
                                // No uploadedAt yet: device clock may
                                // run ahead of the server, so keep the
                                // cursor a day back (Gemini edge case).
                                else -> 0L
                            },
                        )
                        if (!incremental || reconcile) {
                            markReconciled(
                                context, KEY_LEDGER_CURSOR_MS, fid,
                                startedAt,
                            )
                        }
                        noteDownloadSuccess(context, "ledger")
                        onDone(found)
                    }
                }
                .addOnFailureListener { e ->
                    noteDownloadFailure(context, "ledger")
                    recordError(context, "원장 조회", e)
                    // null = fetch FAILED (distinct from an empty
                    // ledger): the caller must not apply usage
                    // deltas this round (#5 review MEDIUM).
                    onDone(null)
                }
        }
        page(null)
    }

    /**
     * v0.10.48: realtime ledger listener for the child device.
     * fetchLedgerEntries is a one-shot .get(), so a parent
     * bonus/penalty only landed when the child app happened to
     * sync (user 2026-12-25: penalty stuck at parent 17분 vs child
     * 1시간 15분). This listener merges every new entry into the
     * local ledger as it arrives — including the backlog missed
     * while the app was closed, so the remaining time converges —
     * and reports the genuinely fresh entries via [onFresh] for
     * the bonus/penalty notification. Registered by
     * LockGuardService so it works with the app closed.
     */
    fun listenLedger(
        context: Context,
        onFresh: (List<RewardEntry>) -> Unit,
        onError: (() -> Unit)? = null,
    ): ListenerRegistration? {
        val fid = familyId(context)
        if (!isConfigured(context) || fid == null) return null
        // v0.10.211: this listener is the essential lock-release
        // path (parent bonus must unlock a child device that never
        // opens the app), so the local hard-cap estimate must not
        // gate it -- same rule fetchLedgerEntries already follows.
        // Only a real 429 backoff defers registration, and callers
        // retry registration periodically (LockGuardService), so a
        // deferred/failed registration no longer stays dead until
        // the service reconnects or the app is opened.
        if (quotaBackedOff(context)) return null
        val appContext = context.applicationContext
        // v0.10.174: once a cursor exists, subscribe only to the
        // overlap window after it instead of re-reading the newest
        // 500 entries on every cold start / reconnect. With no
        // cursor yet (fresh install) keep the newest-500 window;
        // the full-page backfill below then pages the rest and
        // sets the cursor.
        val cursor = cursorMs(appContext, KEY_LEDGER_CURSOR_MS, fid)
        val base = FirebaseFirestore.getInstance()
            .collection("families").document(fid)
            .collection("ledger")
        val query = if (cursor > 0L) {
            base.whereGreaterThan("uploadedAt", cursorTimestamp(cursor))
                .orderBy("uploadedAt", Query.Direction.DESCENDING)
        } else {
            base.orderBy("createdAtMs", Query.Direction.DESCENDING)
        }
        return query
            .limit(500)
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    recordError(appContext, "원장 실시간 수신", error)
                    // Firestore terminates a listener on error; tell
                    // the owner so it can drop the dead registration
                    // and re-register instead of waiting forever.
                    onError?.invoke()
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                countReads(appContext, snap.documentChanges.size, "ledger_listener")
                val remote = snap.documents.mapNotNull { doc ->
                    parseLedgerEntry(doc.id, doc.data ?: emptyMap())
                }
                val fresh = UsageMeter.mergeRemoteLedger(appContext, remote)
                if (fresh.isNotEmpty()) onFresh(fresh)
                // Advance the shared cursor when this snapshot is
                // the whole window; a full page defers to the
                // backfill fetch, which pages everything and moves
                // the cursor itself.
                if (snap.documents.size < 500) {
                    val maxUploadedMs = snap.documents
                        .maxOfOrNull { uploadedAtMs(it) } ?: 0L
                    saveCursorMs(
                        appContext, KEY_LEDGER_CURSOR_MS, fid,
                        maxUploadedMs,
                    )
                }
                // A full page means older entries exist beyond the
                // newest 500 and this listener will never see them
                // (fresh install / long offline). Page through the
                // whole ledger once in a while; merge dedupes by
                // sessionId, so replays pay nothing twice.
                if (snap.documents.size >= 500) {
                    val now = System.currentTimeMillis()
                    if (now - lastLedgerBackfillMs >= DIAG_THROTTLE_MS) {
                        lastLedgerBackfillMs = now
                        fetchLedgerEntries(appContext) { all ->
                            if (all != null) {
                                val olderFresh =
                                    UsageMeter.mergeRemoteLedger(appContext, all)
                                if (olderFresh.isNotEmpty()) onFresh(olderFresh)
                            }
                        }
                    }
                }
            }
    }

    /**
     * Parent quiz alerts (2026-12-26 user: 아이가 문제 풀면 부모한테
     * 알림): listen for ledger entries created at/after [sinceMs] so
     * the parent alert service can notify on a child's finished
     * quiz/challenge. Read-only — unlike [listenLedger] this never
     * merges into the local ledger or wallet; the parent's normal
     * auto-sync owns that. Caller dedupes by sessionId + watermark,
     * so replays after a restart do not re-alert.
     */
    fun listenLedgerSince(
        context: Context,
        sinceMs: Long,
        // v0.10.217: a terminated listener reports here so the
        // resident service drops the dead registration and
        // re-registers instead of staying deaf.
        onError: () -> Unit = {},
        onEntries: (List<RewardEntry>) -> Unit,
    ): ListenerRegistration? {
        val fid = familyId(context)
        if (!isConfigured(context) || fid == null) return null
        // v0.10.222 (#314): parent quiz alerts are essential, like
        // the time-request listener. The local hard-cap estimate
        // (nonEssentialQuotaBlocked) must not block registration --
        // a parent phone at its own 8,000-read cap went deaf while
        // the records still synced. Only a real Firestore 429
        // backoff defers registration; the resident service
        // retries every 5 minutes.
        if (quotaBackedOff(context)) return null
        val appContext = context.applicationContext
        return FirebaseFirestore.getInstance()
            .collection("families").document(fid)
            .collection("ledger")
            .whereGreaterThanOrEqualTo("createdAtMs", sinceMs)
            .orderBy("createdAtMs", Query.Direction.DESCENDING)
            .limit(100)
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    recordError(appContext, "퀴즈 알림 수신", error)
                    onError()
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                countReads(appContext, snap.documentChanges.size, "ledger_listener")
                // Newest 100, handed over oldest-first so alerts
                // post in session order.
                onEntries(
                    snap.documents.mapNotNull { doc ->
                        parseLedgerEntry(doc.id, doc.data ?: emptyMap())
                    }.sortedBy { it.createdAtMs },
                )
            }
    }

    /**
     * Download 1-minute usage deltas for [dayKeys] (#5 P1-1). Until now
     * usageLedger was upload-only, so the parent phone's wallet never
     * saw the child's usage and "오늘 사용" stayed 0 forever. The parent
     * merges them idempotently by delta id through
     * [com.kimsh5725.studyreward.guard.UsageMeter.applyRemoteDeltas].
     */
    fun fetchUsageDeltas(
        context: Context,
        dayKeys: List<String>,
        onDone: (List<UsageDelta>?) -> Unit,
    ) = fetchUsageDeltasCoalesced(context, dayKeys, false, onDone)

    private fun fetchUsageDeltasCoalesced(
        context: Context,
        dayKeys: List<String>,
        force: Boolean,
        onDone: (List<UsageDelta>?) -> Unit,
    ) {
        // Usage deltas are produced in 1-minute windows, so
        // polling faster than that mostly pays the empty-query
        // minimum per day key (the parent's biggest path).
        // Skip a round that starts within 50s of the last
        // successful incremental fetch; the next round gets
        // the same deltas, at most one round later. First
        // fetches and the daily reconciliation never skip.
        val fid = familyId(context)
        val now = System.currentTimeMillis()
        if (!force && fid != null &&
            now - lastUsageFetchOkMs < 50_000L &&
            incrementalOk(context, KEY_USAGE_CURSOR_MS, fid) &&
            !reconcileDue(context, KEY_USAGE_CURSOR_MS, fid, now)
        ) {
            onDone(emptyList())
            return
        }
        synchronized(usageWaiters) {
            val joinExisting = usageWaiters.isNotEmpty()
            usageWaiters += dayKeys to onDone
            if (joinExisting) return
        }
        fetchUsageDeltasOnce(context, dayKeys) { result ->
            if (result != null) {
                lastUsageFetchOkMs = System.currentTimeMillis()
            }
            val waiters = synchronized(usageWaiters) {
                val copy = usageWaiters.toList()
                usageWaiters.clear()
                copy
            }
            val retry = mutableListOf<
                Pair<List<String>, (List<UsageDelta>?) -> Unit>>()
            waiters.forEach { (keys, waiter) ->
                if (keys == dayKeys) {
                    waiter(result)
                } else {
                    retry += keys to waiter
                }
            }
            retry.forEach { (keys, waiter) ->
                // Different day keys (date rollover mid-flight)
                // were not covered by the shared result; run
                // them now instead of throttling them away.
                fetchUsageDeltasCoalesced(context, keys, true, waiter)
            }
        }
    }

    private fun fetchUsageDeltasOnce(
        context: Context,
        dayKeys: List<String>,
        onDone: (List<UsageDelta>?) -> Unit,
    ) {
        val fid = familyId(context)
        if (!isConfigured(context) || fid == null || dayKeys.isEmpty()) {
            onDone(emptyList())
            return
        }
        val db = FirebaseFirestore.getInstance()
        // v0.10.174: incremental on uploadedAt; re-reading two days of 1-minute deltas
        // every 30s round was a quota burner on its own.
        val startedAt = System.currentTimeMillis()
        if (nonEssentialQuotaBlocked(context) ||
            downloadBackedOff(context, "usage")
        ) {
            onDone(null)
            return
        }
        val cursor = cursorMs(context, KEY_USAGE_CURSOR_MS, fid)
        val incremental =
            incrementalOk(context, KEY_USAGE_CURSOR_MS, fid)
        val reconcile =
            reconcileDue(context, KEY_USAGE_CURSOR_MS, fid, startedAt)
        var maxUploadedMs = 0L
        val found = mutableListOf<UsageDelta>()
        var failed = false
        fun next(index: Int) {
            if (index >= dayKeys.size) {
                if (!failed) {
                    saveCursorMs(
                        context, KEY_USAGE_CURSOR_MS, fid,
                        when {
                            maxUploadedMs > 0L -> maxUploadedMs
                            (incremental || reconcile) -> cursor
                            else -> 0L
                        },
                    )
                    if (!incremental || reconcile) {
                        markReconciled(
                            context, KEY_USAGE_CURSOR_MS, fid, startedAt,
                        )
                    }
                }
                // null = a fetch failed: skip this round instead of applying
                // a partial set (#5 review MEDIUM).
                if (!failed) noteDownloadSuccess(context, "usage")
                onDone(if (failed) null else found)
                return
            }
            val dayKey = dayKeys[index]
            // v0.10.48: cursor-page each day; deltas are 1/minute,
            // so a long day passed the old 500 cap and the oldest
            // same-day usage silently vanished from the parent.
            fun page(
                after: com.google.firebase.firestore.DocumentSnapshot?,
            ) {
                val base = db.collection("families").document(fid)
                    .collection("usageLedger").document(dayKey)
                    .collection("deltas")
                var query = (when {
                    reconcile -> base.whereGreaterThanOrEqualTo(
                        "windowEndMs",
                        startedAt - USAGE_RECONCILE_WINDOW_MS,
                    ).orderBy("windowEndMs", Query.Direction.DESCENDING)
                    incremental -> base.whereGreaterThan(
                        "uploadedAt", cursorTimestamp(cursor),
                    ).orderBy("uploadedAt", Query.Direction.DESCENDING)
                    else -> base.orderBy(
                        "windowEndMs", Query.Direction.DESCENDING,
                    )
                }).limit(500)
                if (after != null) query = query.startAfter(after)
                query.get()
                    .addOnSuccessListener { snap ->
                        countReads(
                            context,
                            maxOf(1, snap.documents.size),
                            "app_usage",
                        )
                        if (!incremental || reconcile) {
                            backfillUploadedAt(context, snap.documents)
                        }
                        for (doc in snap.documents) {
                            val uploaded = uploadedAtMs(doc)
                            if (uploaded > maxUploadedMs) {
                                maxUploadedMs = uploaded
                            }
                            parseUsageDelta(
                                doc.id, dayKey, doc.data ?: emptyMap(),
                            )?.let { found += it }
                        }
                        if (snap.documents.size >= 500) {
                            page(snap.documents.last())
                        } else {
                            next(index + 1)
                        }
                    }
                    .addOnFailureListener { e ->
                        noteDownloadFailure(context, "usage")
                        recordError(context, "사용량 조회", e)
                        failed = true
                        next(index + 1)
                    }
            }
            page(null)
        }
        next(0)
    }

    private fun parseUsageDelta(
        id: String,
        dayKey: String,
        data: Map<String, Any?>,
    ): UsageDelta? {
        return try {
            fun num(key: String): Long = (data[key] as? Number)?.toLong() ?: 0L
            val childId = data["childId"] as? String ?: return null
            val deviceId = data["deviceId"] as? String ?: return null
            val delta = UsageDelta(
                id = id,
                childId = childId,
                deviceId = deviceId,
                dayKey = dayKey,
                seq = num("seq"),
                pkg = data["pkg"] as? String ?: "",
                windowStartMs = num("windowStartMs"),
                windowEndMs = num("windowEndMs"),
                requestedSec = num("requestedSec").toInt(),
                baseSec = num("baseSec").toInt(),
                childDeviceSec = num("childDeviceSec").toInt(),
                deviceCommonSec = num("deviceCommonSec").toInt(),
                childWideSec = num("childWideSec").toInt(),
                carriedSec = num("carriedSec").toInt(),
            )
            // #5 review HIGH: reject implausible pool parts (each <= requested,
            // sum <= requested, sane seq) before they can reach the wallet.
            if (!delta.isPlausible()) null else delta
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Download 문항별 상세 + 풀이노트 + 소요시간 (#7 P1-3). studyHistory
     * was upload-only, so the parent phone never saw a session's
     * questions, notes or duration. Callers merge by sessionId through
     * [com.kimsh5725.studyreward.domain.StudyHistory.mergedWith].
     */
    fun fetchStudyHistory(
        context: Context,
        onDone: (List<StudyRecord>) -> Unit,
    ) {
        synchronized(studyWaiters) {
            val joinExisting = studyWaiters.isNotEmpty()
            studyWaiters += onDone
            if (joinExisting) return
        }
        fetchStudyHistoryOnce(context) { result ->
            val waiters = synchronized(studyWaiters) {
                val copy = studyWaiters.toList()
                studyWaiters.clear()
                copy
            }
            waiters.forEach { it(result) }
        }
    }

    private fun fetchStudyHistoryOnce(
        context: Context,
        onDone: (List<StudyRecord>) -> Unit,
    ) {
        val fid = familyId(context)
        if (!isConfigured(context) || fid == null) {
            onDone(emptyList())
            return
        }
        // v0.10.174: incremental on uploadedAt; every pass pages
        // so a burst of new records is not truncated at 500.
        val startedAt = System.currentTimeMillis()
        // 문항 상세 is essential like the ledger (2027-01-02
        // 전수점검): gating it on the local hard-cap estimate
        // (nonEssentialQuotaBlocked) left 부모 화면 문항 기록만
        // 비어 있었다 while 점수·적립 arrived. Only a real 429
        // freeze (quotaBackedOff) pauses it; the incremental
        // query is a handful of docs a day.
        if (quotaBackedOff(context) ||
            downloadBackedOff(context, "study")
        ) {
            onDone(emptyList())
            return
        }
        val cursor = cursorMs(context, KEY_STUDY_CURSOR_MS, fid)
        val incremental =
            incrementalOk(context, KEY_STUDY_CURSOR_MS, fid)
        val reconcile =
            reconcileDue(context, KEY_STUDY_CURSOR_MS, fid, startedAt)
        var maxUploadedMs = 0L
        val found = mutableListOf<StudyRecord>()
        fun page(after: DocumentSnapshot?) {
            val base = FirebaseFirestore.getInstance()
                .collection("families").document(fid)
                .collection("studyHistory")
            var query = (when {
                reconcile -> base.whereGreaterThanOrEqualTo(
                    "createdAtMs", startedAt - RECONCILE_WINDOW_MS,
                ).orderBy("createdAtMs", Query.Direction.DESCENDING)
                incremental -> base.whereGreaterThan(
                    "uploadedAt", cursorTimestamp(cursor),
                ).orderBy("uploadedAt", Query.Direction.DESCENDING)
                else -> base.orderBy(
                    "createdAtMs", Query.Direction.DESCENDING,
                )
            }).limit(500)
            if (after != null) query = query.startAfter(after)
            query.get()
                .addOnSuccessListener { snap ->
                    countReads(
                        context,
                        maxOf(1, snap.documents.size),
                        "study_history",
                    )
                    if (!incremental || reconcile) {
                        backfillUploadedAt(context, snap.documents)
                    }
                    // Cursor advances only past documents that
                    // parsed: a malformed doc must stay inside
                    // the overlap window for a retry instead of
                    // being skipped forever (2027-01-02).
                    for (doc in snap.documents) {
                        val record = parseStudyRecord(
                            doc.id, doc.data ?: emptyMap(),
                        ) ?: continue
                        found += record
                        val uploaded = uploadedAtMs(doc)
                        if (uploaded > maxUploadedMs) {
                            maxUploadedMs = uploaded
                        }
                    }
                    // Page the full pass too: capping it at the
                    // newest 500 permanently hid late-uploaded
                    // older sessions once the cursor passed them.
                    if (snap.documents.size >= 500) {
                        page(snap.documents.last())
                    } else {
                        saveCursorMs(
                            context, KEY_STUDY_CURSOR_MS, fid,
                            when {
                                maxUploadedMs > 0L -> maxUploadedMs
                                (incremental || reconcile) -> cursor
                                // No uploadedAt yet: device clock may
                                // run ahead of the server, so keep the
                                // cursor a day back (Gemini edge case).
                                else -> 0L
                            },
                        )
                        if (!incremental || reconcile) {
                            markReconciled(
                                context, KEY_STUDY_CURSOR_MS, fid,
                                startedAt,
                            )
                        }
                        // Missing until now: the failure counter
                        // never reset, so one intermittent error
                        // re-armed a 10-minute block every time.
                        noteDownloadSuccess(context, "study")
                        onDone(found)
                    }
                }
                .addOnFailureListener { e ->
                    noteDownloadFailure(context, "study")
                    recordError(context, "문항별 기록 조회", e)
                    onDone(emptyList())
                }
        }
        page(null)
    }

    private fun parseStudyRecord(
        id: String,
        data: Map<String, Any?>,
    ): StudyRecord? = try {
        fun num(key: String): Long = (data[key] as? Number)?.toLong() ?: 0L
        fun ids(key: String): List<String> =
            (data[key] as? String)?.split(",")
                ?.filter { it.isNotBlank() } ?: emptyList()
        val childId = data["childId"] as? String ?: return null
        val dayKey = data["dayKey"] as? String ?: return null
        StudyRecord(
            sessionId = id,
            childId = childId,
            dayKey = dayKey,
            createdAtMs = num("createdAtMs"),
            score = num("score").toInt().coerceIn(0, 100),
            totalQuestions = num("totalQuestions").toInt().coerceAtLeast(0),
            firstCorrect = num("firstCorrect").toInt().coerceAtLeast(0),
            retryCorrect = num("retryCorrect").toInt().coerceAtLeast(0),
            creditedMinutes = num("creditedMinutes").toInt().coerceAtLeast(0),
            allowanceWon = num("allowanceWon").toInt().coerceAtLeast(0),
            perfectBonusMinutes = num("perfectBonusMinutes").toInt().coerceAtLeast(0),
            perfectBonusWon = num("perfectBonusWon").toInt().coerceAtLeast(0),
            wrongQuestionIds = ids("wrongQuestionIds"),
            firstAnswers = decodeSyncAnswers(data["firstAnswers"] as? String),
            retryAnswers = decodeSyncAnswers(data["retryAnswers"] as? String),
            questionIds = ids("questionIds"),
            noteStrokes = decodeSyncAnswers(data["noteStrokes"] as? String),
            durationSeconds = num("durationSeconds").coerceAtLeast(0L),
            parentCorrectQuestionIds = ids("parentCorrectQuestionIds"),
            reportedQuestionIds = ids("reportedQuestionIds"),
        )
    } catch (e: Exception) {
        null
    }

    private fun decodeSyncAnswers(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split(";").mapNotNull { entry ->
            val eq = entry.indexOf('=')
            if (eq <= 0) {
                null
            } else {
                try {
                    entry.substring(0, eq) to
                        java.net.URLDecoder.decode(entry.substring(eq + 1), "UTF-8")
                } catch (e: Exception) {
                    null
                }
            }
        }.toMap()
    }

    private fun parseLedgerEntry(
        id: String,
        data: Map<String, Any?>,
    ): RewardEntry? {
        return try {
        fun num(key: String): Long =
            (data[key] as? Number)?.toLong() ?: 0L
        RewardEntry(
            sessionId = id,
            childId = data["childId"] as? String ?: return null,
            creditedMinutes = num("creditedMinutes").toInt(),
            computedMinutes = num("computedMinutes").toInt()
                .coerceAtLeast(num("creditedMinutes").toInt()),
            score = num("score").toInt().coerceIn(0, 100),
            totalQuestions = num("totalQuestions").toInt()
                .coerceAtLeast(0),
            firstCorrect = num("firstCorrect").toInt().coerceAtLeast(0),
            retryCorrect = num("retryCorrect").toInt().coerceAtLeast(0),
            practice = data["practice"] as? Boolean ?: false,
            createdAtMs = num("createdAtMs"),
            dayKey = data["dayKey"] as? String ?: return null,
            kind = when (data["kind"] as? String) {
                "spend" -> RewardEntryKind.SPEND
                "penalty" -> RewardEntryKind.PENALTY
                else -> RewardEntryKind.CREDIT
            },
            // #181 penalty breakdown; absent on older documents.
            penaltyBaseSec = num("penaltyBaseSec").toInt().coerceAtLeast(0),
            penaltyDeviceBonusSec =
                num("penaltyDeviceBonusSec").toInt().coerceAtLeast(0),
            penaltyStaticBonusSec =
                num("penaltyStaticBonusSec").toInt().coerceAtLeast(0),
            penaltyLedgerSec = num("penaltyLedgerSec").toInt().coerceAtLeast(0),
            penaltyCarriedSec = num("penaltyCarriedSec").toInt().coerceAtLeast(0),
            // #198 actor; absent on older documents.
            actorUid = (data["actorUid"] as? String)?.take(128) ?: "",
            actorName = (data["actorName"] as? String)?.take(40) ?: "",
        )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Shared audit log (2026-12-29 user: 엄마 기록이 아빠 폰 통합
     * 로그에 안 보인다). Audit/diag lines used to live only in
     * each phone's local files, so a parent's registration, sync
     * and menu activity never reached the other parent's phone.
     * A signed-in parent phone now uploads its own audit lines to
     * families/{id}/auditLog (create-only, deterministic id, so a
     * retry never duplicates) and the unified log page downloads
     * them. Parent-only in rules: a child device cannot forge a
     * parent's name, and child activity already arrives through
     * the synced ledger. Failures stay silent apart from the local
     * diag log — the audit upload must never surface as a sync
     * error or recurse through [recordError].
     */
    fun uploadAuditEntry(
        context: Context,
        atMs: Long,
        actor: String,
        category: String,
        title: String,
        detail: String = "",
        status: String = "정상",
    ) {
        val fid = familyId(context) ?: return
        if (!isConfigured(context) || atMs <= 0L || title.isBlank()) return
        val user = FirebaseAuth.getInstance().currentUser ?: return
        if (user.isAnonymous) return
        val uid = user.uid
        val actorName = actor.takeIf { it.isNotBlank() }
            ?: ParentPinGate.records(context)
                .firstOrNull { it.actorUid == uid }?.actorName
            ?: "부모"
        val safeTitle = title.take(120)
        val docId = "audit-$atMs-" +
            (uid + actorName + safeTitle).hashCode()
                .toUInt().toString(16)
        val ref = FirebaseFirestore.getInstance()
            .collection("families").document(fid)
            .collection("auditLog").document(docId)
        val fields = mapOf<String, Any>(
            "atMs" to atMs,
            "actor" to actorName.take(40),
            "category" to category.take(20),
            "title" to safeTitle,
            "detail" to detail.take(120),
            "status" to status.take(10),
            "authUid" to uid,
            "uploadedAt" to FieldValue.serverTimestamp(),
        )
        FirebaseFirestore.getInstance().runTransaction { tx ->
            if (tx.get(ref).exists()) false else {
                tx.set(ref, fields)
                true
            }
        }.addOnFailureListener { e ->
            DiagLog.init(context)
            DiagLog.log(
                "sync_fail", role = "parent",
                code = (e as? FirebaseFirestoreException)?.code?.name
                    ?: e.javaClass.simpleName,
            )
        }
    }

    // v0.10.228: shared-audit cache. Reopening the unified log
    // re-read the whole audit window every time; 5 minutes of
    // staleness is invisible in a log page.
    @Volatile
    private var auditCacheAtMs: Long = 0L

    @Volatile
    private var auditCache: List<UnifiedLog.Entry>? = null

    /**
     * Download the shared audit entries plus one synthesised
     * "부모 등록" entry per registered parent (parentPins), so a
     * parent who registered before shared entries existed still
     * appears in the other parent's unified log. Either source
     * failing (offline, rules not deployed yet) still returns the
     * other; both failing returns empty and the page keeps its
     * local entries.
     */
    fun fetchSharedAuditEntries(
        context: Context,
        onDone: (List<UnifiedLog.Entry>) -> Unit,
    ) {
        val cachedAudit = auditCache
        if (cachedAudit != null &&
            System.currentTimeMillis() - auditCacheAtMs < 300_000L
        ) {
            onDone(cachedAudit)
            return
        }
        val fid = familyId(context)
        // v0.10.222: the unified log is non-essential and this
        // fetch reads up to 100 audit docs plus parentPins, so it
        // takes the non-essential gate and meters its reads --
        // uncounted, opening the log could burn real quota while
        // the local guard saw nothing. Local entries still show.
        if (!isConfigured(context) || fid == null ||
            nonEssentialQuotaBlocked(context)
        ) {
            onDone(emptyList())
            return
        }
        val family = FirebaseFirestore.getInstance()
            .collection("families").document(fid)
        fun fetchRegistrations(shared: List<UnifiedLog.Entry>) {
            family.collection("parentPins").get()
                .addOnSuccessListener { snap ->
                    countReads(
                        context,
                        maxOf(1, snap.documents.size),
                        "audit_log",
                    )
                    val registrations = snap.documents.mapNotNull { doc ->
                        UnifiedLog.fromParentRegistration(
                            actorName = doc.getString("actorName")
                                .orEmpty(),
                            atMs = doc.getLong("updatedAtMs") ?: 0L,
                        )
                    }
                    val merged = shared + registrations
                    auditCache = merged
                    auditCacheAtMs = System.currentTimeMillis()
                    onDone(merged)
                }
                .addOnFailureListener { onDone(shared) }
        }
        family.collection("auditLog")
            .orderBy("atMs", Query.Direction.DESCENDING)
            .limit(100)
            .get()
            .addOnSuccessListener { snap ->
                countReads(
                        context,
                        maxOf(1, snap.documents.size),
                        "audit_log",
                    )
                fetchRegistrations(
                    snap.documents.mapNotNull { doc ->
                        UnifiedLog.fromSharedAudit(
                            atMs = doc.getLong("atMs") ?: 0L,
                            actor = doc.getString("actor").orEmpty(),
                            categoryLabel =
                                doc.getString("category").orEmpty(),
                            title = doc.getString("title").orEmpty(),
                            detail = doc.getString("detail").orEmpty(),
                            status = doc.getString("status")
                                ?: "정상",
                        )
                    },
                )
            }
            .addOnFailureListener { fetchRegistrations(emptyList()) }
    }

    @Volatile
    private var immediateUploadInFlight = false

    @Volatile
    private var immediateUploadQueued = false

    @Volatile
    private var immediateUploadFailures = 0
    @Volatile
    private var immediateUploadNextAllowedMs = 0L

    private val immediateUploadExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor()

    /**
     * #195: upload pending records right now, outside MainActivity.
     * LockGuardService calls this immediately after each 60s
     * drawDelta, so the usage delta + SPEND entry reach Firestore
     * within seconds instead of waiting for the child app to be
     * opened/resumed (the parent home then shows the deduction on
     * its next 30s refresh). Coalesced: a call during an upload
     * queues exactly one rerun, so catch-up metering that flushes
     * several deltas back to back cannot storm Firestore. Failures
     * keep records pending for the next trigger, as everywhere.
     */
    fun uploadPendingNow(context: Context) {
        val appContext = context.applicationContext
        if (!isConfigured(appContext)) return
        val fid = familyId(appContext) ?: return
        synchronized(this) {
            if (immediateUploadInFlight) {
                immediateUploadQueued = true
                return
            }
            // Backoff (2026-12-30 safety patch): after outright
            // failures (quota 429 etc.) do not hammer Firestore
            // every metering minute; records stay pending and the
            // next trigger after the delay retries.
            if (System.currentTimeMillis() < immediateUploadNextAllowedMs) {
                return
            }
            immediateUploadInFlight = true
        }
        // Snapshot + pending-document scan off the main thread:
        // the guard tick calls this every charged minute.
        immediateUploadExecutor.execute {
        val snap = UsageMeter.snapshot(appContext)
        val history = StudyHistory.deserialize(
            appContext.getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
                .getString("study_history_v1", null),
        )
        val docs = SyncPlan.pendingDocuments(
            familyId = fid,
            ledger = snap.ledger,
            wallet = snap.wallet,
            lockEvents = GuardState.events(appContext),
            deviceId = FamilyAuth.pairedDeviceId(appContext)
                ?: GuardState.activeDeviceId(appContext) ?: "",
            syncedIds = syncedIds(appContext),
            history = history,
            // Only the paired child device uploads settle-* (see
            // SyncPlan); a parent snapshot must never win the
            // create-only race.
            includeSettleEntries =
                FamilyAuth.pairedDeviceId(appContext) != null,
        )
        uploadPending(appContext, docs) { result ->
            val rerun = synchronized(this) {
                immediateUploadInFlight = false
                val queued = immediateUploadQueued
                immediateUploadQueued = false
                if (result.failed > 0 && result.uploaded == 0 &&
                    result.alreadyPresent == 0
                ) {
                    immediateUploadFailures += 1
                    immediateUploadNextAllowedMs =
                        com.kimsh5725.studyreward.domain.UploadBackoff
                            .nextAllowedAtMs(
                                System.currentTimeMillis(),
                                immediateUploadFailures,
                            )
                    false
                } else {
                    immediateUploadFailures = 0
                    immediateUploadNextAllowedMs = 0L
                    queued
                }
            }
            if (rerun) uploadPendingNow(appContext)
        }
        }
    }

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
            // A throttled spend hint may be due even when this
            // round has nothing to upload (RTDB hint, v0.10.215).
            RtdbSignal.publishAfterUpload(context, emptyList())
            RtdbSignal.ensureListening(context)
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
            uploadNext(context, docs, 0, uid, 0, 0, 0, mutableListOf(), onDone)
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
        landed: MutableList<SyncDocument>,
        onDone: (UploadResult) -> Unit,
    ) {
        if (index >= docs.size) {
            // RTDB hint (v0.10.215): one hint per finished round,
            // only for documents Firestore actually confirmed.
            RtdbSignal.publishAfterUpload(context, landed)
            RtdbSignal.ensureListening(context)
            if (uploaded + alreadyPresent > 0) {
                prefs(context).edit()
                    .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                    .apply()
            }
            DiagLog.init(context)
            if (failed > 0) {
                DiagLog.log(
                    "sync_fail",
                    role = if (isAnonymous(context)) "child" else "parent",
                    count = failed,
                )
            } else if (uploaded + alreadyPresent > 0) {
                DiagLog.log(
                    "sync_ok",
                    role = if (isAnonymous(context)) "child" else "parent",
                    count = uploaded + alreadyPresent,
                )
            }
            // Shared audit: a parent phone that actually uploaded
            // (or failed) shows up in the other parent's unified
            // log as 동기화 성공/일부 실패 under their own name.
            // alreadyPresent-only rounds are skipped so auto-sync
            // cannot spam the shared log.
            if (!isAnonymous(context) &&
                (uploaded > 0 || failed > 0)
            ) {
                uploadAuditEntry(
                    context,
                    atMs = System.currentTimeMillis(),
                    actor = "",
                    category = "동기화",
                    title = if (failed > 0) {
                        "동기화 일부 실패"
                    } else {
                        "동기화 성공"
                    },
                    detail = "새로 ${uploaded}건" +
                        if (failed > 0) " · 대기 유지 ${failed}건" else "",
                    status = if (failed > 0) "오류" else "정상",
                )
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
        countReads(context, 1, "upload")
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
            if (created) countWrites(context, 1, "upload")
            clearError(context)
            markSynced(context, doc.id)
            landed += doc
            uploadNext(
                context, docs, index + 1, uid,
                uploaded + if (created) 1 else 0,
                alreadyPresent + if (created) 0 else 1,
                failed, landed, onDone,
            )
        }.addOnFailureListener { e ->
            val quotaFailed = noteQuotaFailure(context, e, kind = "write")
            recordError(
                context,
                "기록 업로드(${doc.id.substringBefore(':')})",
                e,
                alreadyCountedQuota = true,
            )
            if (quotaFailed) {
                // v0.10.201: RESOURCE_EXHAUSTED — every remaining
                // tx.get would fail the same way until the Pacific
                // reset, so stop here instead of walking the whole
                // pending queue. Unattempted docs stay pending
                // (not marked synced) and upload after the reset;
                // the persisted quota backoff gates downloads and
                // listeners meanwhile.
                uploadNext(
                    context, docs, docs.size, uid,
                    uploaded, alreadyPresent,
                    failed + (docs.size - index), landed, onDone,
                )
                return@addOnFailureListener
            }
            // Keep going: one rejected document must not starve the
            // SPEND/usage/lock documents behind it. The failed id is
            // not marked synced, so the next run retries it.
            uploadNext(
                context, docs, index + 1, uid,
                uploaded, alreadyPresent, failed + 1, landed, onDone,
            )
        }
    }
}
