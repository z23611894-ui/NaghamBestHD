package com.naghambest.hd

import android.content.Context
import com.nagham.diagnostics.ErrorLogFingerprint

import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashHandler {
    private const val PREFS_NAME = "nagham_crash_logs"
    private const val KEY_LOGS = "error_logs_list"
    private const val PREFS_SETTINGS = "nagham_prefs"
    private const val KEY_ENABLED = "error_logging_enabled"

    fun isEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun init(context: Context) {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            saveCrash(context, throwable, "FATAL_CRASH")
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    fun logError(context: Context, tag: String, throwable: Throwable) {
        if (!isEnabled(context)) return
        saveCrash(context, throwable, tag)
    }

    private fun saveCrash(context: Context, throwable: Throwable, tag: String = "CRASH") {
        if (!isEnabled(context)) return
        try {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val stack = sw.toString()
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val fingerprint = ErrorLogFingerprint.create(tag, "${throwable.javaClass.name}\n$stack")
            val entry = "[$time] [$tag] [fp:$fingerprint] ${throwable.message ?: "Unknown"}\n$stack"
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existing = prefs.getStringSet(KEY_LOGS, emptySet())?.toMutableSet() ?: mutableSetOf()
            val updated = mutableSetOf<String>()
            updated.add(entry)
            var count = 1
            for (item in existing) {
                if (count >= 50) break
                if (ErrorLogFingerprint.fromEntry(item) != fingerprint) {
                    updated.add(item)
                    count++
                }
            }
            prefs.edit().putStringSet(KEY_LOGS, updated).apply()
        } catch (_: Exception) {}
    }

    fun getLogs(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return ErrorLogFingerprint.newestDistinct(prefs.getStringSet(KEY_LOGS, emptySet())?.toList().orEmpty())
    }

    fun deleteLog(context: Context, entry: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val values = prefs.getStringSet(KEY_LOGS, emptySet())?.toMutableSet() ?: mutableSetOf()
        val removed = values.remove(entry)
        if (removed) prefs.edit().putStringSet(KEY_LOGS, values).apply()
        return removed
    }

    fun clearLogs(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_LOGS).apply()
    }
}
