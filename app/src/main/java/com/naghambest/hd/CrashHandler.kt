package com.naghambest.hd

import android.content.Context
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashHandler {
    private const val PREFS_NAME = "nagham_crash_logs"
    private const val KEY_LOGS = "error_logs_list"

    fun init(context: Context) {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            saveCrash(context, throwable)
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    fun logError(context: Context, tag: String, throwable: Throwable) {
        saveCrash(context, throwable, tag)
    }

    private fun saveCrash(context: Context, throwable: Throwable, tag: String = "CRASH") {
        try {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            val stack = sw.toString()
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val entry = "[$time] [$tag] ${throwable.message ?: "Unknown"}\n$stack"
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existing = prefs.getStringSet(KEY_LOGS, mutableSetOf()) ?: mutableSetOf()
            val updated = mutableSetOf<String>()
            updated.add(entry)
            var count = 1
            for (item in existing) {
                if (count < 50) {
                    updated.add(item)
                    count++
                }
            }
            prefs.edit().putStringSet(KEY_LOGS, updated).apply()
        } catch (_: Exception) {}
    }

    fun getLogs(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getStringSet(KEY_LOGS, emptySet())?.toList().orEmpty()
    }

    fun clearLogs(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_LOGS).apply()
    }
}
