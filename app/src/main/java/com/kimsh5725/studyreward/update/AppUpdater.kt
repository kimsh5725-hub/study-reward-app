package com.kimsh5725.studyreward.update

import android.app.Activity
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app auto-update against GitHub Releases of the public
 * kimsh5725-hub/study-reward-app repository (see docs/RELEASE.md).
 *
 * Flow: check `releases/latest`, compare the tag's versionCode with the
 * installed one, download the `.apk` asset with DownloadManager, then hand
 * the downloaded file to the system installer. Android still asks the user
 * to confirm the install and to allow installs from this app once; the APK
 * must be signed with the same key as the installed build.
 */
object AppUpdater {

    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/kimsh5725-hub/study-reward-app/releases/latest"
    private const val APK_MIME = "application/vnd.android.package-archive"

    /** Active DownloadManager receiver; registered on the app context so
     * a finishing Activity is not retained (#16 P2-16). */
    private var pendingReceiver: BroadcastReceiver? = null
    private var pendingReceiverContext: Context? = null

    /** Call from Activity.onDestroy: drop the receiver and its Activity refs. */
    fun cancelPendingReceiver() {
        val receiver = pendingReceiver ?: return
        pendingReceiver = null
        val context = pendingReceiverContext
        pendingReceiverContext = null
        if (context != null) {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: IllegalArgumentException) {
                // Already unregistered.
            }
        }
    }

    data class UpdateInfo(
        val version: ReleaseVersion,
        val downloadUrl: String,
        val assetName: String,
        val sizeBytes: Long,
    )

    sealed interface CheckResult {
        data class Available(val info: UpdateInfo) : CheckResult
        data object UpToDate : CheckResult
        data class Failed(val message: String) : CheckResult
    }

    fun currentVersionCode(context: Context): Int {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            info.versionCode
        }
    }

    fun currentVersionName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    /** Runs the network check on a background thread; callback on the UI thread. */
    fun check(activity: Activity, callback: (CheckResult) -> Unit) {
        val currentCode = currentVersionCode(activity)
        Thread {
            val result = try {
                fetchLatest(currentCode)
            } catch (e: Exception) {
                CheckResult.Failed(e.message ?: e.javaClass.simpleName)
            }
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    // Restart recovery (Gemini review 2026-12-27): if
                    // this version is already downloading, onDestroy
                    // dropped the install receiver, so re-arm it here
                    // or the finished download never opens the
                    // installer. MainActivity only suppresses the
                    // duplicate dialog in that state.
                    if (result is CheckResult.Available) {
                        ensureWatching(activity, result.info) { message ->
                            Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                        }
                    }
                    callback(result)
                }
            }
        }.start()
    }

    private fun fetchLatest(currentCode: Int): CheckResult {
        val connection = URL(LATEST_RELEASE_URL).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "study-reward-app-updater")
        try {
            if (connection.responseCode == HttpURLConnection.HTTP_NOT_FOUND) {
                return CheckResult.Failed("아직 배포된 릴리즈가 없어요.")
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                return CheckResult.Failed("업데이트 확인 실패 (HTTP ${connection.responseCode})")
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val release = JSONObject(body)
            val version = ReleaseVersion.parseTag(release.optString("tag_name"))
                ?: return CheckResult.Failed("릴리즈 태그 형식이 달라요: ${release.optString("tag_name")}")
            if (!version.isNewerThan(currentCode)) return CheckResult.UpToDate

            val assets = release.optJSONArray("assets")
                ?: return CheckResult.Failed("릴리즈에 첨부 파일이 없어요.")
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    return CheckResult.Available(
                        UpdateInfo(
                            version = version,
                            downloadUrl = asset.optString("browser_download_url"),
                            assetName = name,
                            sizeBytes = asset.optLong("size"),
                        ),
                    )
                }
            }
            return CheckResult.Failed("릴리즈에 APK 파일이 없어요.")
        } finally {
            connection.disconnect()
        }
    }

    // ---- duplicate-download guard (2026-12-27 user report) ----
    // The update check runs on every launch, so while a large APK
    // was still downloading the dialog kept reappearing and each tap
    // enqueued another copy (and cancelPendingReceiver dropped the
    // earlier receiver, so its install screen never opened). The
    // in-flight download id + versionCode are now remembered:
    // same version already downloading -> keep waiting on it;
    // already downloaded -> go straight to the installer;
    // failed/stale -> clean up and download fresh.
    private const val PREFS = "app_updater"
    private const val KEY_DOWNLOAD_ID = "download_id"
    private const val KEY_VERSION_CODE = "version_code"

    private fun storedDownload(context: Context, info: UpdateInfo): Long? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_VERSION_CODE, -1) != info.version.versionCode) return null
        val id = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
        return if (id >= 0L) id else null
    }

    /** DownloadManager status for [id], or null when it has no record. */
    private fun downloadStatus(downloadManager: DownloadManager, id: Long): Int? {
        downloadManager.query(DownloadManager.Query().setFilterById(id))?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            val idx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
            return if (idx >= 0) cursor.getInt(idx) else null
        }
        return null
    }

    /** True while this exact version is already downloading. */
    fun isDownloadInProgress(context: Context, info: UpdateInfo): Boolean {
        val id = storedDownload(context, info) ?: return false
        val downloadManager =
            context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        return when (downloadStatus(downloadManager, id)) {
            DownloadManager.STATUS_PENDING,
            DownloadManager.STATUS_RUNNING,
            DownloadManager.STATUS_PAUSED -> true
            else -> false
        }
    }

    /**
     * Re-arm the install wait for an in-flight download of [info]
     * (app restart during download). Returns true when a download
     * of this version is in progress and now watched. A download
     * that completed in the gap before re-registering opens the
     * installer immediately instead of waiting for a broadcast
     * that already fired.
     */
    fun ensureWatching(activity: Activity, info: UpdateInfo, onError: (String) -> Unit): Boolean {
        val id = storedDownload(activity, info) ?: return false
        val downloadManager =
            activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        when (downloadStatus(downloadManager, id)) {
            DownloadManager.STATUS_PENDING,
            DownloadManager.STATUS_RUNNING,
            DownloadManager.STATUS_PAUSED -> Unit
            else -> return false
        }
        watchDownload(activity, downloadManager, id, onError)
        if (downloadStatus(downloadManager, id) == DownloadManager.STATUS_SUCCESSFUL) {
            cancelPendingReceiver()
            val uri = downloadManager.getUriForDownloadedFile(id)
            if (uri != null) {
                openInstaller(activity, uri, onError)
            } else {
                onError("다운로드가 끝나지 않았어요. 알림창에서 상태를 확인해 주세요.")
            }
        }
        return true
    }

    private fun openInstaller(context: Context, uri: Uri, onError: (String) -> Unit) {
        val install = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(install)
        } catch (e: Exception) {
            onError("설치 화면을 열지 못했어요: ${e.message}")
        }
    }

    /** Wait for [downloadId] to finish, then open the installer. */
    private fun watchDownload(
        activity: Activity,
        downloadManager: DownloadManager,
        downloadId: Long,
        onError: (String) -> Unit,
    ) {
        // Replace any earlier download's receiver (one install at a time).
        cancelPendingReceiver()
        val appContext = activity.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val finishedId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                if (finishedId != downloadId) return
                try {
                    context.unregisterReceiver(this)
                } catch (_: IllegalArgumentException) {
                    // Already unregistered.
                }
                if (pendingReceiver === this) {
                    pendingReceiver = null
                    pendingReceiverContext = null
                }
                val uri = downloadManager.getUriForDownloadedFile(downloadId)
                if (uri == null) {
                    onError("다운로드가 끝나지 않았어요. 알림창에서 상태를 확인해 주세요.")
                    return
                }
                openInstaller(context, uri, onError)
            }
        }
        pendingReceiver = receiver
        pendingReceiverContext = appContext
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appContext.registerReceiver(receiver, filter)
        }
    }

    /**
     * Downloads the APK with DownloadManager and opens the system installer
     * when the download completes. [onError] runs on the UI thread.
     * Re-tapping while the same version downloads (or after it finished)
     * never enqueues a second copy.
     */
    fun downloadAndInstall(activity: Activity, info: UpdateInfo, onError: (String) -> Unit) {
        val downloadManager =
            activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

        val existingId = storedDownload(activity, info)
        if (existingId != null) {
            when (downloadStatus(downloadManager, existingId)) {
                DownloadManager.STATUS_PENDING,
                DownloadManager.STATUS_RUNNING,
                DownloadManager.STATUS_PAUSED -> {
                    // Already on its way: just re-arm the install wait.
                    watchDownload(activity, downloadManager, existingId, onError)
                    onError("이미 업데이트를 다운로드하고 있어요. 끝나면 설치 화면이 열려요.")
                    return
                }
                DownloadManager.STATUS_SUCCESSFUL -> {
                    val uri = downloadManager.getUriForDownloadedFile(existingId)
                    if (uri != null) {
                        openInstaller(activity, uri, onError)
                        return
                    }
                }
            }
            // Failed or vanished record: drop it before a fresh try.
            try {
                downloadManager.remove(existingId)
            } catch (_: Exception) {
                // Nothing to remove.
            }
        }

        // A leftover partial/old APK at the destination would make
        // DownloadManager save a "(1)" copy instead of replacing it.
        val downloadsDir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        downloadsDir?.listFiles()
            ?.filter { it.name.endsWith(".apk", ignoreCase = true) }
            ?.forEach { it.delete() }

        val request = DownloadManager.Request(Uri.parse(info.downloadUrl))
            .setTitle("다풀고 ${info.version.versionName} 업데이트")
            .setMimeType(APK_MIME)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(
                activity,
                Environment.DIRECTORY_DOWNLOADS,
                info.assetName,
            )
        val downloadId = try {
            downloadManager.enqueue(request)
        } catch (e: Exception) {
            onError("다운로드를 시작하지 못했어요: ${e.message}")
            return
        }
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_DOWNLOAD_ID, downloadId)
            .putInt(KEY_VERSION_CODE, info.version.versionCode)
            .apply()
        watchDownload(activity, downloadManager, downloadId, onError)
    }
}