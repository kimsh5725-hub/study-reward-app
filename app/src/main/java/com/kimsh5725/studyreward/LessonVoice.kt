package com.kimsh5725.studyreward

import android.app.Activity
import android.app.Application
import android.content.Context
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 공부하기 레슨 AI 음성 (2026-12-28, 피클 제작 ko-kr-storyteller-9).
 *
 * 레슨 HTML의 speak(text) 대사를 미리 만든 MP3로 재생한다. 키는
 * sha1(정규화한 대사) 앞 12자리이고, manifest에 키가 있을 때만
 * Storage에서 받아 캐시한다. 키 미스·다운로드/재생 실패·오프라인
 * 이면 호출자가 넘긴 기기 TTS 폴백을 그대로 쓴다.
 *
 * 주소는 토큰 없는 공개 읽기 경로를 쓴다. 공개 저장소에 다운로드
 * 토큰을 넣지 않기 위해서이며, Storage 규칙에서
 * dapulgo/lessons/tts/** 읽기만 열려 있어야 동작한다. 규칙이
 * 닫혀 있으면 manifest를 못 받아 전부 기기 TTS로 폴백한다.
 */
internal object LessonVoice {

    private const val BASE_URL =
        "https://firebasestorage.googleapis.com/v0/b/" +
            "dalto-bridge.firebasestorage.app/o/"
    private const val TTS_PREFIX =
        "dapulgo/lessons/tts/ko-kr-storyteller-9"
    private const val MANIFEST_MAX_AGE_MS = 24L * 60 * 60 * 1000
    private const val MANIFEST_MAX_BYTES = 2L * 1024 * 1024
    private const val MP3_MAX_BYTES = 2L * 1024 * 1024

    // JVM 단위 테스트에서 keyFor만 불러도 object 초기화가
    // Looper를 건드리지 않게 지연 초기화한다 (CI #247 실패).
    private val mainHandler by lazy {
        Handler(Looper.getMainLooper())
    }
    private val io = Executors.newFixedThreadPool(3)
    private val manifestLock = Any()
    // 키 단위 락: 프리페치가 도는 동안 다른 대사 speak()가
    // 전역 락 뒤에서 기다리지 않게 한다.
    private val downloadLocks = ConcurrentHashMap<String, Any>()

    @Volatile
    private var lastManifestFailureMs = 0L

    @Volatile
    private var manifest: Manifest? = null

    @Volatile
    private var lifecycleRegistered = false

    // 메인 스레드에서만 만진다. 새 대사·정지마다 올려서 늦게 끝난
    // 다운로드가 지난 대사를 뒤늦게 재생하지 않게 한다.
    private var generation = 0
    private var player: MediaPlayer? = null

    private data class Manifest(
        val keys: Set<String>,
        val lessonKeys: Map<String, List<String>>,
    )

    /** 앞뒤 공백 제거 + 연속 공백 1칸 (피클 manifest 키 규칙). */
    internal fun normalize(text: String): String =
        text.trim().replace(Regex("\\s+"), " ")

