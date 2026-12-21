package com.naghambest.hd.video.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "video_tracks")
data class VideoTrackEntity(
    @PrimaryKey val uri: String,
    val title: String,
    val mimeType: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val dateModifiedSec: Long,
    val relativePath: String,
    val seriesKey: String = "",
    val seriesTitle: String = "",
    val seasonNumber: Int = 0,
    val episodeNumber: Int = -1,
    val lastPositionMs: Long = 0L,
    val lastPlayedAtMs: Long = 0L,
    val isTrashed: Boolean = false,
    val trashedAtMs: Long = 0L,
    val fileExtension: String = ""
)
