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

    // v0.10.41: two locks so file I/O never blocks log() callers.
    // bufferLock guards only the in-memory list (add/snapshot/remove)
    // and is held for microseconds; fileLock serialises the actual
    // read/trim/write between the io thread and synchronous flushes.
    // Lock order is always fileLock -> bufferLock, never the reverse.
    private val bufferLock = Any()
    private val fileLock = Any()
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
                flushAsync()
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
        derivedSec: Int? = null,
        legacySec: Int? = null,
        diffSec: Int? = null,
    ) {
        // v0.10.40: file I/O off the caller (usually main) thread.
        // v0.10.41: bufferLock is held only for the list add, so a
        // flush doing disk I/O on the io thread cannot stall here.
        if (append(
                event, role, code, count, minutes, score,
                derivedSec, legacySec, diffSec,
            )
        ) flushAsync()
    }

    /** Append one line; returns true when a flush is due. */
    private fun append(
        event: String,
        role: String = "unknown",
        code: String? = null,
        count: Int? = null,
        minutes: Int? = null,
        score: Int? = null,
        derivedSec: Int? = null,
        legacySec: Int? = null,
        diffSec: Int? = null,
    ): Boolean {
        val line = AppLog.encode(
            System.currentTimeMillis(), event, role, code, count,
            minutes, score, derivedSec, legacySec, diffSec,
        ) ?: return false
        Log.i(TAG, line)
        return synchronized(bufferLock) {
            buffer.add(line)
            buffer.size >= FLUSH_AT_BUFFER_SIZE || AppLog.isError(event)
        }
    }

    private val ioExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "dapulgo-diaglog").apply { isDaemon = true }
        }

    /** Async flush for the periodic/error paths. */
    fun flushAsync() {
        ioExecutor.execute { flushToDisk() }
    }

    /** Synchronous flush: onPause/export/crash need it done now. */
    fun flush() = flushToDisk()

    private fun flushToDisk() {
        val ctx = appContext ?: return
        // fileLock serialises flushes against each other; log()
        // never takes it, so disk latency stays off the main thread.
        synchronized(fileLock) {
            val snapshot = synchronized(bufferLock) {
                if (buffer.isEmpty()) return
                buffer.toList()
            }
            try {
                val file = logFile(ctx)
                file.parentFile?.mkdirs()
                val existing = if (file.exists()) {
                    file.readLines().filter { it.isNotBlank() }
                } else {
                    emptyList()
                }
                val kept = AppLog.trim(existing + snapshot)
                file.writeText(
                    if (kept.isEmpty()) "" else kept.joinToString("\n", postfix = "\n"),
                )
                // Drop only the lines just written; anything logged
                // during the I/O stays buffered for the next flush.
                // flushes are serialised by fileLock and log() only
                // appends, so the snapshot is still the buffer prefix.
                synchronized(bufferLock) {
                    repeat(minOf(snapshot.size, buffer.size)) { buffer.removeAt(0) }
                }
            } catch (e: Exception) {
                // Disk trouble must never break the app. Keep the
                // earliest (root-cause) lines; drop only past a hard cap.
                synchronized(bufferLock) {
                    while (buffer.size > 500) buffer.removeAt(buffer.lastIndex)
                }
            }
        }
    }

    /** Whole log text for the settings copy/share actions. */
    fun exportText(context: Context): String {
        init(context)
        flush()
        val file = logFile(context.applicationContext)
        // fileLock so a concurrent async flush cannot swap the file
        // mid-read.
        return synchronized(fileLock) {
            try {
                if (file.exists()) file.readText() else ""
            } catch (e: Exception) {
                ""
            }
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
                // append() directly: log() would queue an async flush
                // that the synchronous flush below immediately repeats.
                append("crash", code = error.javaClass.simpleName)
                flush()
            } catch (ignored: Exception) {
                // Never mask the original crash.
            }
            previous?.uncaughtException(thread, error)
        }
    }
}