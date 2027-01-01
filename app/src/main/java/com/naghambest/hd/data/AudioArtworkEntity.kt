package com.naghambest.hd.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "audio_artwork")
data class AudioArtworkEntity(
    @PrimaryKey val uri: String,
    val filePath: String,
    val hasArtwork: Boolean
)
