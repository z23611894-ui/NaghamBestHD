package com.naghambest.hd.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AudioDao {
    @Query("SELECT * FROM audio_tracks WHERE isTrashed = 0 ORDER BY title COLLATE NOCASE")
    fun observeActive(): Flow<List<AudioTrackEntity>>

    @Query("SELECT * FROM audio_tracks WHERE isTrashed = 1 ORDER BY deletedAtMs DESC")
    fun observeTrash(): Flow<List<AudioTrackEntity>>

    @Query("SELECT * FROM audio_tracks")
    suspend fun allOnce(): List<AudioTrackEntity>

    @Query("SELECT * FROM audio_tracks WHERE uri = :uri LIMIT 1")
    suspend fun byUri(uri: String): AudioTrackEntity?

    @Query("UPDATE audio_tracks SET isFavorite = :favorite WHERE uri = :uri")
    suspend fun setFavorite(uri: String, favorite: Boolean)

    @Query("SELECT COALESCE(MAX(trackNumber), 0) + 1 FROM audio_tracks")
    suspend fun nextTrackNumber(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(track: AudioTrackEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tracks: List<AudioTrackEntity>)

    @Query("UPDATE audio_tracks SET lastPositionMs = :positionMs WHERE uri = :uri")
    suspend fun updatePosition(uri: String, positionMs: Long)

    @Query("UPDATE audio_tracks SET lastPositionMs = 0 WHERE durationMs < 3600000")
    suspend fun clearMainTrackPositions()

    @Query("UPDATE audio_tracks SET metadataDateMs = :dateMs, metadataChecked = 1 WHERE uri = :uri")
    suspend fun updateMetadataDate(uri: String, dateMs: Long?)

    @Query("UPDATE audio_tracks SET isTrashed = 1, trashReason = :reason, deletedAtMs = :deletedAt WHERE uri = :uri")
    suspend fun moveToTrash(uri: String, reason: String, deletedAt: Long)

    @Query("UPDATE audio_tracks SET isTrashed = 0, trashReason = '', deletedAtMs = 0 WHERE uri = :uri")
    suspend fun restore(uri: String)

    @Query("DELETE FROM audio_tracks WHERE uri = :uri")
    suspend fun deletePermanently(uri: String)

    @Query("UPDATE audio_tracks SET isTrashed = 1, trashReason = :reason, deletedAtMs = :deletedAt WHERE isTrashed = 0")
    suspend fun moveAllToTrash(reason: String, deletedAt: Long)

    @Query("UPDATE audio_tracks SET title = :newTitle WHERE uri = :uri")
    suspend fun updateTitle(uri: String, newTitle: String)
}
