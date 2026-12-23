package com.nagham.diagnostics

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.nagham.videoplayer.CrashLogger
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Main-thread stall monitor with asynchronous, rate-limited disk logging. */
object AppDiagnosticsRecorder {
    private const val LOG_FILE_NAME = "diagnostics_log.txt"
    private const val EXPECTED_INTERVAL_MS = 50L
    private const val MIN_JANK_LOG_INTERVAL_MS = 1_000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor { task ->
        Thread(task, "Nagham-Diagnostics-IO").apply { isDaemon = true }
    }
    private val lastJankLogAtMs = AtomicLong(0L)

    @Volatile private var lastTickNs = System.nanoTime()
    @Volatile private var monitoring = false
    private var monitorRunnable: Runnable? = null

    fun recordEvent(context: Context, category: String, message: String, throwable: Throwable? = null) {
        val appContext = context.applicationContext
        val detail = if (throwable != null) {
            message + "\n" + throwable.stackTraceToString()
        } else {
            message
        }
        runCatching {
            writer.execute {
                runCatching {
                    val timestamp = SimpleDateFormat(
                        "yyyy-MM-dd HH:mm:ss.SSS", Locale.US
                    ).format(Date())
                    val line = "[$timestamp] [$category] $detail\n"
                    getLogFile(appContext).appendText(line, Charsets.UTF_8)

                    if (throwable != null) {
                        CrashLogger.record(appContext, category, throwable)
                    } else {
                        CrashLogger.recordMessage(appContext, category, message)
                    }
                }
            }
        }
    }

    @Synchronized
    fun startMainThreadJankMonitor(context: Context, thresholdMs: Long = 120L) {
        if (monitoring) return
        monitoring = true
        lastTickNs = System.nanoTime()
        val appContext = context.applicationContext

        val runnable = object : Runnable {
            override fun run() {
                if (!monitoring) return
                val nowNs = System.nanoTime()
                val elapsedMs = (nowNs - lastTickNs) / 1_000_000L
                if (elapsedMs > EXPECTED_INTERVAL_MS + thresholdMs) {
                    val nowMs = System.currentTimeMillis()
                    val previous = lastJankLogAtMs.get()
                    if (nowMs - previous >= MIN_JANK_LOG_INTERVAL_MS &&
                        lastJankLogAtMs.compareAndSet(previous, nowMs)
                    ) {
                        recordEvent(
                            appContext,
                            "MAIN_THREAD_JANK",
                            "تأخير في الخيط الرئيسي: ${elapsedMs}ms"
                        )
                    }
                }
                lastTickNs = System.nanoTime()
                if (monitoring) mainHandler.postDelayed(this, EXPECTED_INTERVAL_MS)
            }
        }
        monitorRunnable = runnable
        mainHandler.postDelayed(runnable, EXPECTED_INTERVAL_MS)
    }

    @Synchronized
    fun stopMainThreadJankMonitor() {
        monitoring = false
        monitorRunnable?.let { mainHandler.removeCallbacks(it) }
        monitorRunnable = null
    }

    fun getLogFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, "diagnostics")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, LOG_FILE_NAME)
    }

    fun readLogs(context: Context): String {
        val file = getLogFile(context)
        return runCatching { if (file.exists()) file.readText(Charsets.UTF_8) else "" }
            .getOrDefault("")
    }

    fun clearLogs(context: Context) {
        val file = getLogFile(context)
        runCatching { if (file.exists()) file.writeText("", Charsets.UTF_8) }
    }
}
