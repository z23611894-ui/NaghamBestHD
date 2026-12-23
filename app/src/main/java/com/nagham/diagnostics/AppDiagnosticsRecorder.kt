package com.nagham.diagnostics

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.nagham.videoplayer.CrashLogger
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppDiagnosticsRecorder {
    private const val LOG_FILE_NAME = "diagnostics_log.txt"
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastTickNs = System.nanoTime()
    private var monitoring = false

    fun recordEvent(context: Context, category: String, message: String, throwable: Throwable? = null) {
        try {
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val stack = throwable?.stackTraceToString()?.let { "\n$it" } ?: ""
            val line = "[$timestamp] [$category] $message$stack\n"
            getLogFile(context).appendText(line)

            if (throwable != null) {
                CrashLogger.record(context, category, throwable)
            } else {
                CrashLogger.recordMessage(context, category, message)
            }
        } catch (_: Exception) {
        }
    }

    fun startMainThreadJankMonitor(context: Context, thresholdMs: Long = 120L) {
        if (monitoring) return
        monitoring = true
        lastTickNs = System.nanoTime()

        val runnable = object : Runnable {
            override fun run() {
                if (!monitoring) return
                val now = System.nanoTime()
                val elapsedMs = (now - lastTickNs) / 1000000L
                val expectedIntervalMs = 50L
                if (elapsedMs > expectedIntervalMs + thresholdMs) {
                    recordEvent(context, "MAIN_THREAD_JANK", "تأخير في الخيط الرئيسي: ${elapsedMs}ms")
                }
                lastTickNs = now
                mainHandler.postDelayed(this, expectedIntervalMs)
            }
        }
        mainHandler.postDelayed(runnable, 50L)
    }

    fun stopMainThreadJankMonitor() {
        monitoring = false
        mainHandler.removeCallbacksAndMessages(null)
    }

    fun getLogFile(context: Context): File {
        val dir = File(context.filesDir, "diagnostics")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, LOG_FILE_NAME)
    }

    fun readLogs(context: Context): String {
        val file = getLogFile(context)
        return if (file.exists()) file.readText() else ""
    }

    fun clearLogs(context: Context) {
        val file = getLogFile(context)
        if (file.exists()) file.writeText("")
    }
}
