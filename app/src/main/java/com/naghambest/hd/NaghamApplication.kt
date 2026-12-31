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
        // Install both handlers on the Application class actually declared in AndroidManifest.xml.
        // CrashLogger records fatal video/UI exceptions, then delegates to CrashHandler.
        CrashHandler.init(this)
        com.nagham.videoplayer.CrashLogger.install(this)
        if (CrashHandler.isEnabled(this)) {
            com.nagham.diagnostics.AppDiagnosticsRecorder.startMainThreadJankMonitor(this)
        }
    }
}
