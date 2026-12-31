package com.nagham.videoplayer

import android.content.Context
import com.nagham.diagnostics.ErrorLogFingerprint

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors


/** Independent, bounded diagnostic log for the standalone video app. */
object CrashLogger {
    private const val FILE_NAME = "video-player-errors.log"
    private const val MAX_BYTES = 512 * 1024L
    private const val MAX_TAIL = 256 * 1024
    private const val PREFS = "nagham_prefs"
    private const val ENABLED = "error_logging_enabled"
    private val writer = Executors.newSingleThreadExecutor { task -> Thread(task, "Nagham-Video-Log-IO").apply { isDaemon = true } }

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)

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
        val app = context.applicationContext
        val task = Runnable {
            val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
            writeNow(app, tag, error.javaClass.simpleName + ": " + (error.message ?: "No message") + "\n" + trace)
        }
        if (tag.startsWith("FATAL")) task.run()
        else runCatching { writer.execute(task) }
    }

    fun recordMessage(context: Context, tag: String, message: String) {
        if (!enabled(context)) return
        val app = context.applicationContext
        runCatching { writer.execute { writeNow(app, tag, message) } }
    }

    private fun writeNow(context: Context, tag: String, detail: String) {
        runCatching {
            synchronized(this) {
                val file = File(context.filesDir, FILE_NAME)
                val fingerprint = ErrorLogFingerprint.create(tag, detail)
                val existing = if (file.exists()) ErrorLogFingerprint.splitEntries(file.readText(Charsets.UTF_8)) else emptyList()
                val retained = existing.filterNot { ErrorLogFingerprint.fromEntry(it) == fingerprint }
                val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                val fresh = "[$time] [$tag]\n[fp:$fingerprint]\n$detail".trim()
                var bytes = ((retained + fresh).joinToString("\n\n") + "\n").toByteArray(Charsets.UTF_8)
                if (bytes.size.toLong() > MAX_BYTES) {
                    val start = (bytes.size - MAX_TAIL).coerceAtLeast(0)
                    bytes = bytes.copyOfRange(start, bytes.size)
                }
                file.writeBytes(bytes)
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
