package com.naghambest.hd.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface AudioArtworkDao {
    @Query("SELECT * FROM audio_artwork WHERE uri = :uri LIMIT 1")
    suspend fun byUri(uri: String): AudioArtworkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: AudioArtworkEntity)

    @Query("DELETE FROM audio_artwork WHERE uri = :uri")
    suspend fun delete(uri: String)
}
