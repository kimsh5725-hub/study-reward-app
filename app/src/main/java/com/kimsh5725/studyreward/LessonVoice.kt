package com.kimsh5725.studyreward

import android.app.Activity
import android.app.Application
import android.content.Context
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.kimsh5725.studyreward.diag.DiagLog
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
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
 * dapulgo/lessons/tts/ 아래 읽기만 열려 있어야 동작한다. 규칙이
 * 닫혀 있으면 manifest를 못 받아 전부 기기 TTS로 폴백한다.
 * 2026-12-29 확인: 공개 manifest·MP3 URL이 실제로 403
 * (Permission denied)이라 전부 폴백 중이었다. 규칙에서
 * dapulgo/lessons/tts/ 아래 읽기를 열어야 재생되며, 실패는
 * 이제 DiagLog lesson_voice_fail 로 남긴다.
 */
internal object LessonVoice {

    private const val BASE_URL =
        "https://firebasestorage.googleapis.com/v0/b/" +
            "dalto-bridge.firebasestorage.app/o/"
    /** voice별 prefix·manifest·캐시 분리 (2026-12-30 영어). */
    enum class Voice(val id: String) {
        KO("ko-kr-storyteller-9"),
        EN("en-us-aoede"),
    }

    /** 한글이 있으면 한국어, 없으면 영어 음성. */
    fun voiceForText(text: String): Voice =
        if (text.any { it in '가'..'힣' || it in 'ㄱ'..'ㆎ' }) {
            Voice.KO
        } else {
            Voice.EN
        }

    private fun ttsPrefix(voice: Voice): String =
        "dapulgo/lessons/tts/${voice.id}"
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

    private val lastManifestFailureMs =
        ConcurrentHashMap<Voice, Long>()

    // Key-miss manifest refresh throttle (per voice).
    private val lastKeyMissRefreshMs =
        ConcurrentHashMap<Voice, Long>()

    private val manifests =
        ConcurrentHashMap<Voice, LessonVoiceManifest.Manifest>()

    @Volatile
    private var lifecycleRegistered = false

    // 같은 실패 코드의 DiagLog 반복을 60초에 한 번으로 줄인다.
    private val failLogLock = Any()
    private var lastFailLogCode: String? = null
    private var lastFailLogMs = 0L

    // 메인 스레드에서만 만진다. 새 대사·정지마다 올려서 늦게 끝난
    // 다운로드가 지난 대사를 뒤늦게 재생하지 않게 한다.
    private var generation = 0
    private var player: MediaPlayer? = null

    internal fun normalize(text: String): String =
        LessonVoiceKey.normalize(text)

    internal fun keyFor(text: String): String =
        LessonVoiceKey.keyFor(text)

