package com.naghambest.hd.playback

import android.content.Intent
import android.app.PendingIntent
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.naghambest.hd.data.NaghamDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var player: ExoPlayer
    private var mediaSession: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var sleepEndsAt = 0L
    private var savedVolume = 1f
    private var headsetTapCount = 0
    private var lastDbPositionUri: String? = null
    private var lastDbPositionMs: Long = -1L
    private var lastDbPositionAtMs: Long = 0L
    private val headsetTapAction = Runnable {
        when (headsetTapCount) {
            1 -> if (player.isPlaying) player.pause() else player.play()
            2 -> if (player.hasNextMediaItem()) player.seekToNextMediaItem()
            3 -> {
                saveCurrentPosition()
                if (player.hasPreviousMediaItem()) {
                    player.seekToPreviousMediaItem()
                } else {
                    val count = player.mediaItemCount
                    if (count > 0) player.seekTo(count - 1, C.TIME_UNSET)
                }
            }
        }
        headsetTapCount = 0
    }

    private val persistPosition = object : Runnable {
        override fun run() {
            if (player.isPlaying) saveCurrentPosition()
            handler.postDelayed(this, 5_000L)
        }
    }

    private val sleepTick = object : Runnable {
        override fun run() {
            if (sleepEndsAt <= 0L) return
            val left = sleepEndsAt - System.currentTimeMillis()
            if (left <= 0L) {
                player.volume = 0f
                saveCurrentPosition()
                player.pause()
                player.volume = savedVolume
                sleepEndsAt = 0L
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(KEY_SLEEP_END).apply()
                return
            }
            if (left <= 5_000L) player.volume = (savedVolume * left / 5_000f).coerceIn(0f, savedVolume)
            handler.postDelayed(this, 250L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val skipMs = prefs.getInt(KEY_SKIP_SECONDS, 20).coerceIn(1, 86_400) * 1_000L
        player = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(skipMs)
            .setSeekForwardIncrementMs(skipMs)
            .build()
        // Keep the Previous command targeting the previous queued track at any playback position.
        player.setMaxSeekToPreviousPositionMs(Long.MAX_VALUE)
        player.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            true
        )
        player.setWakeMode(C.WAKE_MODE_LOCAL)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) saveCurrentPosition()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                val oldId = oldPosition.mediaItem?.mediaId
                val newId = newPosition.mediaItem?.mediaId
                if (oldId != null && oldId != newId) {
                    persistPosition(oldId, oldPosition.positionMs)
                } else if (newId != null && reason == Player.DISCONTINUITY_REASON_SEEK) {
                    persistPosition(newId, newPosition.positionMs, allowZero = newPosition.positionMs == 0L)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId ?: return
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                    // Clear the saved offset immediately so pause/exit at the loop boundary stays at zero.
                    persistPosition(id, 0L, allowZero = true)
                } else {
                    restorePosition(id)
                }
            }
        })
        val activityIntent = Intent(this, com.naghambest.hd.MainActivity::class.java).apply {
            putExtra("nagham_open_player", true)
            putExtra("nagham_destination", "player")
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val sessionActivity = PendingIntent.getActivity(this, 8103, activityIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        mediaSession = MediaSession.Builder(this, player)
            .setId("nagham_music_session")
            .setSessionActivity(sessionActivity)
            .setCallback(object : MediaSession.Callback {
                override fun onMediaButtonEvent(
                    session: MediaSession,
                    controllerInfo: MediaSession.ControllerInfo,
                    intent: Intent
                ): Boolean {
                    val event = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
                    val supported = event.keyCode in setOf(
                        KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                        KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE
                    )
                    if (!supported) return false
                    if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return true
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                            headsetTapCount = (headsetTapCount + 1).coerceAtMost(3)
                            handler.removeCallbacks(headsetTapAction)
                            handler.postDelayed(headsetTapAction, 420L)
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_NEXT -> { player.seekToNextMediaItem(); return true }
                        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                            if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
                            else restartCurrentTrackFromBeginning()
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PLAY -> { player.play(); return true }
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> { player.pause(); return true }
                    }
                    return false
                }
            })
            .build()
        handler.post(persistPosition)

        sleepEndsAt = prefs.getLong(KEY_SLEEP_END, 0L)
        if (sleepEndsAt > System.currentTimeMillis()) handler.post(sleepTick)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SET_SLEEP -> setSleepTimer(intent.getIntExtra(EXTRA_MINUTES, 0))
            ACTION_CANCEL_SLEEP -> cancelSleepTimer()
            ACTION_SET_SKIP -> {
                val seconds = intent.getIntExtra(EXTRA_SECONDS, 20).coerceIn(1, 86_400)
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_SKIP_SECONDS, seconds).apply()
                player.setSeekBackIncrementMs(seconds * 1_000L)
                player.setSeekForwardIncrementMs(seconds * 1_000L)
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun setSleepTimer(minutes: Int) {
        handler.removeCallbacks(sleepTick)
        if (minutes <= 0) return cancelSleepTimer()
        savedVolume = player.volume.coerceIn(0f, 1f)
        sleepEndsAt = System.currentTimeMillis() + minutes * 60_000L
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putLong(KEY_SLEEP_END, sleepEndsAt).apply()
        handler.post(sleepTick)
    }

    private fun cancelSleepTimer() {
        handler.removeCallbacks(sleepTick)
        sleepEndsAt = 0L
        player.volume = savedVolume
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(KEY_SLEEP_END).apply()
    }

    private fun persistPosition(mediaId: String, positionMs: Long, allowZero: Boolean = false, forceDatabase: Boolean = false): Job {
        return serviceScope.launch {
            runCatching {
                val dao = NaghamDatabase.get(this@PlaybackService).audioDao()
                val track = dao.byUri(mediaId)
                val saveMain = getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getBoolean(KEY_SAVE_MAIN_POSITIONS, true)
                val isSummary = (track?.durationMs ?: 0L) >= ONE_HOUR_MS
                val positionPrefs = getSharedPreferences(POSITION_PREFS, MODE_PRIVATE)

                if (!saveMain && !isSummary) {
                    positionPrefs.edit().remove("pos_$mediaId").apply()
                    if ((track?.lastPositionMs ?: 0L) != 0L) dao.updatePosition(mediaId, 0L)
                    return@runCatching
                }

                val safe = positionMs.coerceAtLeast(0L)
                val prevSaved = positionPrefs.getLong("pos_$mediaId", 0L)
                val finalPos = if (!allowZero && safe == 0L && prevSaved > 1_500L) prevSaved else safe
                if (finalPos != prevSaved || positionPrefs.getString("last_track_uri", null) != mediaId) {
                    positionPrefs.edit()
                        .putLong("pos_$mediaId", finalPos)
                        .putString("last_played_uri", mediaId)
                        .putString("last_track_uri", mediaId)
                        .putLong("last_played_pos_ms", finalPos)
                        .apply()
                }

                val shouldWriteDatabase = synchronized(this@PlaybackService) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    val write = forceDatabase || allowZero || mediaId != lastDbPositionUri ||
                        kotlin.math.abs(finalPos - lastDbPositionMs) >= 12_000L ||
                        now - lastDbPositionAtMs >= 20_000L
                    if (write) {
                        lastDbPositionUri = mediaId
                        lastDbPositionMs = finalPos
                        lastDbPositionAtMs = now
                    }
                    write
                }
                if (shouldWriteDatabase) {
                    val dbPos = track?.lastPositionMs ?: 0L
                    val dbFinal = if (!allowZero && finalPos == 0L && dbPos > 1_500L) dbPos else finalPos
                    if (dbFinal != dbPos) dao.updatePosition(mediaId, dbFinal)
                }
            }
        }
    }

    private fun restartCurrentTrackFromBeginning() {
        val id = player.currentMediaItem?.mediaId ?: return
        // Explicit user action: clear the remembered offset before seeking so the zero is not rejected as stale.
        val prefs = getSharedPreferences(POSITION_PREFS, MODE_PRIVATE)
        prefs.edit()
            .putLong("pos_$id", 0L)
            .putString("last_played_uri", id)
            .putString("last_track_uri", id)
            .putLong("last_played_pos_ms", 0L)
            .apply()
        player.seekTo(0L)
        serviceScope.launch {
            runCatching { NaghamDatabase.get(this@PlaybackService).audioDao().updatePosition(id, 0L) }
        }
    }

    private fun saveCurrentPosition(forceDatabase: Boolean = false): Job? {
        val id = player.currentMediaItem?.mediaId ?: return null
        return persistPosition(id, player.currentPosition, forceDatabase = forceDatabase)
    }

    private fun restorePosition(mediaId: String) {
        serviceScope.launch {
            val prefs = getSharedPreferences(POSITION_PREFS, MODE_PRIVATE)
            val dao = NaghamDatabase.get(this@PlaybackService).audioDao()
            val track = runCatching { dao.byUri(mediaId) }.getOrNull()
            val saveMain = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(KEY_SAVE_MAIN_POSITIONS, true)
            val shouldRestore = saveMain || (track?.durationMs ?: 0L) >= ONE_HOUR_MS
            val saved = if (!shouldRestore) {
                prefs.edit().remove("pos_$mediaId").apply()
                if ((track?.lastPositionMs ?: 0L) != 0L) runCatching { dao.updatePosition(mediaId, 0L) }
                0L
            } else if (prefs.contains("pos_$mediaId")) {
                prefs.getLong("pos_$mediaId", 0L)
            } else {
                track?.lastPositionMs ?: 0L
            }.coerceAtLeast(0L)

            withContext(Dispatchers.Main.immediate) {
                if (player.currentMediaItem?.mediaId == mediaId) {
                    if (player.currentPosition < 1_200L && saved > 1_200L) {
                        val duration = player.duration
                        val target = if (duration > 0L) saved.coerceAtMost((duration - 500L).coerceAtLeast(0L)) else saved
                        player.seekTo(target)
                    }
                    // Update last-played metadata after an external/headset track transition too.
                    persistPosition(mediaId, player.currentPosition)
                }
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveCurrentPosition(forceDatabase = true)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        val finalSave = saveCurrentPosition(forceDatabase = true)
        mediaSession?.run {
            player.release()
            release()
        } ?: player.release()
        finalSave?.invokeOnCompletion { serviceScope.cancel() } ?: serviceScope.cancel()
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_SET_SLEEP = "com.naghambest.hd.action.SET_SLEEP"
        const val ACTION_CANCEL_SLEEP = "com.naghambest.hd.action.CANCEL_SLEEP"
        const val ACTION_SET_SKIP = "com.naghambest.hd.action.SET_SKIP"
        const val EXTRA_MINUTES = "minutes"
        const val EXTRA_SECONDS = "seconds"
        const val PREFS = "nagham_preferences"
        const val POSITION_PREFS = "nagham_prefs"
        const val KEY_SKIP_SECONDS = "skip_seconds"
        const val KEY_SLEEP_END = "sleep_end"
        const val KEY_SAVE_MAIN_POSITIONS = "save_main_audio_positions"
        private const val ONE_HOUR_MS = 3_600_000L
    }
}
