package com.naghambest.hd.video.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.naghambest.hd.video.data.VideoDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Dedicated session for video. It does not share or mutate the music ExoPlayer. */
@UnstableApi
class VideoPlaybackService : MediaSessionService() {
    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var sleepEndsAt = 0L
    private var savedVolume = 1f
    private val lastDatabaseSaveAt = HashMap<String, Long>()

    private val savePositionTask = object : Runnable {
        override fun run() {
            if (::player.isInitialized && player.currentMediaItem != null && player.isPlaying) saveCurrentPosition(forceDatabase = false)
            handler.postDelayed(this, 5_000L)
        }
    }

    private val sleepTask = object : Runnable {
        override fun run() {
            if (sleepEndsAt <= 0L) return
            val remaining = sleepEndsAt - System.currentTimeMillis()
            if (remaining <= 0L) {
                saveCurrentPosition()
                player.pause()
                player.volume = savedVolume
                sleepEndsAt = 0L
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(KEY_SLEEP_END).apply()
            } else {
                if (remaining <= 5_000L) player.volume = (savedVolume * remaining / 5_000f).coerceIn(0f, savedVolume)
                handler.postDelayed(this, 250L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val preferences = getSharedPreferences(PREFS, MODE_PRIVATE)
        val skipMs = preferences.getInt(KEY_SKIP_SECONDS, 20).coerceIn(1, 600) * 1_000L
        player = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(skipMs)
            .setSeekForwardIncrementMs(skipMs)
            .build()
            .apply { setWakeMode(C.WAKE_MODE_LOCAL) }
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true
        )
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) saveCurrentPosition(forceDatabase = true)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId ?: return
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                    // Clear the old resume point immediately; a pause/process death at the loop boundary
                    // must not resurrect the previous cycle's position.
                    persistPosition(id, 0L, forceDatabase = true)
                } else {
                    restorePosition(id)
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                val oldId = oldPosition.mediaItem?.mediaId
                val newId = newPosition.mediaItem?.mediaId
                if (oldId != null && oldId != newId) persistPosition(oldId, oldPosition.positionMs, forceDatabase = true)
                else if (newId != null && reason == Player.DISCONTINUITY_REASON_SEEK) persistPosition(newId, newPosition.positionMs, forceDatabase = true)
            }
        })

        val openApp = Intent(this, com.naghambest.hd.video.ui.VideoActivity::class.java)
        val sessionIntent = PendingIntent.getActivity(
            this, 41, openApp,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(sessionIntent)
            .build()
        handler.post(savePositionTask)

        sleepEndsAt = preferences.getLong(KEY_SLEEP_END, 0L)
        if (sleepEndsAt > System.currentTimeMillis()) handler.post(sleepTask)
        val audioOnly = preferences.getBoolean(KEY_AUDIO_ONLY, false)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, audioOnly)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SET_SKIP -> {
                val seconds = intent.getIntExtra(EXTRA_SECONDS, 20).coerceIn(1, 600)
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_SKIP_SECONDS, seconds).apply()
                player.setSeekBackIncrementMs(seconds * 1_000L)
                player.setSeekForwardIncrementMs(seconds * 1_000L)
            }
            ACTION_SET_VOLUME -> {
                savedVolume = intent.getFloatExtra(EXTRA_VOLUME, player.volume).coerceIn(0f, 1f)
                player.volume = savedVolume
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putFloat(KEY_VOLUME, savedVolume).apply()
            }
            ACTION_SET_AUDIO_ONLY -> {
                val enabled = intent.getBooleanExtra(EXTRA_ENABLED, false)
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_AUDIO_ONLY, enabled).apply()
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, enabled)
                    .build()
            }
            ACTION_SET_SLEEP -> setSleepTimer(intent.getIntExtra(EXTRA_MINUTES, 0))
            ACTION_CANCEL_SLEEP -> cancelSleepTimer()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun setSleepTimer(minutes: Int) {
        handler.removeCallbacks(sleepTask)
        if (minutes <= 0) return cancelSleepTimer()
        savedVolume = player.volume.coerceIn(0f, 1f)
        sleepEndsAt = System.currentTimeMillis() + minutes * 60_000L
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putLong(KEY_SLEEP_END, sleepEndsAt).apply()
        handler.post(sleepTask)
    }

    private fun cancelSleepTimer() {
        handler.removeCallbacks(sleepTask)
        sleepEndsAt = 0L
        player.volume = savedVolume
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(KEY_SLEEP_END).apply()
    }

    private fun persistPosition(uri: String, positionMs: Long, forceDatabase: Boolean = false): Job? {
        val safe = positionMs.coerceAtLeast(0L)
        val preferences = getSharedPreferences(PREFS, MODE_PRIVATE)
        val old = preferences.getLong("pos_$uri", -1L)
        if (old != safe || preferences.getString(KEY_LAST_VIDEO, null) != uri) {
            preferences.edit()
                .putLong("pos_$uri", safe)
                .putString(KEY_LAST_VIDEO, uri)
                .apply()
        }
        val now = System.currentTimeMillis()
        val lastDbSave = lastDatabaseSaveAt[uri] ?: 0L
        if (forceDatabase || now - lastDbSave >= 30_000L) {
            lastDatabaseSaveAt[uri] = now
            return ioScope.launch {
                runCatching {
                    VideoDatabase.get(this@VideoPlaybackService).videoDao()
                        .updatePosition(uri, safe, now)
                }
            }
        }
        return null
    }

    private fun saveCurrentPosition(forceDatabase: Boolean = true): Job? {
        val id = player.currentMediaItem?.mediaId ?: return null
        return persistPosition(id, player.currentPosition, forceDatabase)
    }

    private fun restorePosition(uri: String) {
        ioScope.launch {
            val preferences = getSharedPreferences(PREFS, MODE_PRIVATE)
            val saved = if (preferences.contains("pos_$uri")) preferences.getLong("pos_$uri", 0L) else {
                runCatching { VideoDatabase.get(this@VideoPlaybackService).videoDao().byUri(uri)?.lastPositionMs ?: 0L }
                    .getOrDefault(0L)
            }.coerceAtLeast(0L)
            withContext(Dispatchers.Main.immediate) {
                if (player.currentMediaItem?.mediaId == uri && player.currentPosition < 1_200L && saved > 1_200L) {
                    val limit = player.duration.takeIf { it > 0L }?.minus(500L)?.coerceAtLeast(0L)
                    player.seekTo(if (limit != null) saved.coerceAtMost(limit) else saved)
                }
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveCurrentPosition()
        val audioOnly = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_AUDIO_ONLY, false)
        if (!audioOnly && player.isPlaying) player.pause()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        val finalSave = saveCurrentPosition(forceDatabase = true)
        session?.run {
            player.release()
            release()
        } ?: run { if (::player.isInitialized) player.release() }
        session = null
        finalSave?.invokeOnCompletion { ioScope.cancel() } ?: ioScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_SET_SKIP = "com.naghambest.hd.video.SET_SKIP"
        const val ACTION_SET_AUDIO_ONLY = "com.naghambest.hd.video.SET_AUDIO_ONLY"
        const val ACTION_SET_VOLUME = "com.naghambest.hd.video.SET_VOLUME"
        const val ACTION_SET_SLEEP = "com.naghambest.hd.video.SET_SLEEP"
        const val ACTION_CANCEL_SLEEP = "com.naghambest.hd.video.CANCEL_SLEEP"
        const val EXTRA_SECONDS = "seconds"
        const val EXTRA_ENABLED = "enabled"
        const val EXTRA_VOLUME = "volume"
        const val EXTRA_MINUTES = "minutes"
        const val PREFS = "nagham_video_preferences"
        const val KEY_LAST_VIDEO = "last_video_uri"
        const val KEY_SKIP_SECONDS = "video_skip_seconds"
        const val KEY_AUDIO_ONLY = "video_audio_only"
        const val KEY_VOLUME = "video_volume"
        const val KEY_SLEEP_END = "video_sleep_end"
    }
}
