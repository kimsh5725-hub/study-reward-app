package com.kimsh5725.studyreward.sync

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.kimsh5725.studyreward.domain.DeviceAppPolicy
import com.kimsh5725.studyreward.domain.InstalledApp
import com.kimsh5725.studyreward.guard.GuardState

/**
 * Per-device allowed-app policy sync (user direction 2026-12-24:
 * 공통 설정 → 기기 관리 → 기기별 설정, because installed apps differ
 * per device).
 *
 * Storage: families/{familyId}/devices/{deviceId}
 *   installedApps          [{label, packageName}]  (child publishes)
 *   installedAppsUpdatedAtMs
 *   allowedPackages        [packageName]           (parent writes)
 *   appPolicyUpdatedAtMs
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

    /** Launcher apps on this device (no broad package-query permission). */
    fun localInstalledApps(context: Context): List<InstalledApp> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val resolved = try {
            context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        } catch (e: Exception) {
            emptyList()
        }
        return DeviceAppPolicy.normalizeInstalled(
            resolved.map {
                InstalledApp(
                    label = it.loadLabel(context.packageManager).toString(),
                    packageName = it.activityInfo.packageName,
                )
            },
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
    fun publishAndApply(context: Context, deviceId: String) {
        if (!FirebaseSync.isConfigured(context)) return
        val ref = deviceRef(context, deviceId) ?: return
        FirebaseSync.ensureAnonymousAuth(context) { uid ->
            if (uid == null) return@ensureAnonymousAuth
            val apps = localInstalledApps(context)
            // Throttle the write: only when the list changed or
            // 30 minutes passed. The policy read below still runs,
            // so a parent change applies on the next child-home visit.
            val prefs = context.getSharedPreferences("device_app_policy", Context.MODE_PRIVATE)
            val fingerprint = apps.joinToString(",") { it.packageName }.hashCode()
            val lastAt = prefs.getLong("published_at_ms", 0L)
            val changed = prefs.getInt("published_fingerprint", 0) != fingerprint
            if (changed || System.currentTimeMillis() - lastAt > 30 * 60_000L) {
                ref.set(
                    mapOf(
                        "installedApps" to apps.map {
                            mapOf("label" to it.label, "packageName" to it.packageName)
                        },
                        "installedAppsUpdatedAtMs" to System.currentTimeMillis(),
                        "installedAppsUpdatedAt" to FieldValue.serverTimestamp(),
                    ),
                    SetOptions.merge(),
                ).addOnSuccessListener {
                    // Record the throttle only after the write lands (#8
                    // P1-4): a failed upload used to block retries for
                    // 30 minutes. Failure simply retries next visit.
                    prefs.edit()
                        .putInt("published_fingerprint", fingerprint)
                        .putLong("published_at_ms", System.currentTimeMillis())
                        .apply()
                }
            }
            ref.get()
                .addOnSuccessListener { doc ->
                    if (!doc.exists()) return@addOnSuccessListener
                    val policy = parse(doc.data)
                    val appliedAt = GuardState.appPolicyAppliedAtMs(context)
                    if (policy.policyUpdatedAtMs > appliedAt) {
                        GuardState.setAllowedPackages(
                            context,
                            policy.prunedToInstalled().allowedPackages,
                        )
                        // No per-app expiry list anymore (shared time pool).
                        GuardState.setExpiredPackages(context, emptySet())
                        GuardState.setAppPolicyAppliedAtMs(
                            context, policy.policyUpdatedAtMs,
                        )
                    }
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
        ref.get()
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
                onDone(LoadResult(false, null, "불러오지 못했어요: ${e.message}"))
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
            .addOnSuccessListener { onDone(true, "") }
            .addOnFailureListener { e -> onDone(false, "저장하지 못했어요: ${e.message}") }
    }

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
        return DeviceAppPolicy(
            installedApps = apps,
            allowedPackages = allowed,
            installedAppsUpdatedAtMs =
                (data["installedAppsUpdatedAtMs"] as? Number)?.toLong() ?: 0L,
            policyUpdatedAtMs =
                (data["appPolicyUpdatedAtMs"] as? Number)?.toLong() ?: 0L,
        )
    }
}
