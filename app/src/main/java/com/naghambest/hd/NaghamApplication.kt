package com.naghambest.hd

import android.app.Application
import com.naghambest.hd.data.AudioRepository
import com.naghambest.hd.data.NaghamDatabase

class NaghamApplication : Application() {
    val database by lazy { NaghamDatabase.get(this) }
    val repository by lazy { AudioRepository(this, database.audioDao()) }

    override fun onCreate() {
        super.onCreate()
        com.nagham.theme.NaghamPalette.load(this)
        // Apply a one-time migration so diagnostics start OFF after this repair.
        val diagnosticsPrefs = getSharedPreferences("nagham_prefs", android.content.Context.MODE_PRIVATE)
        if (!diagnosticsPrefs.getBoolean("diagnostics_default_off_v1", false)) {
            diagnosticsPrefs.edit()
                .putBoolean("error_logging_enabled", false)
                .putBoolean("diagnostics_default_off_v1", true)
                .apply()
            getSharedPreferences("video_diagnostics", android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("enabled", false).apply()
        }
        // Handlers remain installed, but do not write logs until enabled in Settings.
        CrashHandler.init(this)
        com.nagham.videoplayer.CrashLogger.install(this)
        if (CrashHandler.isEnabled(this)) {
            com.nagham.diagnostics.AppDiagnosticsRecorder.startMainThreadJankMonitor(this)
        }
    }
}
