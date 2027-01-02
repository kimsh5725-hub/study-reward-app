package com.kimsh5725.studyreward.update

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * In-app auto-update against GitHub Releases of the public
 * kimsh5725-hub/study-reward-app repository (see docs/RELEASE.md).
 *
 * Flow: check `releases/latest`, compare the tag's versionCode with the
 * installed one, download the `.apk` asset inside the app (the
 * 달토끼 Updater way, 2026-12-28 user choice), then hand the file to
 * the system installer through a FileProvider uri. DownloadManager
 * is no longer used, so no system "다운로드 완료" notification is
 * left in the status bar; progress shows in an in-app dialog.
 * Before installing, the downloaded APK is verified: size and
 * SHA-256 against the release asset metadata when present, package
 * name and versionCode against the release tag, and the signing
 * certificate against the installed build. Android still asks the
 * user to confirm the install and to allow installs from this app
 * once.
 */
object AppUpdater {

    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/kimsh5725-hub/study-reward-app/releases/latest"
    private const val APK_MIME = "application/vnd.android.package-archive"

    /** Progress dialog of the running download, if its Activity lives. */
    private var progressDialog: AlertDialog? = null
    private var progressBar: ProgressBar? = null
    private var progressText: TextView? = null

    /** versionCode currently downloading in-app, -1 when idle. */
    @Volatile
    private var downloadingVersionCode: Int = -1

    /**
     * Call from Activity.onDestroy: drop the progress dialog and its
     * Activity refs. The download itself keeps running on its thread
     * and opens the installer from the app context when it finishes.
     */
    fun cancelPendingReceiver() {
        dismissProgress()
    }

    private fun dismissProgress() {
        val dialog = progressDialog
        progressDialog = null
        progressBar = null
        progressText = null
        if (dialog != null) {
            try {
                dialog.dismiss()
            } catch (_: IllegalArgumentException) {
                // Activity already gone.
            }
        }
    }

    data class UpdateInfo(
        val version: ReleaseVersion,
        val downloadUrl: String,
        val assetName: String,
        val sizeBytes: Long,
        /** Lowercase hex SHA-256 from the asset `digest`, if served. */
        val sha256: String? = null,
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
                    // GitHub serves "digest": "sha256:<hex>" on
                    // release assets; older responses omit it.
                    val digest = asset.optString("digest")
                        .removePrefix("sha256:")
                        .lowercase()
                        .takeIf { it.length == 64 }
                    return CheckResult.Available(
                        UpdateInfo(
                            version = version,
                            downloadUrl = asset.optString("browser_download_url"),
                            assetName = name,
                            sizeBytes = asset.optLong("size"),
                            sha256 = digest,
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
    // was still downloading the dialog kept reappearing and each
    // tap enqueued another copy. The in-flight versionCode is
    // remembered in memory, and a finished download stays in
    // cacheDir/updates with its versionCode in prefs: same version
    // already downloading -> keep waiting on it; already downloaded
    // -> verify and go straight to the installer; anything else ->
    // download fresh.
    private const val PREFS = "app_updater"
    private const val KEY_VERSION_CODE = "version_code"

    private fun updateDir(context: Context): File =
        File(context.cacheDir, "updates").apply { mkdirs() }

    private fun apkFile(context: Context, info: UpdateInfo): File =
        File(updateDir(context), info.assetName)

    /** True while this exact version is already downloading. */
    fun isDownloadInProgress(context: Context, info: UpdateInfo): Boolean =
        downloadingVersionCode == info.version.versionCode

    private const val KEY_ANNOUNCED_VERSION_CODE = "announced_version_code"
    private const val KEY_INSTALLING_VERSION_CODE = "installing_version_code"
    private const val KEY_INSTALLER_OPENED_AT_MS = "installer_opened_at_ms"
    private const val KEY_DOWNLOAD_STARTED_AT_MS = "download_started_at_ms"
    private const val INSTALL_COOLDOWN_MS = 30 * 60 * 1000L

    /**
     * True when this version needs no new popup: it is downloading
     * now, or its APK already finished downloading and the
     * installer is (or was just) open. The downloaded check reads
     * prefs + file, so it survives process recreation during
     * install, unlike the in-memory downloading flag which is
     * cleared before the installer opens (2026-12-31 report).
     *
     * A manual check is never "handled" by the downloaded-file or
     * installer-cooldown records: cancelling the installer left
     * both behind, so the manual tap only toasted "already
     * downloading" forever and never reopened the installer
     * (2027-01-02 report). Manual taps fall through to
     * [downloadAndInstall], which re-verifies the downloaded APK
     * and opens the installer again; only a download actually in
     * flight suppresses a manual tap.
     */
    fun isUpdateHandled(
        context: Context,
        info: UpdateInfo,
        manual: Boolean = false,
    ): Boolean {
        if (isDownloadInProgress(context, info)) return true
        if (manual) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // An install is in flight (installer opened recently for a
        // newer build): do not re-announce even a still-newer
        // version until it settles (2026-12-31 Gemini point).
        val installing = prefs.getInt(KEY_INSTALLING_VERSION_CODE, -1)
        val openedAt = prefs.getLong(KEY_INSTALLER_OPENED_AT_MS, 0L)
        if (installing > currentVersionCode(context) &&
            System.currentTimeMillis() - openedAt in 0 until INSTALL_COOLDOWN_MS
        ) return true
        return prefs.getInt(KEY_VERSION_CODE, -1) == info.version.versionCode &&
            apkFile(context, info).isFile
    }


    /** Auto-check popup already shown for this version. */
    fun wasAnnounced(context: Context, info: UpdateInfo): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_ANNOUNCED_VERSION_CODE, -1) == info.version.versionCode

    fun markAnnounced(context: Context, info: UpdateInfo) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_ANNOUNCED_VERSION_CODE, info.version.versionCode)
            .apply()
    }

