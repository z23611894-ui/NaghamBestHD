package com.nagham.videoplayer

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Independent, bounded diagnostic log for the standalone video app. */
object CrashLogger {
    private const val FILE_NAME = "video-player-errors.log"
    private const val MAX_BYTES = 512 * 1024L
    private const val MAX_TAIL = 256 * 1024
    private const val PREFS = "video_diagnostics"
    private const val ENABLED = "enabled"

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, true)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ENABLED, value).apply()
    }

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            record(app, "FATAL/${thread.name}", error)
            previous?.uncaughtException(thread, error)
        }
    }

    fun record(context: Context, tag: String, error: Throwable) {
        if (!enabled(context)) return
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        write(context, tag, error.javaClass.simpleName + ": " + (error.message ?: "No message") + "\n" + trace)
    }

    fun recordMessage(context: Context, tag: String, message: String) {
        if (!enabled(context)) return
        write(context, tag, message)
    }

    private fun write(context: Context, tag: String, detail: String) {
        runCatching {
            synchronized(this) {
                val file = File(context.filesDir, FILE_NAME)
                if (file.exists() && file.length() > MAX_BYTES) {
                    val bytes = file.readBytes()
                    val start = (bytes.size - MAX_TAIL).coerceAtLeast(0)
                    file.writeBytes(bytes.copyOfRange(start, bytes.size))
                }
                val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                file.appendText("\n[$time] [$tag]\n$detail\n", Charsets.UTF_8)
            }
        }
    }

    fun read(context: Context): String = runCatching {
        File(context.filesDir, FILE_NAME).takeIf { it.exists() }?.readText(Charsets.UTF_8).orEmpty()
    }.getOrDefault("تعذر قراءة سجل الأخطاء")

    fun deleteLogEntry(context: Context, entry: String): Boolean = synchronized(this) {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return@synchronized false
        val original = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
        val updated = original.replaceFirst(entry.trim(), "")
        if (updated == original) false else runCatching { file.writeText(updated, Charsets.UTF_8); true }.getOrDefault(false)
    }

    fun clear(context: Context) { runCatching { File(context.filesDir, FILE_NAME).delete() } }
}
