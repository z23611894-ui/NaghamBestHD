package com.naghambest.hd.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [AudioTrackEntity::class], version = 1, exportSchema = true)
abstract class NaghamDatabase : RoomDatabase() {
    abstract fun audioDao(): AudioDao

    companion object {
        @Volatile private var INSTANCE: NaghamDatabase? = null
        fun get(context: Context): NaghamDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(
                context.applicationContext,
                NaghamDatabase::class.java,
                "nagham_library.db"
            ).fallbackToDestructiveMigration().build().also { INSTANCE = it }
        }
    }
}