    /**
     * AI 음성으로 대사를 읽는다. 재생할 수 없으면 [fallback]을
     * 메인 스레드에서 부른다 (기기 TTS).
     */
    fun speak(
        activity: MainActivity,
        rawText: String,
        voice: Voice = Voice.KO,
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
                    var loaded = ensureManifest(activity, voice)
                    if (loaded != null && key !in loaded.keys) {
                        // New lines may have been published since the
                        // cached manifest: refresh once (throttled)
                        // instead of missing until the 24h expiry.
                        val now = System.currentTimeMillis()
                        val last = lastKeyMissRefreshMs[voice] ?: 0L
                        if (now - last >= 5 * 60_000L) {
                            lastKeyMissRefreshMs[voice] = now
                            loaded = ensureManifest(
                                activity, voice, forceRefresh = true,
                            ) ?: loaded
                        }
                    }
                    if (loaded == null) {
                        null
                    } else if (key !in loaded.keys) {
                        logVoiceFail("KEY_MISS", loaded.keys.size)
                        null
                    } else {
                        cachedOrDownload(activity, voice, key)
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
                val voice = if (lessonId.startsWith("eng_")) {
                    Voice.EN
                } else {
                    Voice.KO
                }
                val loaded = ensureManifest(appContext, voice)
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
                    ?: run {
                        logVoiceFail(
                            "LESSON_MISS",
                            loaded.lessonKeys.size,
                        )
                        return@execute
                    }
                for (key in keys) {
                    cachedOrDownload(appContext, voice, key)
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

    private fun voiceDir(
        context: Context,
        voice: Voice,
    ): File = File(
        context.filesDir,
        "lesson_tts/${voice.id}",
    ).apply { mkdirs() }

    private fun objectUrl(path: String): String =
        BASE_URL + URLEncoder.encode(path, "UTF-8") + "?alt=media"

    /**
     * manifest를 메모리 → 파일 캐시 → 네트워크 순으로 확보한다.
     * 파일 캐시가 하루 넘게 오래됐으면 새로 받되, 실패하면
     * 오래된 캐시라도 쓴다. IO 스레드에서만 부른다.
     */
    private fun ensureManifest(
        context: Context,
        voice: Voice,
        forceRefresh: Boolean = false,
    ): LessonVoiceManifest.Manifest? {
        if (!forceRefresh) manifests[voice]?.let { return it }
        synchronized(manifestLock) {
            if (!forceRefresh) manifests[voice]?.let { return it }
            val cacheFile = File(
                voiceDir(context, voice),
                "manifest.json",
            )
            val cacheAge = System.currentTimeMillis() -
                cacheFile.lastModified()
            // App update invalidates the cached manifest: new
            // lessons/lines ship with the build, so a pre-update
            // manifest would key-miss them for up to 24h. The
            // version stamp lives next to the cache file; a failed
            // refresh still falls back to the old cache below.
            val versionFile = File(
                voiceDir(context, voice),
                "manifest.version",
            )
            val currentVersion = try {
                val info = context.packageManager
                    .getPackageInfo(context.packageName, 0)
                if (android.os.Build.VERSION.SDK_INT >=
                    android.os.Build.VERSION_CODES.P
                ) {
                    info.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    info.versionCode.toLong()
                }
            } catch (e: Exception) {
                -1L
            }
            val stampedVersion = try {
                versionFile.readText().trim().toLong()
            } catch (e: Exception) {
                -1L
            }
            val cacheFresh = !forceRefresh && cacheFile.isFile &&
                cacheFile.length() > 0 &&
                cacheAge in 0 until MANIFEST_MAX_AGE_MS &&
                stampedVersion == currentVersion
            fun tryParse(): LessonVoiceManifest.Manifest? =
                if (cacheFile.isFile) {
                    try {
                        LessonVoiceManifest.parse(
                            cacheFile.readText(),
                        )
                    } catch (e: Exception) {
                        null
                    }
                } else {
                    null
                }
            var parsed = if (cacheFresh) tryParse() else null
            if (parsed != null) {
                manifests[voice] = parsed
                return parsed
            }
            // 캐시가 신선해도 파싱이 안 되면(스키마 변경·깨진
            // 캐시) 하루를 기다리지 않고 다시 받는다. 단,
            // 최근 실패 뒤 60초 안이면 대사마다 기다리지 않게
            // 건너뛴다. 실패 시각은 실제 다운로드 시도 때만
            // 갱신한다 (대사마다 갱신하면 계속 쓰는 동안
            // 재시도가 무기한 밀린다).
            val recentlyFailed = System.currentTimeMillis() -
                (lastManifestFailureMs[voice] ?: 0L) < 60_000
            var attempted = false
            if (!recentlyFailed) {
                attempted = true
                val code = download(
                    objectUrl(
                        "${ttsPrefix(voice)}/manifest.json",
                    ),
                    cacheFile,
                    MANIFEST_MAX_BYTES,
                )
                if (code != 200) {
                    logVoiceFail(
                        if (code > 0) {
                            "MANIFEST_HTTP_$code"
                        } else {
                            "MANIFEST_IO"
                        },
                    )
                } else {
                    parsed = tryParse()
                    if (parsed == null) {
                        logVoiceFail("MANIFEST_PARSE")
                    } else {
                        try {
                            versionFile.writeText(
                                currentVersion.toString(),
                            )
                        } catch (e: Exception) {
                            // Stamp is best-effort; age expiry remains.
                        }
                    }
                }
            }
            if (parsed == null) {
                // 다운로드 실패 시 오래된 캐시라도 쓴다.
                parsed = tryParse()
                if (parsed == null && cacheFile.isFile &&
                    !attempted
                ) {
                    logVoiceFail("MANIFEST_PARSE")
                }
            }
            if (parsed != null) {
                manifests[voice] = parsed
            } else if (attempted) {
                lastManifestFailureMs[voice] =
                    System.currentTimeMillis()
            }
            return parsed
        }
    }

    private fun cachedOrDownload(
        context: Context,
        voice: Voice,
        key: String,
    ): File? {
        // 키는 sha1 앞자리라 파일명으로 안전하지만, manifest가
        // 오염됐을 때 경로 탈출이 안 되게 형식을 한 번 더 본다.
        if (!key.matches(Regex("[0-9a-f]{12}"))) return null
        // 미리받기와 재생 다운로드가 같은 .part를 겹쳐 쓰지 않게
        // 키 단위로만 직렬화한다 (다른 키는 병렬 다운로드).
        val lock = downloadLocks.computeIfAbsent(
            "${voice.id}_$key",
        ) { Any() }
        synchronized(lock) {
            // 캐시 파일명도 voice별로 분리한다.
            val file = File(
                voiceDir(context, voice),
                "${voice.id}_$key.mp3",
            )
            if (file.isFile && file.length() > 0) return file
            val code = download(
                objectUrl("${ttsPrefix(voice)}/$key.mp3"),
                file,
                MP3_MAX_BYTES,
            )
            if (code != 200) {
                logVoiceFail(
                    if (code > 0) "MP3_HTTP_$code" else "MP3_IO",
                )
            }
            return if (code == 200 && file.isFile &&
                file.length() > 0
            ) {
                file
            } else {
                null
            }
        }
    }

    /**
     * .part로 받아 rename한다. 실패하면 부분 파일을 지운다.
     * 반환값은 HTTP 상태 코드다 (200 성공, 양수는 그 상태,
     * 0은 빈 응답·크기 초과·IO 오류 같은 로컬 실패).
     */
    private fun download(
        url: String,
        dest: File,
        maxBytes: Long,
    ): Int {
        val part = File(dest.parentFile, dest.name + ".part")
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection()
                as HttpURLConnection
            connection.connectTimeout = 5_000
            connection.readTimeout = 10_000
            val responseCode = connection.responseCode
            if (responseCode != HttpURLConnection.HTTP_OK) {
                responseCode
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
                    0
                } else {
                    if (dest.exists()) dest.delete()
                    if (part.renameTo(dest)) 200 else 0
                }
            }
        } catch (e: Exception) {
            0
        } finally {
            part.delete()
            connection?.disconnect()
        }
    }

    /**
     * 음성 실패를 DiagLog에 남긴다. 코드만 기록하므로 대사
     * 원문·URL·토큰은 들어가지 않는다. 같은 코드는 60초에
     * 한 번만 남겨 프리페치·연속 대사에서 로그가 넘치지
     * 않게 한다.
     */
    private fun logVoiceFail(code: String, count: Int? = null) {
        val now = System.currentTimeMillis()
        synchronized(failLogLock) {
            if (code == lastFailLogCode &&
                now - lastFailLogMs < 60_000
            ) {
                return
            }
            lastFailLogCode = code
            lastFailLogMs = now
        }
        DiagLog.log("lesson_voice_fail", code = code, count = count)
    }
}
