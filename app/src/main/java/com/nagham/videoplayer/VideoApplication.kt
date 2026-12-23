package com.nagham.videoplayer

import android.app.Application

class VideoApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
    }
}
