package com.naghambest.hd.video.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Separate video index. Original media files and the audio database are never touched. */
@Database(entities = [VideoTrackEntity::class], version = 3, exportSchema = false)
abstract class VideoDatabase : RoomDatabase() {
    abstract fun videoDao(): VideoDao

    companion object {
        private const val DATABASE_NAME = "nagham_video_library.db"

        /**
         * Version 1 was the first video index. Some test/retry APKs may have left an
         * incomplete version-1 schema on-device. Validate the table and rebuild only
         * the disposable index if its shape is wrong. Video positions also live in
         * SharedPreferences, and the original videos remain in MediaStore/SAF.
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                val expected = linkedMapOf(
                    "uri" to "TEXT",
                    "title" to "TEXT",
                    "mimeType" to "TEXT",
                    "durationMs" to "INTEGER",
                    "sizeBytes" to "INTEGER",
                    "dateAddedSec" to "INTEGER",
                    "dateModifiedSec" to "INTEGER",
                    "relativePath" to "TEXT",
                    "seriesKey" to "TEXT",
                    "seriesTitle" to "TEXT",
                    "seasonNumber" to "INTEGER",
                    "episodeNumber" to "INTEGER",
                    "lastPositionMs" to "INTEGER",
                    "lastPlayedAtMs" to "INTEGER",
                    "isTrashed" to "INTEGER",
                    "trashedAtMs" to "INTEGER",
                    "fileExtension" to "TEXT"
                )
                val actual = linkedMapOf<String, Pair<String, Int>>()
                database.query("PRAGMA table_info(`video_tracks`)").use { cursor ->
                    val nameColumn = cursor.getColumnIndex("name")
                    val typeColumn = cursor.getColumnIndex("type")
                    val primaryKeyColumn = cursor.getColumnIndex("pk")
                    if (nameColumn >= 0 && typeColumn >= 0 && primaryKeyColumn >= 0) {
                        while (cursor.moveToNext()) {
                            actual[cursor.getString(nameColumn)] =
                                cursor.getString(typeColumn).uppercase() to cursor.getInt(primaryKeyColumn)
                        }
                    }
                }
                val valid = actual.keys == expected.keys && expected.all { (name, type) ->
                    val column = actual[name]
                    column != null && column.first == type && column.second == (if (name == "uri") 1 else 0)
                }
                if (!valid) {
                    database.execSQL("DROP TABLE IF EXISTS `video_tracks`")
                    database.execSQL(
                        "CREATE TABLE IF NOT EXISTS `video_tracks` (" +
                            "`uri` TEXT NOT NULL, `title` TEXT NOT NULL, `mimeType` TEXT NOT NULL, " +
                            "`durationMs` INTEGER NOT NULL, `sizeBytes` INTEGER NOT NULL, " +
                            "`dateAddedSec` INTEGER NOT NULL, `dateModifiedSec` INTEGER NOT NULL, " +
                            "`relativePath` TEXT NOT NULL, `seriesKey` TEXT NOT NULL, `seriesTitle` TEXT NOT NULL, " +
                            "`seasonNumber` INTEGER NOT NULL, `episodeNumber` INTEGER NOT NULL, " +
                            "`lastPositionMs` INTEGER NOT NULL, `lastPlayedAtMs` INTEGER NOT NULL, " +
                            "`isTrashed` INTEGER NOT NULL, `trashedAtMs` INTEGER NOT NULL, " +
                            "`fileExtension` TEXT NOT NULL, PRIMARY KEY(`uri`))"
                    )
                }
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                val expected = linkedMapOf(
                    "uri" to "TEXT", "title" to "TEXT", "mimeType" to "TEXT",
                    "durationMs" to "INTEGER", "sizeBytes" to "INTEGER",
                    "dateAddedSec" to "INTEGER", "dateModifiedSec" to "INTEGER",
                    "relativePath" to "TEXT", "seriesKey" to "TEXT", "seriesTitle" to "TEXT",
                    "seasonNumber" to "INTEGER", "episodeNumber" to "INTEGER",
                    "lastPositionMs" to "INTEGER", "lastPlayedAtMs" to "INTEGER",
                    "isTrashed" to "INTEGER", "trashedAtMs" to "INTEGER", "fileExtension" to "TEXT"
                )
                val actual = linkedMapOf<String, Pair<String, Int>>()
                database.query("PRAGMA table_info(`video_tracks`)").use { cursor ->
                    val nameColumn = cursor.getColumnIndex("name")
                    val typeColumn = cursor.getColumnIndex("type")
                    val primaryKeyColumn = cursor.getColumnIndex("pk")
                    if (nameColumn >= 0 && typeColumn >= 0 && primaryKeyColumn >= 0) {
                        while (cursor.moveToNext()) {
                            actual[cursor.getString(nameColumn)] =
                                cursor.getString(typeColumn).uppercase() to cursor.getInt(primaryKeyColumn)
                        }
                    }
                }
                val valid = actual.keys == expected.keys && expected.all { (name, type) ->
                    val column = actual[name]
                    column != null && column.first == type && column.second == (if (name == "uri") 1 else 0)
                }
                if (!valid) {
                    // This is only a rebuildable index. Playback positions are also kept in SharedPreferences;
                    // original video files in MediaStore are not touched.
                    database.execSQL("DROP TABLE IF EXISTS `video_tracks`")
                    database.execSQL(
                        "CREATE TABLE IF NOT EXISTS `video_tracks` (" +
                            "`uri` TEXT NOT NULL, `title` TEXT NOT NULL, `mimeType` TEXT NOT NULL, " +
                            "`durationMs` INTEGER NOT NULL, `sizeBytes` INTEGER NOT NULL, " +
                            "`dateAddedSec` INTEGER NOT NULL, `dateModifiedSec` INTEGER NOT NULL, " +
                            "`relativePath` TEXT NOT NULL, `seriesKey` TEXT NOT NULL, `seriesTitle` TEXT NOT NULL, " +
                            "`seasonNumber` INTEGER NOT NULL, `episodeNumber` INTEGER NOT NULL, " +
                            "`lastPositionMs` INTEGER NOT NULL, `lastPlayedAtMs` INTEGER NOT NULL, " +
                            "`isTrashed` INTEGER NOT NULL, `trashedAtMs` INTEGER NOT NULL, " +
                            "`fileExtension` TEXT NOT NULL, PRIMARY KEY(`uri`))"
                    )
                }
            }
        }

        @Volatile private var instance: VideoDatabase? = null

        fun get(context: Context): VideoDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                VideoDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                .build()
                .also { instance = it }
        }
    }
}
