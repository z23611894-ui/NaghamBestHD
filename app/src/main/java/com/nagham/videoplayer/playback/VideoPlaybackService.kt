package com.nagham.videoplayer.playback

import android.app.PendingIntent
import android.content.Intent
import android.view.KeyEvent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.nagham.videoplayer.CrashLogger
import com.nagham.videoplayer.VideoPlayerActivity
import com.nagham.videoplayer.data.VideoDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@UnstableApi
class VideoPlaybackService : MediaSessionService() {
    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var sleepEndAt = 0L
    private var originalVolume = 1f
    @Volatile private var destroyStarted = false

    private val persistTask = object : Runnable {
        override fun run() {
            if (::player.isInitialized && player.currentMediaItem != null) persistPosition(false)
            handler.postDelayed(this, 4_000L)
        }
    }

    private val sleepTask = object : Runnable {
        override fun run() {
            if (sleepEndAt <= 0L || !::player.isInitialized) return
            val remaining = sleepEndAt - System.currentTimeMillis()
            if (remaining <= 0L) {
                persistPosition(true)
                player.pause()
                player.volume = originalVolume
                sleepEndAt = 0L
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(KEY_SLEEP_END).apply()
            } else {
                if (remaining <= 5_000L) player.volume = (originalVolume * remaining / 5_000f).coerceIn(0f, originalVolume)
                handler.postDelayed(this, 250L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val skipMs = prefs.getInt(KEY_SKIP, 20).coerceIn(1, 600) * 1_000L
        player = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(skipMs)
            .setSeekForwardIncrementMs(skipMs)
            .build()
            .apply { setWakeMode(C.WAKE_MODE_LOCAL) }
        player.setMaxSeekToPreviousPositionMs(Long.MAX_VALUE)
        player.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build(), true)
        val savedSpeed = prefs.getFloat(KEY_SPEED, 1f).coerceIn(0.5f, 4f)
        val savedPitch = prefs.getInt(KEY_PITCH, 0).coerceIn(-6, 6)
        val pitchFactor = Math.pow(2.0, savedPitch.toDouble() / 12.0).toFloat()
        player.setPlaybackParameters(PlaybackParameters(savedSpeed, pitchFactor))
        player.volume = prefs.getFloat(KEY_VOLUME, 1f).coerceIn(0f, 1f)
        originalVolume = player.volume
        player.repeatMode = if (prefs.getBoolean(KEY_REPEAT, false)) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        val audioOnly = prefs.getBoolean(KEY_AUDIO_ONLY, false)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, audioOnly).build()

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (!isPlaying) persistPosition(true) }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    player.currentMediaItem?.mediaId?.let { persistPositionFor(it, 0L, true) }
                }
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId ?: return
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) persistPositionFor(id, 0L, true)
                else restorePosition(id)
            }
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                val oldId = oldPosition.mediaItem?.mediaId
                val newId = newPosition.mediaItem?.mediaId
                if (oldId != null && oldId != newId) persistPositionFor(oldId, oldPosition.positionMs, true)
                else if (newId != null && reason == Player.DISCONTINUITY_REASON_SEEK) persistPositionFor(newId, newPosition.positionMs, true)
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                CrashLogger.record(this@VideoPlaybackService, "MEDIA3_PLAYER", error)
            }
        })
        val pending = PendingIntent.getActivity(this, 77,
            Intent(this, VideoPlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player)
            .setId("nagham_video_session")
            .setSessionActivity(pending)
            .setCallback(object : MediaSession.Callback {
                override fun onMediaButtonEvent(
                    session: MediaSession,
                    controllerInfo: MediaSession.ControllerInfo,
                    intent: Intent
                ): Boolean {
                    val event = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
                        ?: return false
                    if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return true
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_HEADSETHOOK,
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                            if (player.isPlaying) player.pause()
                            else if (player.mediaItemCount > 0) player.play()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_NEXT -> {
                            if (player.hasNextMediaItem()) player.seekToNextMediaItem()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                            if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
                            else if (player.currentMediaItem != null) player.seekTo(0L)
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY -> {
                            if (player.mediaItemCount > 0) player.play()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                            player.pause()
                            return true
                        }
                    }
                    return false
                }
            })
            .build()
        handler.post(persistTask)
        sleepEndAt = prefs.getLong(KEY_SLEEP_END, 0L)
        if (sleepEndAt > System.currentTimeMillis()) handler.post(sleepTask)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE_VIDEO_SESSION) {
            val saveJob = persistPosition(true)

            if (saveJob == null) {
                player.pause()
                player.clearMediaItems()
                stopForeground(true)
                stopSelf(startId)
            } else {
                saveJob.invokeOnCompletion {
                    handler.post {
                        if (!destroyStarted) {
                            player.pause()
                            player.clearMediaItems()
                            stopForeground(true)
                            stopSelf(startId)
                        }
                    }
                }
            }
            return START_NOT_STICKY
        }

        try {
            when (intent?.action) {
                ACTION_SET_SKIP -> {
                    val seconds = intent.getIntExtra(EXTRA_VALUE, 20).coerceIn(1, 600)
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_SKIP, seconds).apply()
                    player.setSeekBackIncrementMs(seconds * 1_000L)
                    player.setSeekForwardIncrementMs(seconds * 1_000L)
                }
                ACTION_SET_VOLUME -> {
                    originalVolume = intent.getFloatExtra(EXTRA_VALUE_FLOAT, player.volume).coerceIn(0f, 1f)
                    player.volume = originalVolume
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putFloat(KEY_VOLUME, originalVolume).apply()
                }
                ACTION_SET_AUDIO_ONLY -> {
                    val enabled = intent.getBooleanExtra(EXTRA_ENABLED, false)
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_AUDIO_ONLY, enabled).apply()
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, enabled).build()
                }
                ACTION_SET_REPEAT -> {
                    val enabled = intent.getBooleanExtra(EXTRA_ENABLED, false)
                    player.repeatMode = if (enabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_REPEAT, enabled).apply()
                }
                ACTION_SET_SLEEP -> setSleepTimer(intent.getIntExtra(EXTRA_VALUE, 30))
                ACTION_CANCEL_SLEEP -> cancelSleepTimer()
            }
        } catch (error: Exception) { CrashLogger.record(this, "SERVICE_COMMAND", error) }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun setSleepTimer(minutes: Int) {
        handler.removeCallbacks(sleepTask)
        val safe = minutes.coerceIn(1, 1_440)
        originalVolume = player.volume.coerceIn(0f, 1f)
        sleepEndAt = System.currentTimeMillis() + safe * 60_000L
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putLong(KEY_SLEEP_END, sleepEndAt).apply()
        handler.post(sleepTask)
    }

    private fun cancelSleepTimer() {
        handler.removeCallbacks(sleepTask)
        sleepEndAt = 0L
        if (::player.isInitialized) player.volume = originalVolume
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(KEY_SLEEP_END).apply()
    }

    private fun persistPosition(forceDatabase: Boolean): kotlinx.coroutines.Job? {
        val uri = player.currentMediaItem?.mediaId ?: return null
        return persistPositionFor(uri, player.currentPosition.coerceAtLeast(0L), forceDatabase)
    }

    private fun persistPositionFor(uri: String, positionMs: Long, forceDatabase: Boolean): kotlinx.coroutines.Job? {
        val safe = positionMs.coerceAtLeast(0L)
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        if (prefs.getLong("pos_$uri", -1L) != safe || prefs.getString(KEY_LAST, null) != uri) {
            prefs.edit().putLong("pos_$uri", safe).putString(KEY_LAST, uri).apply()
        }
        return if (forceDatabase) ioScope.launch {
            runCatching { VideoDatabase.get(this@VideoPlaybackService).videoDao()
                .updatePosition(uri, safe, System.currentTimeMillis()) }
                .onFailure { CrashLogger.record(this@VideoPlaybackService, "SAVE_POSITION", it) }
        } else null
    }

    private fun restorePosition(uri: String) {
        ioScope.launch {
            val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
            val saved = if (prefs.contains("pos_$uri")) prefs.getLong("pos_$uri", 0L) else
                runCatching { VideoDatabase.get(this@VideoPlaybackService).videoDao().byUri(uri)?.lastPositionMs ?: 0L }.getOrDefault(0L)
            withContext(Dispatchers.Main.immediate) {
                if (player.currentMediaItem?.mediaId == uri && player.currentPosition < 1_200L && saved > 1_200L) {
                    val limit = player.duration.takeIf { it > 0L }?.minus(500L)?.coerceAtLeast(0L)
                    player.seekTo(if (limit != null) saved.coerceAtMost(limit) else saved)
                }
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        persistPosition(true)
        if (!getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_AUDIO_ONLY, false)) {
            player.pause()
            player.clearMediaItems()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (destroyStarted) {
            super.onDestroy()
            return
        }
        destroyStarted = true
        handler.removeCallbacksAndMessages(null)
        val activePlayer = if (::player.isInitialized) player else null
        val activeSession = session
        session = null
        val finalSave = runCatching { if (activePlayer != null) persistPosition(true) else null }.getOrNull()
        // Do not block the service destruction callback on ExoPlayer's surface wait.
        // Save preferences/DB first, then clear the surface and release on the player looper.
        val releaseTask = Runnable {
            runCatching { activePlayer?.pause() }
            runCatching { activePlayer?.clearVideoSurface() }
            runCatching { activeSession?.release() }
            runCatching { activePlayer?.release() }
            ioScope.cancel()
        }
        if (finalSave != null) {
            finalSave.invokeOnCompletion { handler.post(releaseTask) }
        } else {
            handler.post(releaseTask)
        }
        super.onDestroy()
    }

    companion object {
        const val PREFS = "nagham_video_player_settings"
        const val KEY_LAST = "last_video_uri"
        const val KEY_SKIP = "skip_seconds"
        const val KEY_VOLUME = "volume"
        const val KEY_SPEED = "playback_speed"
        const val KEY_PITCH = "playback_pitch"
        const val KEY_AUDIO_ONLY = "audio_only"
        const val KEY_REPEAT = "repeat"
        const val KEY_SLEEP_END = "sleep_end_at"
        const val ACTION_CLOSE_VIDEO_SESSION = "com.nagham.videoplayer.CLOSE_VIDEO_SESSION"
        const val ACTION_SET_SKIP = "com.nagham.videoplayer.SET_SKIP"
        const val ACTION_SET_VOLUME = "com.nagham.videoplayer.SET_VOLUME"
        const val ACTION_SET_AUDIO_ONLY = "com.nagham.videoplayer.SET_AUDIO_ONLY"
        const val ACTION_SET_REPEAT = "com.nagham.videoplayer.SET_REPEAT"
        const val ACTION_SET_SLEEP = "com.nagham.videoplayer.SET_SLEEP"
        const val ACTION_CANCEL_SLEEP = "com.nagham.videoplayer.CANCEL_SLEEP"
        const val EXTRA_VALUE = "value"
        const val EXTRA_VALUE_FLOAT = "value_float"
        const val EXTRA_ENABLED = "enabled"
    }
}
