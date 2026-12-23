package com.nagham.videoplayer.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface VideoDao {
    @Query("SELECT * FROM video_items WHERE isTrashed = 0 ORDER BY dateModifiedSec DESC, title COLLATE NOCASE")
    fun observeActive(): Flow<List<VideoTrackEntity>>

    @Query("SELECT * FROM video_items WHERE isTrashed = 1 ORDER BY trashedAtMs DESC")
    fun observeTrash(): Flow<List<VideoTrackEntity>>

    @Query("SELECT * FROM video_items")
    suspend fun allOnce(): List<VideoTrackEntity>

    @Query("SELECT * FROM video_items WHERE uri = :uri LIMIT 1")
    suspend fun byUri(uri: String): VideoTrackEntity?

    @Query("UPDATE video_items SET isFavorite = :favorite WHERE uri = :uri")
    suspend fun setFavorite(uri: String, favorite: Boolean)

    @Query("UPDATE video_items SET title = :title WHERE uri = :uri")
    suspend fun updateTitle(uri: String, title: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<VideoTrackEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: VideoTrackEntity)

    @Query("UPDATE video_items SET lastPositionMs = :positionMs, lastPlayedAtMs = :playedAtMs WHERE uri = :uri")
    suspend fun updatePosition(uri: String, positionMs: Long, playedAtMs: Long)

    @Query("UPDATE video_items SET isTrashed = 1, trashedAtMs = :atMs WHERE uri = :uri")
    suspend fun moveToTrash(uri: String, atMs: Long)

    @Query("UPDATE video_items SET isTrashed = 0, trashedAtMs = 0 WHERE uri = :uri")
    suspend fun restore(uri: String)

    @Query("UPDATE video_items SET isTrashed = 1, trashedAtMs = :atMs WHERE uri IN (:uris)")
    suspend fun moveManyToTrash(uris: List<String>, atMs: Long)
}
