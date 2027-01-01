package com.naghambest.hd.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [AudioTrackEntity::class, AudioArtworkEntity::class], version = 3, exportSchema = true)
abstract class NaghamDatabase : RoomDatabase() {
    abstract fun audioDao(): AudioDao
    abstract fun artworkDao(): AudioArtworkDao

    companion object {
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE audio_tracks ADD COLUMN isFavorite INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE audio_tracks ADD COLUMN trackNumber INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE audio_tracks SET trackNumber = rowid WHERE trackNumber = 0")
            }
        }
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS audio_artwork (" +
                    "uri TEXT NOT NULL PRIMARY KEY, " +
                    "filePath TEXT NOT NULL, " +
                    "hasArtwork INTEGER NOT NULL)"
                )
            }
        }

        @Volatile private var INSTANCE: NaghamDatabase? = null
        fun get(context: Context): NaghamDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(
                context.applicationContext,
                NaghamDatabase::class.java,
                "nagham_library.db"
            ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).fallbackToDestructiveMigration().build().also { INSTANCE = it }
        }
    }
}
