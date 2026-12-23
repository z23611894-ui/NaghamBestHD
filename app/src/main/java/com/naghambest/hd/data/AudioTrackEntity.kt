package com.naghambest.hd.data

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.PrimaryKey

@Entity(tableName = "audio_tracks")
data class AudioTrackEntity(
    @PrimaryKey val uri: String,
    val title: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val dateModifiedSec: Long,
    val metadataDateMs: Long?,
    val metadataChecked: Boolean = false,
    val relativePath: String,
    val lastPositionMs: Long = 0L,
    val isTrashed: Boolean = false,
    val trashReason: String = "",
    val deletedAtMs: Long = 0L,
    @ColumnInfo(defaultValue = "0") val isFavorite: Boolean = false,
    @ColumnInfo(defaultValue = "0") val trackNumber: Int = 0
)
