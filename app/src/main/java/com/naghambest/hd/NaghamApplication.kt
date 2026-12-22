package com.naghambest.hd

import android.app.Application
import com.naghambest.hd.data.AudioRepository
import com.naghambest.hd.data.NaghamDatabase

class NaghamApplication : Application() {
    val database by lazy { NaghamDatabase.get(this) }
    val repository by lazy { AudioRepository(this, database.audioDao()) }

    override fun onCreate() {
        super.onCreate()
        CrashHandler.init(this)
    }
}
