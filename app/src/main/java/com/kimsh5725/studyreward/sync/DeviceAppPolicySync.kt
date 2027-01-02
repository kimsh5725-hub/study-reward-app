package com.kimsh5725.studyreward.sync

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.content.pm.PackageManager
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.kimsh5725.studyreward.diag.DiagLog
import com.kimsh5725.studyreward.domain.BonusSources
import com.kimsh5725.studyreward.domain.Carryover
import com.kimsh5725.studyreward.domain.CarryoverBuckets
import com.kimsh5725.studyreward.domain.DailySettlement
import com.kimsh5725.studyreward.domain.DeviceAppPolicy
import com.kimsh5725.studyreward.domain.InstalledApp
import com.kimsh5725.studyreward.domain.RewardDayKey
import com.kimsh5725.studyreward.guard.ActiveProfileResolver
import com.kimsh5725.studyreward.guard.AppUsageStore
import com.kimsh5725.studyreward.guard.GuardState
import com.kimsh5725.studyreward.guard.UsageMeter
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Per-device allowed-app policy sync (user direction 2026-12-24:
 * 공통 설정 → 기기 관리 → 기기별 설정, because installed apps differ
 * per device).
 *
 * Storage: families/{familyId}/devices/{deviceId}
 *   installedApps
 [{label, packageName}]  (child publishes)
 *   installedAppsUpdatedAtMs
 *   appUsageDayKey/appUsageSec/appUsageLabels
 (child publishes)
 *   appUsageUpdatedAtMs
 *   batteryLevel/batteryCharging/batteryUpdatedAtMs (child publishes,
 *
 separate from location so a stale/indoor fix never freezes it)
 *   allowedPackages
 [packageName]
 (parent writes)
 *   appPolicyUpdatedAtMs
 *   lockEnabled / lockEnabledUpdatedAtMs (parent writes, 기기별
 *     잠금 활성화/비활성화 2026-12-31)
 *   lockAppliedEnabled / lockAppliedUpdatedAtMs (child publishes
 *     its actual lock state so the parent sees 반영 여부)
 *
 * Publishing must not depend on the child opening the app home
 * (2026-12-27: parent saw "아직 이 기기의 앱 목록이 올라오지
 * 않았어요" for a paired device): the guard service also calls
 * [publishAndApply] on connect, screen-on and its heartbeat poll,
 * and a failed write is logged instead of swallowed.
 *
 * firestore.rules lets the bound child device update only the
 * installedApps fields of its own device doc; the allowed list stays
 * parent-only, so a child cannot allow its own apps. The child
 * applies a newer parent policy to [GuardState] whenever it syncs.
 */
object DeviceAppPolicySync {

    data class LoadResult(
        val ok: Boolean,
        val policy: DeviceAppPolicy?,
        val message: String,
    )

    /**
     * Apps the parent may allow on this device (no broad
     * package-query permission): launcher apps plus the default
     * system apps. 전화·메시지·삼성페이 can have no launcher entry
     * on a Galaxy child device, so a launcher-only list hid them
     * from the allowed-app search (2026-12-30 user report, 목록
     * 47개). Default handlers (dialer/SMS), the APP_* categories
     * and the known default packages are merged in; duplicates
     * collapse in [DeviceAppPolicy.normalizeInstalled].
     */
    fun localInstalledApps(context: Context): List<InstalledApp> {
        val pm = context.packageManager
        val found = mutableListOf<InstalledApp>()
        fun query(intent: Intent) {
            @Suppress("DEPRECATION")
            val resolved = try {
                pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            } catch (e: Exception) {
                emptyList()
            }
            resolved.forEach {
                found += InstalledApp(
                    label = it.loadLabel(pm).toString(),
                    packageName = it.activityInfo.packageName,
                )
            }
        }
        query(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER))
        listOf(
            Intent.CATEGORY_APP_MESSAGING,
            Intent.CATEGORY_APP_BROWSER,
            Intent.CATEGORY_APP_CALENDAR,
            Intent.CATEGORY_APP_CONTACTS,
            Intent.CATEGORY_APP_EMAIL,
            Intent.CATEGORY_APP_GALLERY,
            Intent.CATEGORY_APP_MAPS,
        ).forEach { category ->
            query(Intent(Intent.ACTION_MAIN).addCategory(category))
        }
        // The actual default dialer / SMS app on this device,
        // whatever package the OEM chose.
        listOf(
            Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:")),
            Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:")),
        ).forEach { intent ->
            @Suppress("DEPRECATION")
            val resolved = try {
                pm.resolveActivity(intent, PackageManager.MATCH_ALL)
            } catch (e: Exception) {
                null
            }
            // No default handler: resolveActivity returns the
            // system resolver ("android") — never list that as
            // an allow-able app (제미나이 보완 2026-12-30).
            resolved?.takeIf {
                it.activityInfo.packageName != "android"
            }?.let {
                found += InstalledApp(
                    label = it.loadLabel(pm).toString(),
                    packageName = it.activityInfo.packageName,
                )
            }
        }
        // Known default packages (삼성페이 등): included when
        // installed on this device, even if currently disabled —
        // dropping disabled ones made 기본앱 vanish from the
        // parent list entirely (2026-12-31). MATCH_DISABLED_*
        // also sees packages whose components are all disabled.
        DeviceAppPolicy.DEFAULT_APP_PACKAGES.forEach { pkg ->
            val info = try {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(
                    pkg,
                    PackageManager.MATCH_DISABLED_COMPONENTS or
                        PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS,
                )
            } catch (e: Exception) {
                null
            }
            if (info != null) {
                val systemLabel =
                    pm.getApplicationLabel(info).toString()
                // Append the Korean alias when the system label
                // does not already contain it ("Samsung Wallet"
                // -> "Samsung Wallet (삼성페이)"), so the parent
                // recognises and can search it in Korean.
                val alias = DeviceAppPolicy.defaultAlias(pkg)
                val label = if (alias != null &&
                    !systemLabel.contains(alias)
                ) {
                    "$systemLabel ($alias)"
                } else {
                    systemLabel
                }
                found += InstalledApp(label = label, packageName = pkg)
            }
        }
        return DeviceAppPolicy.normalizeInstalled(
            found,
            ownPackage = context.packageName,
        )
    }

    private fun deviceRef(context: Context, deviceId: String) =
        FirebaseSync.familyId(context)?.let { familyId ->
            FirebaseFirestore.getInstance()
                .collection("families").document(familyId)
                .collection("devices").document(deviceId)
        }

    /**
     * Child device: publish this device's installed list and apply the
     * parent's allowed list if it is newer than what we applied.
     * Best-effort and silent: failure keeps the local policy, and the
     * next child-home visit retries.
     */
    fun publishAndApply(
        context: Context,
        deviceId: String,
        forceInstalled: Boolean = false,
        onComplete: (() -> Unit)? = null,
    ) {
        // Broadcast receivers (app update / boot) pass onComplete so
        // they can hold the process with goAsync() until the
        // installed-list write actually lands; without it the
        // process can be killed right after onReceive returns and
        // the upload silently never happens (2026-12-27 나은이폰:
        // 업데이트해도 앱리스트 안 올라옴, 권한 문제 아님).
        // Fires exactly once on every path.
        val completed = AtomicBoolean(false)
        fun complete() {
            if (completed.compareAndSet(false, true)) onComplete?.invoke()
        }
        if (!FirebaseSync.isConfigured(context)) {
            complete()
            return
        }
        val ref = deviceRef(context, deviceId)
        if (ref == null) {
            complete()
            return
        }
        FirebaseSync.ensureAnonymousAuth(context) { uid ->
            if (uid == null) {
                complete()
                return@ensureAnonymousAuth
            }
            val now = System.currentTimeMillis()
            val apps = localInstalledApps(context)
            val prefs = context.getSharedPreferences("device_app_policy", Context.MODE_PRIVATE)
            // Throttle the installed-list write: only when the list
            // changed or 30 minutes passed. Usage is fresher (the
            // parent watches it today): publish when it changed and
            // 5 minutes passed, or the reward day rolled over.
            val fingerprint = apps.joinToString(",") { it.packageName }.hashCode()
            // App update (versionCode change) forces a re-publish even
            // when the list is unchanged: the parent may be looking at
            // a doc the old build never wrote, and the 30-minute
            // throttle must not hide that (2026-12-27 나은이폰).
            val versionCode = try {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
                    .longVersionCode
            } catch (e: Exception) {
                -1L
            }
            val installedDue = forceInstalled ||
                prefs.getLong("published_version_code", -1L) != versionCode ||
                prefs.getInt("published_fingerprint", 0) != fingerprint ||
                now - prefs.getLong("published_at_ms", 0L) > 30 * 60_000L
            val (usageDay, usageSec) = AppUsageStore.snapshot(context)
            val usageFingerprint = usageSec.entries
                .sortedBy { it.key }
                .joinToString(",") { "${it.key}:${it.value / 60}" }
                .hashCode()
            // Publish on a day rollover even when today's map is
            // still empty, so yesterday's map is cleared from the
            // device doc instead of lingering under a stale day key.
            val usageDue = prefs.getString("usage_day", null) != usageDay ||
                (usageSec.isNotEmpty() &&
                    prefs.getInt("usage_fingerprint", 0) != usageFingerprint &&
                    now - prefs.getLong("usage_published_at_ms", 0L) > 5 * 60_000L)
            // Installed list and usage are separate writes so one
            // failing (rules cap, stale deploy) never atomically
            // rejects the other (2026-12-27 제미나이 지적).
            // mergeFields, not merge(): plain merge() deep-merges
            // nested maps, so yesterday's appUsageSec/Labels keys
            // would survive a day rollover and accumulate until
            // the rules' 50-key cap rejects every publish.
            if (installedDue) {
                val fields = mapOf<String, Any>(
                    "installedApps" to apps.map {
                        mapOf("label" to it.label, "packageName" to it.packageName)
                    },
                    "installedAppsUpdatedAtMs" to now,
                    "installedAppsUpdatedAt" to FieldValue.serverTimestamp(),
                    // Clear any earlier failure note on success.
                    "installedAppsPublishError" to "",
                    "installedAppsPublishErrorAtMs" to 0L,
                )
                ref.set(fields, SetOptions.mergeFields(fields.keys.toList()))
                    .addOnSuccessListener {
                        // Record the throttle only after the write
                        // lands: a failed upload must not block retries.
                        prefs.edit()
                            .putInt("published_fingerprint", fingerprint)
                            .putLong("published_at_ms", System.currentTimeMillis())
                            .putLong("published_version_code", versionCode)
                            .apply()
                        complete()
                    }
                    .addOnFailureListener { e ->
                        DiagLog.log(
                            "device_apps_publish_fail", role = "child",
                            code = e.javaClass.simpleName,
                        )
                        // A stale deployed ruleset may not know the
                        // publish-error fields yet and reject the whole
                        // write (#252~255). Retry once with only the
                        // long-standing installed-list fields before
                        // recording the failure.
                        val retryFields = mapOf<String, Any>(
                            "installedApps" to apps.map {
                                mapOf(
                                    "label" to it.label,
                                    "packageName" to it.packageName,
                                )
                            },
                            "installedAppsUpdatedAtMs" to now,
                            "installedAppsUpdatedAt" to
                                FieldValue.serverTimestamp(),
                        )
                        ref.set(
                            retryFields,
                            SetOptions.mergeFields(retryFields.keys.toList()),
                        ).addOnSuccessListener {
                            prefs.edit()
                                .putInt("published_fingerprint", fingerprint)
                                .putLong(
                                    "published_at_ms",
                                    System.currentTimeMillis(),
                                )
                                .putLong("published_version_code", versionCode)
                                .apply()
                            complete()
                        }.addOnFailureListener {
                        // Surface the failure on the device doc so the
                        // parent screen can say why the list is missing
                        // instead of a bare "아직 안 올라왔어요". Best
                        // effort: if this write is also rejected there
                        // is nothing more the child can do.
                        ref.set(
                            mapOf<String, Any>(
                                "installedAppsPublishError" to
                                    e.javaClass.simpleName.take(60),
                                "installedAppsPublishErrorAtMs" to
                                    System.currentTimeMillis(),
                            ),
                            SetOptions.mergeFields(
                                listOf(
                                    "installedAppsPublishError",
                                    "installedAppsPublishErrorAtMs",
                                ),
                            ),
                        )
                            .addOnSuccessListener { complete() }
                            .addOnFailureListener { complete() }
                        }
                    }
            } else {
                // Nothing to publish; do not hold a receiver open.
                complete()
            }
            if (usageDue) {
                // firestore.rules caps appUsageSec/Labels at 50 keys;
                // a busy day easily passes that and the whole write
                // was rejected, so the parent top-3 stayed empty
                // (#254). Publish the 50 longest-used apps only.
                val cappedUsage = usageSec.entries
                    .sortedByDescending { it.value }
                    .take(50)
                    .associate { it.key to it.value }
                val fields = mapOf<String, Any>(
                    "appUsageDayKey" to usageDay,
                    "appUsageSec" to cappedUsage,
                    "appUsageLabels" to usageLabels(context, cappedUsage.keys),
                    "appUsageUpdatedAtMs" to now,
                    "appUsageUpdatedAt" to FieldValue.serverTimestamp(),
                )
                ref.set(fields, SetOptions.mergeFields(fields.keys.toList()))
                    .addOnSuccessListener {
                        prefs.edit()
                            .putString("usage_day", usageDay)
                            .putInt("usage_fingerprint", usageFingerprint)
                            .putLong(
                                "usage_published_at_ms",
                                System.currentTimeMillis(),
                            )
                            .apply()
                    }
                    .addOnFailureListener { e ->
                        DiagLog.log(
                            "device_usage_publish_fail", role = "child",
                            code = e.javaClass.simpleName,
                        )
                    }
            }
            publishBattery(context, ref, prefs, now)
            publishWallet(context, ref, prefs, now)
            publishLockApplied(context, ref, prefs, now)
            // v0.10.201: this device-doc get ran on every
            // publishAndApply (guard connect, screen-on, heartbeat)
            // with no throttle and no quota handling. The policy
            // also arrives via the guard's device-doc listener, so
            // the throttle only delays the fallback path.
            // v0.10.229: 2 -> 15 minutes. At 2 minutes this single
            // fallback get was up to 720 reads/day/device (472 in
            // the first per-device meter report) for a document
            // the listener already delivers; 15 minutes caps it at
            // 96/day while still healing a dead listener the same
            // quarter hour. forceInstalled still bypasses it.
            val policyGetDue = forceInstalled ||
                now - prefs.getLong("policy_get_at_ms", 0L) > 15 * 60_000L
            if (!policyGetDue || FirebaseSync.quotaBackedOff(context)) {
                return@ensureAnonymousAuth
            }
            prefs.edit().putLong("policy_get_at_ms", now).apply()
            FirebaseSync.countReads(context, 1, "policy")
            ref.get()
                .addOnSuccessListener { doc ->
                    if (!doc.exists()) return@addOnSuccessListener
                    val policy = parse(doc.data)
                    // Per-device lock switch: apply a newer parent
                    // flip, then publish the resulting actual state
                    // so the parent toggle shows 반영 완료.
                    if (applyLockPolicy(context, policy)) {
                        publishLockApplied(
                            context, ref, prefs,
                            System.currentTimeMillis(),
                        )
                    }
                    applyAllowedPolicy(context, policy)
                }
                .addOnFailureListener { e ->
                    FirebaseSync.noteQuotaFailure(context, e)
                }
        }
    }

    /**
     * Battery on the device doc, written separately from the
     * installed/usage fields (2026-12-27): location uploads used to
     * carry it, so an indoor/stationary device froze the parent
     * battery line at the last good fix. This rides the same
     * publishAndApply calls (guard connect, screen-on, heartbeat),
     * so no new timer or GPS is involved. A separate set() also
     * means a rules deploy that has not landed yet can only reject
     * this write, never the installed/usage publish. Throttled:
     * on change, or every 5 minutes so the parent timestamp stays
     * fresh while the level sits still.
     */
    private fun publishBattery(
        context: Context,
        ref: com.google.firebase.firestore.DocumentReference,
        prefs: android.content.SharedPreferences,
        now: Long,
    ) {
        val (level, charging) = batteryState(context) ?: return
        val due = prefs.getInt("battery_level", -1) != level ||
            prefs.getBoolean("battery_charging", false) != charging ||
            now - prefs.getLong("battery_published_at_ms", 0L) > 5 * 60_000L
        if (!due) return
        ref.set(
            mapOf(
                "batteryLevel" to level,
                "batteryCharging" to charging,
                "batteryUpdatedAtMs" to now,
                "batteryUpdatedAt" to FieldValue.serverTimestamp(),
            ),
            SetOptions.mergeFields(
                listOf(
                    "batteryLevel", "batteryCharging",
                    "batteryUpdatedAtMs", "batteryUpdatedAt",
                ),
            ),
        ).addOnSuccessListener {
            prefs.edit()
                .putInt("battery_level", level)
                .putBoolean("battery_charging", charging)
                .putLong("battery_published_at_ms", System.currentTimeMillis())
                .apply()
        }.addOnFailureListener { e ->
            DiagLog.log(
                "device_battery_publish_fail", role = "child",
                code = e.javaClass.simpleName,
            )
        }
    }

    /**
     * Child device: publish the carried-time balance (#256) plus
     * the whole child-home snapshot the parent '아이 화면' renders
     * verbatim (2026-12-28). The parent adopts carried verbatim
     * for the same reward day instead of trusting its own
     * settlement, and the preview shows these exact numbers with
     * the publish time instead of recalculating from parent data.
     * Snapshot first so a just-crossed 06:00 settlement is already
     * reflected. Throttled like battery: on change, or 5 minutes.
     */
    /**
     * Child device: publish the child-home snapshot right now
     * after a 60s charge / lock transition (2026-12-31), instead
     * of waiting for the 15-minute heartbeat publishAndApply --
     * the parent screen lagged the child's real remaining time
     * by up to that interval. Coalesced to one attempt per 50s
     * unless [force] (lock just engaged). The fingerprint inside
     * publishWallet still skips an unchanged snapshot.
     */
    fun publishWalletNow(
        context: Context,
        deviceId: String,
        force: Boolean = false,
    ) {
        if (!FirebaseSync.isConfigured(context)) return
        val ref = deviceRef(context, deviceId) ?: return
        val prefs = context.getSharedPreferences(
            "device_app_policy", Context.MODE_PRIVATE,
        )
        val now = System.currentTimeMillis()
        if (!force &&
            now - prefs.getLong("wallet_now_attempt_at_ms", 0L) < 50_000L
        ) {
            return
        }
        prefs.edit().putLong("wallet_now_attempt_at_ms", now).apply()
        FirebaseSync.ensureAnonymousAuth(context) { uid ->
            if (uid == null) return@ensureAnonymousAuth
            publishWallet(
                context, ref, prefs, System.currentTimeMillis(),
            )
        }
    }

    private fun publishWallet(
        context: Context,
        ref: com.google.firebase.firestore.DocumentReference,
        prefs: android.content.SharedPreferences,
        now: Long,
    ) {
        val profile = ActiveProfileResolver.resolve(context) ?: return
        val snap = UsageMeter.snapshot(context)
        val child = snap.wallet.child(profile.childId) ?: return
        val dayKey = child.dayKey
        val carriedSec = child.carriedRemainingSec.coerceAtLeast(0)
        // The exact numbers the child home hero/cards show.
        val balanceMin = snap.ledger.balanceMinutes(profile.childId)
        val breakdown = snap.wallet.childTimeBreakdown(
            profile.childId, balanceMin,
        )
        val remainingSec = UsageMeter.displayRemainingSec(
            snap, profile.childId, profile.deviceId,
            GuardState.meterRemainderSec(context),
        ).coerceAtLeast(0)
        val usedTodaySec = child.usedTodaySec.coerceAtLeast(0)
        val penaltySec = snap.ledger.penaltySecOn(profile.childId, dayKey)
        val carryConfig = snap.family.child(profile.childId)?.carryoverConfig
        val plannedCarryMin = if (carryConfig != null &&
            carryConfig.enabled &&
            Carryover.conditionMet(
                carryConfig,
                DailySettlement.completedSessions(
                    snap.ledger, profile.childId, dayKey,
                ),
            )
        ) {
            Carryover.plannedCarryMinutes(
                carryConfig,
                CarryoverBuckets(
                    carriedMinutes = breakdown.carriedSec / 60,
                    todayRemainingMinutes =
                        (breakdown.baseSec + breakdown.bonusSec) / 60,
                ),
            )
        } else {
            0
        }
        val todayBonusMin = BonusSources.creditedOnBySource(
            snap.ledger.entries, profile.childId, dayKey,
        )
        // Bonus split for parent penalty planning (2026-12-31).
        val deviceBonusSec = child.childDeviceBonusSec.coerceAtLeast(0)
        val staticBonusSec = child.childWideBonusSec.coerceAtLeast(0)
        val ledgerSec = balanceMin.coerceAtLeast(0) * 60
        val fingerprint = listOf(
            profile.childId, dayKey, carriedSec, remainingSec,
            usedTodaySec, breakdown.baseSec, breakdown.bonusSec,
            deviceBonusSec, staticBonusSec, ledgerSec,
            child.baseGrantedSec,
            penaltySec, plannedCarryMin, todayBonusMin.joinToString(","),
        ).joinToString("|")
        val due = prefs.getString("wallet_fingerprint", null) != fingerprint ||
            now - prefs.getLong("wallet_published_at_ms", 0L) > 5 * 60_000L
        if (!due) return
        // 11: monotonic publish sequence; a late older write can
        // be recognised and dropped by the parent merge.
        val seq = prefs.getLong("wallet_publish_seq", 0L) + 1L
        prefs.edit().putLong("wallet_publish_seq", seq).apply()
        val fields = mapOf<String, Any>(
            "walletChildId" to profile.childId,
            "walletDayKey" to dayKey,
            "walletCarriedSec" to carriedSec,
            "walletUpdatedAtMs" to now,
            "walletUpdatedAt" to FieldValue.serverTimestamp(),
            "childHomeRemainingSec" to remainingSec,
            "childHomeUsedTodaySec" to usedTodaySec,
            "childHomeBaseSec" to breakdown.baseSec,
            "childHomeBaseGrantedSec" to child.baseGrantedSec,
            "childHomeSplitVersion" to 1,
            "childHomeSeq" to seq,
            "childHomeBonusSec" to breakdown.bonusSec,
            "childHomeDeviceBonusSec" to deviceBonusSec,
            "childHomeStaticBonusSec" to staticBonusSec,
            "childHomeLedgerSec" to ledgerSec,
            "childHomePenaltySec" to penaltySec,
            "childHomePlannedCarryMin" to plannedCarryMin,
            "childHomeTodayBonusMin" to todayBonusMin,
            "childHomeUpdatedAtMs" to now,
            "childHomeUpdatedAt" to FieldValue.serverTimestamp(),
        )
        ref.set(fields, SetOptions.mergeFields(fields.keys.toList()))
            .addOnSuccessListener {
                prefs.edit()
                    .putString("wallet_fingerprint", fingerprint)
                    .putLong("wallet_published_at_ms", System.currentTimeMillis())
                    .apply()
            }
            .addOnFailureListener { e ->
                DiagLog.log(
                    "device_wallet_publish_fail", role = "child",
                    code = e.javaClass.simpleName,
                )
            }
    }

    /** (percent, charging) from the sticky battery broadcast. */
    private fun batteryState(context: Context): Pair<Int, Boolean>? {
        val battery = context.registerReceiver(
            null, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        ) ?: return null
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return null
        val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return (level * 100 / scale).coerceIn(0, 100) to charging
    }

    /**
     * Launcher labels for usage packages; package name as fallback.
     * The launcher list is tried first (#252): getApplicationInfo
     * fails package-visibility for some apps (e.g. Morphe YouTube)
     * and the parent then saw the raw package name, while the
     * launcher query already carries the real label.
     */
    private fun usageLabels(
        context: Context,
        packages: Set<String>,
    ): Map<String, String> {
        val pm = context.packageManager
        val launcherLabels = localInstalledApps(context)
            .associate { it.packageName to it.label }
        return packages.associateWith { pkg ->
            launcherLabels[pkg]?.takeIf { it.isNotBlank() && it != pkg }
                ?: try {
                    pm.getApplicationLabel(
                        pm.getApplicationInfo(pkg, 0),
                    ).toString().take(60).ifBlank { pkg }
                } catch (e: Exception) {
                    pkg
                }
        }
    }

    /** Parent: read one device's installed list + allowed policy. */
    fun load(context: Context, deviceId: String, onDone: (LoadResult) -> Unit) {
        if (!FirebaseSync.isConfigured(context)) {
            onDone(LoadResult(false, null, "이 빌드에는 Firebase 설정이 없어요."))
            return
        }
        val ref = deviceRef(context, deviceId)
        if (ref == null) {
            onDone(LoadResult(false, null, "가족 연결이 아직 없어요."))
            return
        }
        // Quota backoff: do not hit the server at all; the cache
        // is the only read that cannot burn quota.
        if (FirebaseSync.quotaBackedOff(context)) {
            ref.get(Source.CACHE)
                .addOnSuccessListener { doc ->
                    if (doc.exists()) {
                        onDone(
                            LoadResult(
                                true, parse(doc.data),
                                "서버 사용량 한도라 기기에 저장된 목록을 보여줘요.",
                            ),
                        )
                    } else {
                        onDone(
                            LoadResult(
                                false, null,
                                "서버 사용량 한도에 걸렸고 저장된 목록도 없어요. " +
                                    "한도가 초기화된 뒤 다시 시도해 주세요.",
                            ),
                        )
                    }
                }
                .addOnFailureListener { e ->
                    onDone(
                        LoadResult(
                            false, null,
                            "불러오지 못했어요: ${e.message}",
                        ),
                    )
                }
            return
        }
        // Server first: a cached empty doc must not mask a list the
        // child just published (2026-12-27 조회 안 됨). Offline
        // falls back to the cache instead of failing outright.
        FirebaseSync.countReads(context, 1, "policy")
        ref.get(Source.SERVER)
            .addOnSuccessListener { doc ->
                if (!doc.exists()) {
                    onDone(
                        LoadResult(
                            true, DeviceAppPolicy(),
                            "아직 이 기기에서 올라온 앱 목록이 없어요.",
                        ),
                    )
                } else {
                    onDone(LoadResult(true, parse(doc.data), ""))
                }
            }
            .addOnFailureListener { e ->
                FirebaseSync.noteQuotaFailure(context, e)
                ref.get(Source.CACHE)
                    .addOnSuccessListener { doc ->
                        if (doc.exists()) {
                            onDone(
                                LoadResult(
                                    true, parse(doc.data),
                                    "오프라인이라 기기에 저장된 목록을 보여줘요.",
                                ),
                            )
                        } else {
                            // An empty cache is not an empty device:
                            // surface the server failure instead of
                            // masking it as "no apps published yet".
                            onDone(
                                LoadResult(
                                    false, null,
                                    "불러오지 못했어요. 네트워크를 확인해 주세요.",
                                ),
                            )
                        }
                    }
                    .addOnFailureListener { e ->
                        onDone(
                            LoadResult(
                                false, null,
                                "불러오지 못했어요: ${e.message}",
                            ),
                        )
                    }
            }
    }

    /**
     * Parent: live device doc (installed list + usage + allowed).
     * The settings screen and home device card use this so a child
     * publish appears without leaving and re-entering the screen.
     */
    fun listen(
        context: Context,
        deviceId: String,
        // onError before onChange so existing trailing-lambda
        // callers still bind to onChange.
        onError: () -> Unit = {},
        onChange: (DeviceAppPolicy) -> Unit,
    ): ListenerRegistration? {
        if (!FirebaseSync.isConfigured(context)) return null
        if (FirebaseSync.quotaBackedOff(context)) return null
        val ref = deviceRef(context, deviceId) ?: return null
        val appContext = context.applicationContext
        return ref.addSnapshotListener { doc, error ->
            if (error != null) {
                FirebaseSync.noteQuotaFailure(appContext, error)
                // A dead listener used to be silent, leaving the
                // parent card empty with no trace (#253).
                DiagLog.log(
                    "device_policy_listen_fail", role = "parent",
                    code = error.code.name,
                )
                // Tell the caller so it can drop the dead
                // registration and re-register (2027-01-02:
                // a dead listener used to stay non-null forever).
                onError()
            } else if (doc != null) {
                FirebaseSync.countReads(appContext, 1, "policy")
                onChange(parse(doc.data))
            }
        }
    }

    /** Parent: save the allowed list for one device. */
    fun saveAllowed(
        context: Context,
        deviceId: String,
        allowedPackages: Set<String>,
        onDone: (Boolean, String) -> Unit,
    ) {
        val ref = deviceRef(context, deviceId)
        if (ref == null || !FirebaseSync.isConfigured(context)) {
            onDone(false, "가족 연결이 아직 없어요.")
            return
        }
        ref.set(
            mapOf(
                "allowedPackages" to allowedPackages.sorted(),
                "appPolicyUpdatedAtMs" to System.currentTimeMillis(),
                "appPolicyUpdatedAt" to FieldValue.serverTimestamp(),
            ),
            SetOptions.merge(),
        )
            .addOnSuccessListener {
                // RTDB hint (v0.10.215): allowed-list changes are
                // events, so the child pulls them at once instead
                // of waiting for its next poll.
                RtdbSignal.publishPolicyEvent(context, "allowed")
                onDone(true, "")
            }
            .addOnFailureListener { e -> onDone(false, "저장하지 못했어요: ${e.message}") }
    }

    /**
     * Parent: flip one device's lock switch (공통옵션 > 기기관리).
     * Off stops lock + time metering on that device; usage
     * records keep accumulating. The child applies it from its
     * device-doc listener (guard service) or its next sync.
     */
    fun saveLockEnabled(
        context: Context,
        deviceId: String,
        enabled: Boolean,
        onDone: (Boolean, String) -> Unit,
    ) {
        val ref = deviceRef(context, deviceId)
        if (ref == null || !FirebaseSync.isConfigured(context)) {
            onDone(false, "가족 연결이 아직 없어요.")
            return
        }
        ref.set(
            mapOf(
                "lockEnabled" to enabled,
                "lockEnabledUpdatedAtMs" to System.currentTimeMillis(),
                "lockEnabledUpdatedAt" to FieldValue.serverTimestamp(),
            ),
            SetOptions.merge(),
        )
            .addOnSuccessListener {
                RtdbSignal.publishPolicyEvent(context, "lock_switch")
                onDone(true, "")
            }
            .addOnFailureListener { e ->
                onDone(false, "저장하지 못했어요: ${e.message}")
            }
    }

    /**
     * Child device: apply the parent's allowed list to local
     * GuardState (2027-01-02 전수점검). This used to live only
     * inside publishAndApply's throttled fallback get, while the
     * realtime device-doc listener applied just the lock switch
     * -- so a newly allowed app (클래스5) kept draining time
     * until the next 15-minute heartbeat, and forever when the
     * quota backoff skipped the get. The listener now calls this
     * on every snapshot; the fallback get keeps calling it too.
     *
     * Same-version self-heal: if pruning dropped an entry when
     * this version first applied (installed list missing it at
     * that moment), the applied timestamp already advanced, so
     * the newer-than check alone would never restore it. When
     * the same version now prunes to a different set than the
     * local one, re-apply. Returns true when local state changed.
     */
    fun applyAllowedPolicy(
        context: Context,
        policy: DeviceAppPolicy,
    ): Boolean {
        if (policy.policyUpdatedAtMs <= 0L) return false
        val appliedAt = GuardState.appPolicyAppliedAtMs(context)
        val pruned = policy.prunedToInstalled().allowedPackages
        val current = GuardState.allowedPackages(context)
        val newer = policy.policyUpdatedAtMs > appliedAt
        val heal = policy.policyUpdatedAtMs == appliedAt &&
            pruned != current
        if (!newer && !heal) return false
        if (pruned != current) {
            GuardState.setAllowedPackages(context, pruned)
        }
        // No per-app expiry list anymore (shared time pool).
        GuardState.setExpiredPackages(context, emptySet())
        GuardState.setAppPolicyAppliedAtMs(
            context, policy.policyUpdatedAtMs,
        )
        return pruned != current
    }

    /**
     * Child device: apply the parent's lock switch when it is
     * newer than the last one applied here. Returns true when the
     * local state changed. Separate from the emergency release:
     * this never touches that flag.
     */
    fun applyLockPolicy(context: Context, policy: DeviceAppPolicy): Boolean {
        val enabled = policy.lockEnabledToApply(
            GuardState.lockEnabledAppliedAtMs(context),
        ) ?: return false
        GuardState.setRemoteLockDisabled(context, !enabled)
        GuardState.setLockEnabledAppliedAtMs(
            context, policy.lockEnabledUpdatedAtMs,
        )
        DiagLog.log(
            if (enabled) "remote_lock_on" else "remote_lock_off",
            role = "child",
        )
        return true
    }

    /**
     * Child device: publish the actual lock state (both switches)
     * so the parent toggle can show whether the flip landed.
     * Separate throttled write like battery: a rules deploy that
     * has not landed yet can only reject this write.
     */
    private fun publishLockApplied(
        context: Context,
        ref: com.google.firebase.firestore.DocumentReference,
        prefs: android.content.SharedPreferences,
        now: Long,
    ) {
        val appliedEnabled = !GuardState.lockDisabled(context)
        val due = !prefs.contains("lock_applied_enabled") ||
            prefs.getBoolean("lock_applied_enabled", true) != appliedEnabled ||
            now - prefs.getLong("lock_applied_published_at_ms", 0L) >
                5 * 60_000L
        if (!due) return
        ref.set(
            mapOf(
                "lockAppliedEnabled" to appliedEnabled,
                "lockAppliedUpdatedAtMs" to now,
                "lockAppliedUpdatedAt" to FieldValue.serverTimestamp(),
            ),
            SetOptions.mergeFields(
                listOf(
                    "lockAppliedEnabled", "lockAppliedUpdatedAtMs",
                    "lockAppliedUpdatedAt",
                ),
            ),
        )
            .addOnSuccessListener {
                prefs.edit()
                    .putBoolean("lock_applied_enabled", appliedEnabled)
                    .putLong(
                        "lock_applied_published_at_ms",
                        System.currentTimeMillis(),
                    )
                    .apply()
            }
            .addOnFailureListener { e ->
                DiagLog.log(
                    "device_lock_applied_publish_fail", role = "child",
                    code = e.javaClass.simpleName,
                )
            }
    }

    private fun childHomeSec(data: Map<String, Any?>, key: String): Int =
        ((data[key] as? Number)?.toInt() ?: 0).coerceIn(0, 604_800)

    @Suppress("UNCHECKED_CAST")
    fun parse(data: Map<String, Any?>?): DeviceAppPolicy {
        if (data == null) return DeviceAppPolicy()
        val rawApps = data["installedApps"] as? List<Map<String, Any?>> ?: emptyList()
        val apps = rawApps.mapNotNull { entry ->
            val pkg = entry["packageName"] as? String ?: return@mapNotNull null
            InstalledApp(
                label = (entry["label"] as? String)?.takeIf { it.isNotBlank() } ?: pkg,
                packageName = pkg,
            )
        }
        val allowed = (data["allowedPackages"] as? List<String>)?.toSet() ?: emptySet()
        val usageDay = data["appUsageDayKey"] as? String ?: ""
        val today = RewardDayKey.of(System.currentTimeMillis())
        val rawUsage = data["appUsageSec"] as? Map<String, Any?> ?: emptyMap()
        val rawLabels = data["appUsageLabels"] as? Map<String, Any?> ?: emptyMap()
        return DeviceAppPolicy(
            installedApps = apps,
            allowedPackages = allowed,
            installedAppsUpdatedAtMs =
                (data["installedAppsUpdatedAtMs"] as? Number)?.toLong() ?: 0L,
            policyUpdatedAtMs =
                (data["appPolicyUpdatedAtMs"] as? Number)?.toLong() ?: 0L,
            appUsageDayKey = usageDay,
            // Yesterday's map must never render as today's usage.
            appUsageSec = if (usageDay == today) {
                rawUsage.mapNotNull { (pkg, sec) ->
                    (sec as? Number)?.toLong()?.takeIf { it > 0L }
                        ?.let { pkg to it }
                }.toMap()
            } else {
                emptyMap()
            },
            appUsageLabels = rawLabels.mapNotNull { (pkg, label) ->
                (label as? String)?.takeIf { it.isNotBlank() }?.let { pkg to it }
            }.toMap(),
            appUsageUpdatedAtMs =
                (data["appUsageUpdatedAtMs"] as? Number)?.toLong() ?: 0L,
            batteryLevel = (data["batteryLevel"] as? Number)?.toInt()
                ?.takeIf { it in 0..100 },
            batteryCharging = data["batteryCharging"] as? Boolean ?: false,
            batteryUpdatedAtMs =
                (data["batteryUpdatedAtMs"] as? Number)?.toLong() ?: 0L,
            installedAppsPublishError =
                (data["installedAppsPublishError"] as? String)?.take(60) ?: "",
            installedAppsPublishErrorAtMs =
                (data["installedAppsPublishErrorAtMs"] as? Number)?.toLong() ?: 0L,
            walletChildId = data["walletChildId"] as? String ?: "",
            walletDayKey = data["walletDayKey"] as? String ?: "",
            walletCarriedSec =
                ((data["walletCarriedSec"] as? Number)?.toInt() ?: 0)
                    .coerceAtLeast(0),
            walletUpdatedAtMs =
                (data["walletUpdatedAtMs"] as? Number)?.toLong() ?: 0L,
            childHomeRemainingSec = childHomeSec(data, "childHomeRemainingSec"),
            childHomeUsedTodaySec = childHomeSec(data, "childHomeUsedTodaySec"),
            childHomeBaseSec = childHomeSec(data, "childHomeBaseSec"),
            childHomeBaseGrantedSec =
                childHomeSec(data, "childHomeBaseGrantedSec"),
            childHomeSplitVersion =
                childHomeSec(data, "childHomeSplitVersion"),
            childHomeSeq =
                (data["childHomeSeq"] as? Number)?.toLong() ?: 0L,
            childHomeBonusSec = childHomeSec(data, "childHomeBonusSec"),
            childHomeDeviceBonusSec =
                childHomeSec(data, "childHomeDeviceBonusSec"),
            childHomeStaticBonusSec =
                childHomeSec(data, "childHomeStaticBonusSec"),
            childHomeLedgerSec = childHomeSec(data, "childHomeLedgerSec"),
            childHomePenaltySec = childHomeSec(data, "childHomePenaltySec"),
            childHomePlannedCarryMin =
                childHomeSec(data, "childHomePlannedCarryMin").coerceAtMost(1440),
            childHomeTodayBonusMin =
                (data["childHomeTodayBonusMin"] as? List<*>)
                    ?.map { ((it as? Number)?.toInt() ?: 0).coerceIn(0, 1440) }
                    ?.take(4) ?: emptyList(),
            childHomeUpdatedAtMs =
                (data["childHomeUpdatedAtMs"] as? Number)?.toLong() ?: 0L,
            // Absent on docs that predate the toggle: lock stays on.
            lockEnabled = data["lockEnabled"] as? Boolean ?: true,
            lockEnabledUpdatedAtMs =
                (data["lockEnabledUpdatedAtMs"] as? Number)?.toLong() ?: 0L,
            lockAppliedEnabled = data["lockAppliedEnabled"] as? Boolean,
            lockAppliedUpdatedAtMs =
                (data["lockAppliedUpdatedAtMs"] as? Number)?.toLong() ?: 0L,
        )
    }
}