    internal fun keyFor(text: String): String {
        val digest = MessageDigest.getInstance("SHA-1")
            .digest(normalize(text).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
            .take(12)
    }

    /**
     * AI 음성으로 대사를 읽는다. 재생할 수 없으면 [fallback]을
     * 메인 스레드에서 부른다 (기기 TTS).
     */
    fun speak(
        activity: MainActivity,
        rawText: String,
        fallback: () -> Unit,
    ) {
        registerLifecycle(activity)
        val key = keyFor(rawText)
        mainHandler.post {
            val gen = ++generation
            releasePlayer()
            activity.stopSpeaking()
            io.execute {
                val file = try {
                    val loaded = ensureManifest(activity)
                    if (loaded == null || key !in loaded.keys) {
                        null
                    } else {
                        cachedOrDownload(activity, key)
                    }
                } catch (e: Exception) {
                    null
                }
                mainHandler.post {
                    if (gen != generation) return@post
                    if (file == null) {
                        fallback()
                    } else {
                        play(file, gen, fallback)
                    }
                }
            }
        }
    }

    /** 레슨을 열 때 그 레슨 대사 MP3를 미리 받아 둔다. */
    fun prefetch(context: Context, lessonId: String) {
        registerLifecycle(context)
        val appContext = context.applicationContext
        io.execute {
            try {
                val loaded = ensureManifest(appContext)
                    ?: return@execute
                // manifest 레슨 ID 표기가 앱 ID(g2s2_u1_l1)와
                // 하이픈 표기 등으로 다를 수 있어 변형을 함께 본다.
                // 못 찾아도 재생 시점에 대사별로 받아 오므로
                // 미리받기만 건너뛴다.
                val hyphen = lessonId.replace('_', '-')
                val keys = loaded.lessonKeys[lessonId]
                    ?: loaded.lessonKeys[hyphen]
                    ?: loaded.lessonKeys.entries.firstOrNull {
                        it.key.replace('-', '_')
                            .contains(lessonId)
                    }?.value
                    ?: return@execute
                for (key in keys) {
                    cachedOrDownload(appContext, key)
                }
            } catch (e: Exception) {
                // 미리받기 실패는 재생 시점 폴백으로 충분하다.
            }
        }
    }

    /** 재생 중인 AI 음성을 멈춘다. 메인 스레드에서 부른다. */
    fun stop() {
        generation++
        releasePlayer()
    }

    private fun play(file: File, gen: Int, fallback: () -> Unit) {
        val mediaPlayer = MediaPlayer()
        player = mediaPlayer
        try {
            mediaPlayer.setDataSource(file.absolutePath)
            mediaPlayer.setOnPreparedListener { prepared ->
                if (gen != generation) {
                    prepared.release()
                    if (player === prepared) player = null
                } else {
                    prepared.start()
                }
            }
            mediaPlayer.setOnCompletionListener { done ->
                done.release()
                if (player === done) player = null
            }
            mediaPlayer.setOnErrorListener { failed, _, _ ->
                failed.release()
                if (player === failed) player = null
                // 깨진 캐시는 지워서 다음 재생 때 다시 받는다.
                file.delete()
                if (gen == generation) fallback()
                true
            }
            mediaPlayer.prepareAsync()
        } catch (e: Exception) {
            mediaPlayer.release()
            if (player === mediaPlayer) player = null
            file.delete()
            if (gen == generation) fallback()
        }
    }

    private fun releasePlayer() {
        val current = player ?: return
        player = null
        try {
            current.stop()
        } catch (e: Exception) {
            // 준비 전이면 stop이 던질 수 있다. release만으로 충분.
        }
        current.release()
    }

    /**
     * 앱이 뒤로 가면 레슨 음성이 다른 앱 위로 새지 않게 멈춘다.
     * MainActivity.onPause의 stopSpeaking은 기기 TTS만 멈추므로,
     * MediaPlayer 쪽은 여기서 따로 건다.
     */
    private fun registerLifecycle(context: Context) {
        if (lifecycleRegistered) return
        synchronized(this) {
            if (lifecycleRegistered) return
            lifecycleRegistered = true
            val app = context.applicationContext as? Application
                ?: return
            app.registerActivityLifecycleCallbacks(
                object : Application.ActivityLifecycleCallbacks {
                    override fun onActivityPaused(activity: Activity) {
                        if (activity is MainActivity) {
                            mainHandler.post { stop() }
                        }
                    }

                    override fun onActivityCreated(
                        activity: Activity,
                        savedInstanceState: Bundle?,
                    ) = Unit

                    override fun onActivityStarted(
                        activity: Activity,
                    ) = Unit

                    override fun onActivityResumed(
                        activity: Activity,
                    ) = Unit

                    override fun onActivityStopped(
                        activity: Activity,
                    ) = Unit

                    override fun onActivitySaveInstanceState(
                        activity: Activity,
                        outState: Bundle,
                    ) = Unit

                    override fun onActivityDestroyed(
                        activity: Activity,
                    ) = Unit
                },
            )
        }
    }

    private fun voiceDir(context: Context): File =
        File(context.filesDir, "lesson_tts").apply { mkdirs() }

    private fun objectUrl(path: String): String =
        BASE_URL + URLEncoder.encode(path, "UTF-8") + "?alt=media"

    /**
     * manifest를 메모리 → 파일 캐시 → 네트워크 순으로 확보한다.
     * 파일 캐시가 하루 넘게 오래됐으면 새로 받되, 실패하면
     * 오래된 캐시라도 쓴다. IO 스레드에서만 부른다.
     */
    private fun ensureManifest(context: Context): Manifest? {
        manifest?.let { return it }
        synchronized(manifestLock) {
            manifest?.let { return it }
            val cacheFile = File(voiceDir(context), "manifest.json")
            val cacheAge = System.currentTimeMillis() -
                cacheFile.lastModified()
            val cacheFresh = cacheFile.isFile &&
                cacheFile.length() > 0 &&
                cacheAge in 0 until MANIFEST_MAX_AGE_MS
            val recentlyFailed = System.currentTimeMillis() -
                lastManifestFailureMs < 60_000
            if (!cacheFresh && !recentlyFailed) {
                download(
                    objectUrl("$TTS_PREFIX/manifest.json"),
                    cacheFile,
                    MANIFEST_MAX_BYTES,
                )
            }
            val parsed = if (cacheFile.isFile) {
                try {
                    parseManifest(cacheFile.readText())
                } catch (e: Exception) {
                    null
                }
            } else {
                null
            }
            if (parsed != null) {
                manifest = parsed
            } else {
                // 오프라인에서 대사마다 manifest를 다시 기다리지
                // 않게 실패를 잠깐 기억한다.
                lastManifestFailureMs = System.currentTimeMillis()
            }
            return parsed
        }
    }

    private fun parseManifest(json: String): Manifest? {
        val root = JSONObject(json)
        val entries = root.optJSONObject("entries") ?: return null
        val keys = mutableSetOf<String>()
        val entryNames = entries.keys()
        while (entryNames.hasNext()) {
            keys += entryNames.next()
        }
        if (keys.isEmpty()) return null
        val lessonKeys = mutableMapOf<String, List<String>>()
        val lessons = root.optJSONObject("lessons")
        if (lessons != null) {
            val lessonNames = lessons.keys()
            while (lessonNames.hasNext()) {
                val lessonId = lessonNames.next()
                val array = lessons.optJSONArray(lessonId)
                    ?: continue
                val list = mutableListOf<String>()
                for (i in 0 until array.length()) {
                    val key = array.optString(i)
                    if (key in keys) list += key
                }
                if (list.isNotEmpty()) lessonKeys[lessonId] = list
            }
        }
        return Manifest(keys, lessonKeys)
    }

    private fun cachedOrDownload(
        context: Context,
        key: String,
    ): File? {
        // 키는 sha1 앞자리라 파일명으로 안전하지만, manifest가
        // 오염됐을 때 경로 탈출이 안 되게 형식을 한 번 더 본다.
        if (!key.matches(Regex("[0-9a-f]{12}"))) return null
        // 미리받기와 재생 다운로드가 같은 .part를 겹쳐 쓰지 않게
        // 키 단위로만 직렬화한다 (다른 키는 병렬 다운로드).
        val lock = downloadLocks.computeIfAbsent(key) { Any() }
        synchronized(lock) {
            val file = File(voiceDir(context), "$key.mp3")
            if (file.isFile && file.length() > 0) return file
            val ok = download(
                objectUrl("$TTS_PREFIX/$key.mp3"),
                file,
                MP3_MAX_BYTES,
            )
            return if (ok && file.isFile && file.length() > 0) {
                file
            } else {
                null
            }
        }
    }

    /** .part로 받아 rename한다. 실패하면 부분 파일을 지운다. */
    private fun download(
        url: String,
        dest: File,
        maxBytes: Long,
    ): Boolean {
        val part = File(dest.parentFile, dest.name + ".part")
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection()
                as HttpURLConnection
            connection.connectTimeout = 5_000
            connection.readTimeout = 10_000
            if (connection.responseCode !=
                HttpURLConnection.HTTP_OK
            ) {
                false
            } else {
                var total = 0L
                connection.inputStream.use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > maxBytes) {
                                throw IllegalStateException(
                                    "too large",
                                )
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
                if (total == 0L) {
                    false
                } else {
                    if (dest.exists()) dest.delete()
                    part.renameTo(dest)
                }
            }
        } catch (e: Exception) {
            false
        } finally {
            part.delete()
            connection?.disconnect()
        }
    }
}
