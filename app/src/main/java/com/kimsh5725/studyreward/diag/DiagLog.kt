package com.kimsh5725.studyreward.diag

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.kimsh5725.studyreward.domain.AppLog
import java.io.File

/**
 * On-device structured log (v0.10.32): memory buffer first so the
 * common path never touches disk, flushed on error, onPause, every
 * [FLUSH_INTERVAL_MS], and from the uncaught-exception handler
 * before the process dies. The file is a JSONL ring buffer capped
 * at [AppLog.MAX_BYTES]. Logcat gets the same whitelisted line as
 * a secondary channel only — it is not the source of truth.
 */
object DiagLog {

    private const val TAG = "DapulgoDiag"
    private const val FLUSH_INTERVAL_MS = 5 * 60_000L
    private const val FLUSH_AT_BUFFER_SIZE = 50

    private val buffer = mutableListOf<String>()
    private var appContext: Context? = null
    private var handler: Handler? = null

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        installCrashHandler()
        val h = Handler(Looper.getMainLooper())
        handler = h
        h.postDelayed(object : Runnable {
            override fun run() {
                flush()
                h.postDelayed(this, FLUSH_INTERVAL_MS)
            }
        }, FLUSH_INTERVAL_MS)
    }

    fun log(
        event: String,
        role: String = "unknown",
        code: String? = null,
        count: Int? = null,
        minutes: Int? = null,
        score: Int? = null,
    ) {
        val line = AppLog.encode(
            System.currentTimeMillis(), event, role, code, count, minutes, score,
        ) ?: return
        Log.i(TAG, line)
        synchronized(this) {
            buffer.add(line)
            if (buffer.size >= FLUSH_AT_BUFFER_SIZE || AppLog.isError(event)) {
                flushLocked()
            }
        }
    }

    @Synchronized
    fun flush() = flushLocked()

    private fun flushLocked() {
        val ctx = appContext ?: return
        if (buffer.isEmpty()) return
        try {
            val file = logFile(ctx)
            file.parentFile?.mkdirs()
            val existing = if (file.exists()) {
                file.readLines().filter { it.isNotBlank() }
            } else {
                emptyList()
            }
            val kept = AppLog.trim(existing + buffer)
            file.writeText(
                if (kept.isEmpty()) "" else kept.joinToString("\n", postfix = "\n"),
            )
            buffer.clear()
        } catch (e: Exception) {
            // Disk trouble must never break the app; keep a bounded
            // buffer so a later flush can still succeed.
            while (buffer.size > 200) buffer.removeAt(0)
        }
    }

    /** Whole log text for the settings copy/share actions. */
    fun exportText(context: Context): String {
        init(context)
        flush()
        val file = logFile(context.applicationContext)
        return try {
            if (file.exists()) file.readText() else ""
        } catch (e: Exception) {
            ""
        }
    }

    /** Newest lines only, sized for the diagnostics/latest summary. */
    fun summaryText(context: Context): String =
        AppLog.summary(
            exportText(context).lines().filter { it.isNotBlank() },
        )

    private fun logFile(context: Context): File =
        File(File(context.filesDir, "diag"), "app-log.jsonl")

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                log("crash", code = error.javaClass.simpleName)
                flush()
            } catch (ignored: Exception) {
                // Never mask the original crash.
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