    /**
     * Kept for the launch-time check: an in-app download thread
     * opens the installer itself when it finishes, so there is no
     * receiver to re-arm. Returns true when a download of this
     * version is already in progress.
     */
    fun ensureWatching(activity: Activity, info: UpdateInfo, onError: (String) -> Unit): Boolean =
        isDownloadInProgress(activity, info)

    private fun openInstaller(context: Context, file: File, versionCode: Int, onError: (String) -> Unit) {
        val uri: Uri = try {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
        } catch (e: Exception) {
            onError("설치 파일을 열지 못했어요: ${e.message}")
            return
        }
        val install = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_INSTALLING_VERSION_CODE, versionCode)
            .putLong(KEY_INSTALLER_OPENED_AT_MS, System.currentTimeMillis())
            .apply()
        try {
            context.startActivity(install)
        } catch (e: Exception) {
            onError("설치 화면을 열지 못했어요: ${e.message}")
        }
    }

    /**
     * Downloads the APK inside the app with a progress dialog, then
     * verifies it and opens the system installer. [onError] runs on
     * the UI thread. Re-tapping while the same version downloads
     * (or after it finished) never starts a second copy.
     */
    fun downloadAndInstall(activity: Activity, info: UpdateInfo, onError: (String) -> Unit) {
        if (isDownloadInProgress(activity, info)) {
            onError("이미 업데이트를 다운로드하고 있어요. 끝나면 설치 화면이 열려요.")
            return
        }
        val file = apkFile(activity, info)
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (file.isFile &&
            prefs.getInt(KEY_VERSION_CODE, -1) == info.version.versionCode
        ) {
            // Already downloaded (e.g. install was dismissed):
            // verify again, then straight to the installer.
            Thread {
                val problem = verifyApk(activity, file, info)
                activity.runOnUiThread {
                    if (problem == null) {
                        openInstaller(activity, file, info.version.versionCode, onError)
                    } else {
                        file.delete()
                        prefs.edit().remove(KEY_VERSION_CODE).apply()
                        onError(problem)
                    }
                }
            }.start()
            return
        }

        downloadingVersionCode = info.version.versionCode
        markAnnounced(activity, info)
        prefs.edit()
            .putLong(KEY_DOWNLOAD_STARTED_AT_MS, System.currentTimeMillis())
            .apply()
        showProgress(activity, info)
        val appContext = activity.applicationContext
        Thread {
            val part = File(updateDir(appContext), info.assetName + ".part")
            val problem = try {
                downloadTo(part, info) { percent ->
                    activity.runOnUiThread { updateProgress(percent) }
                }
                if (file.exists()) file.delete()
                if (!part.renameTo(file)) {
                    part.copyTo(file, overwrite = true)
                    part.delete()
                }
                verifyApk(appContext, file, info)
            } catch (e: Exception) {
                "다운로드에 실패했어요: ${e.message ?: e.javaClass.simpleName}"
            }
            downloadingVersionCode = -1
            activity.runOnUiThread {
                dismissProgress()
                if (problem == null) {
                    prefs.edit()
                        .putInt(KEY_VERSION_CODE, info.version.versionCode)
                        .apply()
                    openInstaller(appContext, file, info.version.versionCode, onError)
                } else {
                    part.delete()
                    file.delete()
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        onError(problem)
                    } else {
                        Toast.makeText(appContext, problem, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }.start()
    }

    private fun showProgress(activity: Activity, info: UpdateInfo) {
        dismissProgress()
        val bar = ProgressBar(
            activity, null, android.R.attr.progressBarStyleHorizontal,
        ).apply {
            max = 100
            progress = 0
        }
        val label = TextView(activity).apply {
            text = "0%"
        }
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(bar)
            addView(label)
        }
        progressBar = bar
        progressText = label
        progressDialog = AlertDialog.Builder(activity)
            .setTitle("다풀고 ${info.version.versionName} 업데이트 다운로드 중")
            .setView(layout)
            .setCancelable(false)
            .show()
    }

    private fun updateProgress(percent: Int) {
        progressBar?.progress = percent
        progressText?.text = "$percent%"
    }

    /** Streams [info] into [part], reporting whole-percent progress. */
    private fun downloadTo(
        part: File,
        info: UpdateInfo,
        onPercent: (Int) -> Unit,
    ) {
        val connection =
            URL(info.downloadUrl).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "study-reward-app-updater")
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("HTTP ${connection.responseCode}")
            }
            val total = if (info.sizeBytes > 0) {
                info.sizeBytes
            } else {
                connection.contentLengthLong
            }
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) {
                            val percent = (done * 100 / total).toInt()
                                .coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onPercent(percent)
                            }
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Null when [file] is the expected update: size and SHA-256
     * against the release metadata (when served), package name and
     * versionCode against the tag, and the signing certificate
     * against the installed build (the 달토끼 Updater checks).
     */
    private fun verifyApk(context: Context, file: File, info: UpdateInfo): String? {
        if (!file.isFile || file.length() == 0L) {
            return "다운로드한 파일이 없어요. 다시 시도해 주세요."
        }
        if (info.sizeBytes > 0 && file.length() != info.sizeBytes) {
            return "다운로드가 중간에 끊겼어요. 다시 시도해 주세요."
        }
        if (info.sha256 != null && sha256Hex(file) != info.sha256) {
            return "다운로드한 파일이 손상됐어요. 다시 시도해 주세요."
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val archive = context.packageManager.getPackageArchiveInfo(file.path, flags)
            ?: return "다운로드한 파일을 읽을 수 없어요. 다시 시도해 주세요."
        if (archive.packageName != context.packageName) {
            return "다른 앱의 파일이라 설치를 중단했어요."
        }
        val archiveCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archive.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            archive.versionCode
        }
        if (archiveCode != info.version.versionCode) {
            return "릴리즈 버전과 파일이 달라 설치를 중단했어요."
        }
        val installed = context.packageManager
            .getPackageInfo(context.packageName, flags)
        val archiveCert = firstCertSha256(archive)
        val installedCert = firstCertSha256(installed)
        if (archiveCert == null || installedCert == null ||
            archiveCert != installedCert
        ) {
            return "서명이 지금 앱과 달라 설치를 중단했어요."
        }
        return null
    }

    private fun firstCertSha256(
        info: android.content.pm.PackageInfo,
    ): String? {
        val certBytes: ByteArray? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
        return certBytes?.let {
            MessageDigest.getInstance("SHA-256").digest(it)
                .joinToString("") { byte -> "%02x".format(byte) }
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest()
            .joinToString("") { byte -> "%02x".format(byte) }
    }
}
