package com.naghambest.hd

import android.app.Application
import android.util.LruCache

import android.media.MediaMetadataRetriever

import android.content.ComponentName
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.naghambest.hd.data.AudioRepository
import com.naghambest.hd.data.AudioTrackEntity
import com.naghambest.hd.data.NaghamDatabase
import com.naghambest.hd.playback.PlaybackService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NaghamViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val repository: AudioRepository = (application as NaghamApplication).repository
    private val lastTrackPrefs: android.content.SharedPreferences = application.getSharedPreferences("nagham_prefs", android.content.Context.MODE_PRIVATE)
    private val LAST_TRACK_KEY = "last_played_uri"
    private val LAST_POS_KEY = "last_played_pos_ms"
    private val _lastSavedTrack = MutableStateFlow<AudioTrackEntity?>(null)
    val lastSavedTrack: StateFlow<AudioTrackEntity?> = _lastSavedTrack.asStateFlow()
    private val prefs = application.getSharedPreferences(PlaybackService.PREFS, 0)
    private val notificationArtworkCache = object : LruCache<String, ByteArray>(4 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = (value.size / 1024).coerceAtLeast(1)
    }

    val tracks: StateFlow<List<AudioTrackEntity>> = repository.active.stateIn(
        viewModelScope, SharingStarted.Eagerly, emptyList()
    )
    val trash: StateFlow<List<AudioTrackEntity>> = repository.trash.stateIn(
        viewModelScope, SharingStarted.Eagerly, emptyList()
    )

    private val _controller = MutableStateFlow<MediaController?>(null)
    val controller: StateFlow<MediaController?> = _controller.asStateFlow()
    private val _currentTrack = MutableStateFlow<AudioTrackEntity?>(null)
    val currentTrack: StateFlow<AudioTrackEntity?> = _currentTrack.asStateFlow()
    private val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position.asStateFlow()
    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    private val _pitchLevel = MutableStateFlow(0)
    val pitchLevel: StateFlow<Int> = _pitchLevel.asStateFlow()
    private val _speed = MutableStateFlow(1f)
    val speed: StateFlow<Float> = _speed.asStateFlow()
    private val _skipSeconds = MutableStateFlow(prefs.getInt(PlaybackService.KEY_SKIP_SECONDS, 20).coerceIn(1, 86_400))
    val skipSeconds: StateFlow<Int> = _skipSeconds.asStateFlow()
    private val _sleepEndsAt = MutableStateFlow(prefs.getLong(PlaybackService.KEY_SLEEP_END, 0L))
    val sleepEndsAt: StateFlow<Long> = _sleepEndsAt.asStateFlow()
    private val _saveMainAudioPositions = MutableStateFlow(
        prefs.getBoolean(PlaybackService.KEY_SAVE_MAIN_POSITIONS, true)
    )
    val saveMainAudioPositions: StateFlow<Boolean> = _saveMainAudioPositions.asStateFlow()
    private val _artworkPath = MutableStateFlow<String?>(lastTrackPrefs.getString("artwork_path", null))
    val artworkPath: StateFlow<String?> = _artworkPath.asStateFlow()
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()
    private val _repeatOne = MutableStateFlow(false)
    val repeatOne: StateFlow<Boolean> = _repeatOne.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    private val _isRemovingDuplicates = MutableStateFlow(false)
    val isRemovingDuplicates: StateFlow<Boolean> = _isRemovingDuplicates.asStateFlow()
    private val _openPlayerRequest = MutableStateFlow(0)
    val openPlayerRequest: StateFlow<Int> = _openPlayerRequest.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var pendingQueue: Pair<List<AudioTrackEntity>, String>? = null
    private var pollJob: Job? = null
    private var savedVolume = 1f
    private var playbackBuildJob: Job? = null
    private var audioScanJob: Job? = null
    private var playRequestVersion = 0L
    private val KEY_LAST_AUDIO_SCAN = "last_audio_scan_at"

    init {
        viewModelScope.launch {
            val savedUri = lastTrackPrefs.getString(LAST_TRACK_KEY, null)
            if (!savedUri.isNullOrBlank()) {
                tracks.collect { list ->
                    val found = list.firstOrNull { it.uri == savedUri }
                    if (found != null) {
                        val pos = lastTrackPrefs.getLong(LAST_POS_KEY, found.lastPositionMs)
                        _lastSavedTrack.value = found.copy(lastPositionMs = pos)
                    }
                }
            }
        }
        connectController()
        viewModelScope.launch {
            tracks.collect { latest ->
                if (_currentTrack.value == null) {
                    val lastUri = lastTrackPrefs.getString("last_track_uri", null)
                    _currentTrack.value = latest.firstOrNull { it.uri == lastUri }
                }
            }
        }
        pollJob = viewModelScope.launch {
            while (true) {
                val player = _controller.value
                if (player != null) {
                    _position.value = player.currentPosition.coerceAtLeast(0L)
                    _duration.value = player.duration.takeIf { it > 0L } ?: (_currentTrack.value?.durationMs ?: 0L)
                    _isPlaying.value = player.isPlaying
                    val mediaId = player.currentMediaItem?.mediaId
                    val match = tracks.value.firstOrNull { it.uri == mediaId }
                    if (match != null && match.uri != _currentTrack.value?.uri) _currentTrack.value = match
                }
                val endAt = _sleepEndsAt.value
                if (endAt > 0L && endAt <= System.currentTimeMillis()) _sleepEndsAt.value = 0L
                delay(if (_controller.value?.isPlaying == true) 1_000L else 2_500L)
            }
        }
    }

    private fun connectController() {
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(app, token).buildAsync().also { future ->
            future.addListener({
                runCatching {
                    val mediaController = future.get()
                    _controller.value = mediaController
                    applyPlaybackParameters()
                    mediaController.addListener(object : Player.Listener {
                        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                            val track = tracks.value.firstOrNull { it.uri == mediaItem?.mediaId }
                            _currentTrack.value = track
                            if (track != null) {
                                lastTrackPrefs.edit().putString("last_track_uri", track.uri).apply()
                                _position.value = mediaController.currentPosition.coerceAtLeast(0L)
                            }
                        }
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            _isPlaying.value = isPlaying
                        }
                    })
                    pendingQueue?.let { (queue, uri) ->
                        pendingQueue = null
                        playTrack(queue.firstOrNull { it.uri == uri } ?: return@addListener, queue)
                    }
                    val lastUri = lastTrackPrefs.getString("last_track_uri", null)
                    _currentTrack.value = tracks.value.firstOrNull { it.uri == mediaController.currentMediaItem?.mediaId }
                        ?: tracks.value.firstOrNull { it.uri == lastUri }
                }
            }, ContextCompat.getMainExecutor(app))
        }
    }

    fun openPlayerFromNotification() {
        _openPlayerRequest.value = _openPlayerRequest.value + 1
    }

    fun openAudio(uri: Uri) = viewModelScope.launch {
        runCatching {
            val track = tracks.value.firstOrNull { it.uri == uri.toString() }
                ?: repository.importUri(uri)
            val queue = (tracks.value + track).distinctBy { it.uri }
            playTrack(track, queue)
            _openPlayerRequest.value = _openPlayerRequest.value + 1
        }.onFailure { error ->
            _message.value = "تعذر فتح الملف الصوتي: ${error.localizedMessage ?: "تحقق من إذن الملف"}"
        }
    }

    fun refreshMetadataDates() = viewModelScope.launch(Dispatchers.IO) {
        runCatching { repository.fillMissingMetadataDates() }
            .onSuccess { count ->
                if (count > 0) withContext(Dispatchers.Main) { _message.value = "تم فحص بيانات التاريخ داخل $count ملف" }
            }
    }

    fun restore(uri: String) { viewModelScope.launch { repository.restore(uri) } }

    fun renameTrack(uri: String, newName: String) {
        val safeName = newName.trim()
        if (safeName.isBlank()) return
        viewModelScope.launch { repository.renameTrack(uri, safeName) }
    }

    fun toggleFavorite(track: AudioTrackEntity) = viewModelScope.launch {
        val newValue = !track.isFavorite
        repository.setFavorite(track.uri, newValue)
        if (_currentTrack.value?.uri == track.uri) _currentTrack.value = _currentTrack.value?.copy(isFavorite = newValue)
        if (_lastSavedTrack.value?.uri == track.uri) _lastSavedTrack.value = _lastSavedTrack.value?.copy(isFavorite = newValue)
        _message.value = if (newValue) "أضيف إلى المفضلة" else "أزيل من المفضلة"
    }

    fun deleteCurrentTrack() {
        val currentUri = _currentTrack.value?.uri ?: return
        viewModelScope.launch {
            val player = _controller.value
            if (player?.hasNextMediaItem() == true) {
                player.seekToNextMediaItem()
            } else if (player?.hasPreviousMediaItem() == true) {
                player.seekToPreviousMediaItem()
            } else {
                player?.stop()
            }
            repository.deleteTrack(currentUri)
        }
    }

    fun scanLibrary(force: Boolean = false) {
        if (audioScanJob?.isActive == true) return
        val now = System.currentTimeMillis()
        val lastScan = prefs.getLong(KEY_LAST_AUDIO_SCAN, 0L)
        if (!force && lastScan > 0L && now - lastScan < 15 * 60_000L) return
        audioScanJob = viewModelScope.launch {
            try {
                val count = withContext(Dispatchers.IO) { repository.scanDevice() }
                prefs.edit().putLong(KEY_LAST_AUDIO_SCAN, System.currentTimeMillis()).apply()
                _message.value = "تم تحديث المكتبة: $count ملف"
            } catch (e: Exception) {
                _message.value = "تعذر قراءة الملفات الصوتية: ${e.localizedMessage ?: "خطأ غير معروف"}"
            }
        }
    }

    fun importUris(uris: List<Uri>) = viewModelScope.launch {
        var imported = 0
        uris.forEach { uri -> runCatching { repository.importUri(uri); imported++ } }
        _message.value = if (imported > 0) "تم استيراد $imported ملف صوتي" else "لم يتم استيراد ملفات"
    }

    private fun savedPositionFor(track: AudioTrackEntity): Long {
        if (track.durationMs < 3_600_000L && !_saveMainAudioPositions.value) return 0L
        val key = "pos_${track.uri}"
        val stored = if (lastTrackPrefs.contains(key)) lastTrackPrefs.getLong(key, 0L)
                     else track.lastPositionMs
        val upper = if (track.durationMs > 0L) (track.durationMs - 500L).coerceAtLeast(0L)
                    else Long.MAX_VALUE
        return stored.coerceIn(0L, upper)
    }

    // Shared persistence entry point for seek bar, skip, pause and track transitions.
    private fun saveTrackPosition(uri: String, positionMs: Long) {
        val track = _currentTrack.value?.takeIf { it.uri == uri }
            ?: tracks.value.firstOrNull { it.uri == uri }
        val saveAllowed = track == null || track.durationMs >= 3_600_000L || _saveMainAudioPositions.value
        if (!saveAllowed) return
        val safe = positionMs.coerceAtLeast(0L)
        lastTrackPrefs.edit()
            .putLong("pos_$uri", safe)
            .putString(LAST_TRACK_KEY, uri)
            .putString("last_track_uri", uri)
            .putLong(LAST_POS_KEY, safe)
            .apply()

        if (_currentTrack.value?.uri == uri) {
            _position.value = safe
            _currentTrack.value = _currentTrack.value?.copy(lastPositionMs = safe)
        }
        if (_lastSavedTrack.value?.uri == uri) {
            _lastSavedTrack.value = _lastSavedTrack.value?.copy(lastPositionMs = safe)
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.updatePosition(uri, safe) }
        }
    }

    fun setSaveMainAudioPositions(enabled: Boolean) {
        _saveMainAudioPositions.value = enabled
        prefs.edit().putBoolean(PlaybackService.KEY_SAVE_MAIN_POSITIONS, enabled).apply()
        if (!enabled) {
            val editor = lastTrackPrefs.edit()
            tracks.value.filter { it.durationMs < 3_600_000L }
                .forEach { editor.remove("pos_${it.uri}") }
            val current = _currentTrack.value
            val last = _lastSavedTrack.value
            if (current != null && current.durationMs < 3_600_000L) {
                _currentTrack.value = current.copy(lastPositionMs = 0L)
            }
            if (last != null && last.durationMs < 3_600_000L) {
                _lastSavedTrack.value = last.copy(lastPositionMs = 0L)
            }
            val storedLastUri = lastTrackPrefs.getString(LAST_TRACK_KEY, null)
            val storedLastTrack = tracks.value.firstOrNull { it.uri == storedLastUri }
            if (storedLastTrack != null && storedLastTrack.durationMs < 3_600_000L) {
                editor.putLong(LAST_POS_KEY, 0L)
            }
            editor.apply()
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { repository.clearMainTrackPositions() }
            }
        }
    }

    fun playTrack(track: AudioTrackEntity, queue: List<AudioTrackEntity> = tracks.value) {
        val controller = _controller.value
        val playable = (queue.filterNot { it.isTrashed } + track).distinctBy { it.uri }
        if (playable.isEmpty()) return

        if (controller == null) {
            pendingQueue = playable to track.uri
            val start = savedPositionFor(track)
            lastTrackPrefs.edit()
                .putString(LAST_TRACK_KEY, track.uri)
                .putString("last_track_uri", track.uri)
                .putLong(LAST_POS_KEY, start)
                .apply()
            _lastSavedTrack.value = track.copy(lastPositionMs = start)
            return
        }

        _currentTrack.value?.let { previous ->
            if (previous.uri != track.uri) saveTrackPosition(previous.uri, controller.currentPosition)
        }

        val startPosition = savedPositionFor(track)
        val targetIndex = playable.indexOfFirst { it.uri == track.uri }
        if (targetIndex < 0) return
        val windowStart = (targetIndex - 24).coerceAtLeast(0)
        val windowItems = playable.drop(windowStart).take(56)
        val windowIndex = targetIndex - windowStart
        val request = ++playRequestVersion
        playbackBuildJob?.cancel()
        playbackBuildJob = viewModelScope.launch {
            val artworkUri = withContext(Dispatchers.IO) {
                _artworkPath.value?.let { path ->
                    runCatching {
                        androidx.core.content.FileProvider.getUriForFile(
                            app, "${app.packageName}.fileprovider", java.io.File(path)
                        )
                    }.getOrNull()
                }
            }
            val embeddedArtwork = if (artworkUri == null) {
                withContext(Dispatchers.IO) {
                    notificationArtworkCache.get(track.uri) ?: run {
                        val retriever = MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(app, Uri.parse(track.uri))
                            retriever.embeddedPicture?.takeIf { it.isNotEmpty() && it.size <= 2_500_000 }
                                ?.also { notificationArtworkCache.put(track.uri, it) }
                        } catch (_: Exception) {
                            null
                        } finally {
                            runCatching { retriever.release() }
                        }
                    }
                }
            } else null
            val mediaItems = withContext(Dispatchers.Default) {
                windowItems.map { item ->
                    val metadata = MediaMetadata.Builder()
                        .setTitle(item.title)
                        .setArtist("نغم الأفضل")
                        .apply {
                            if (item.uri == track.uri) {
                                if (artworkUri != null) setArtworkUri(artworkUri)
                                else embeddedArtwork?.let { setArtworkData(it, 3) }
                            }
                        }
                        .build()
                    MediaItem.Builder()
                        .setMediaId(item.uri)
                        .setUri(Uri.parse(item.uri))
                        .setMediaMetadata(metadata)
                        .build()
                }
            }
            if (request != playRequestVersion || _controller.value !== controller) return@launch
            _currentTrack.value = track
            _position.value = startPosition
            _duration.value = track.durationMs
            _lastSavedTrack.value = track.copy(lastPositionMs = startPosition)
            lastTrackPrefs.edit()
                .putString(LAST_TRACK_KEY, track.uri)
                .putString("last_track_uri", track.uri)
                .putLong(LAST_POS_KEY, startPosition)
                .apply()
            controller.setMediaItems(mediaItems, windowIndex, startPosition)
            controller.prepare()
            controller.play()
        }
    }

    fun togglePlayPause() {
        val player = _controller.value ?: return
        if (player.isPlaying) {
            _currentTrack.value?.let { saveTrackPosition(it.uri, player.currentPosition) }
            player.pause()
        } else {
            if (player.mediaItemCount == 0) {
                val savedUri = _currentTrack.value?.uri
                    ?: lastTrackPrefs.getString(LAST_TRACK_KEY, null)
                    ?: lastTrackPrefs.getString("last_track_uri", null)
                val remembered = savedUri?.let { id -> tracks.value.firstOrNull { it.uri == id } }
                    ?: if (savedUri.isNullOrBlank()) tracks.value.firstOrNull() else null
                if (remembered != null) playTrack(remembered, tracks.value)
                else _message.value = "المقطع الصوتي المحفوظ لم يعد موجوداً في المكتبة"
            } else player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val player = _controller.value ?: return
        val max = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = positionMs.coerceIn(0L, max)
        player.seekTo(target)
        _currentTrack.value?.let { saveTrackPosition(it.uri, target) }
    }

    fun seekBy(seconds: Int) {
        val player = _controller.value ?: return
        val max = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (player.currentPosition + seconds.toLong() * 1_000L).coerceIn(0L, max)
        player.seekTo(target)
        _currentTrack.value?.let { saveTrackPosition(it.uri, target) }
    }

    fun next(queue: List<AudioTrackEntity> = tracks.value) {
        val player = _controller.value ?: return
        val active = queue.filterNot { it.isTrashed }
        val current = _currentTrack.value
        if (current != null) saveTrackPosition(current.uri, player.currentPosition)
        if (active.isEmpty()) {
            if (player.hasNextMediaItem()) player.seekToNextMediaItem()
            return
        }
        val index = active.indexOfFirst { it.uri == current?.uri }
        val nextIndex = if (index < 0) 0 else (index + 1) % active.size
        playTrack(active[nextIndex], active)
    }

    fun previous(queue: List<AudioTrackEntity> = tracks.value) {
        val player = _controller.value ?: return
        val active = queue.filterNot { it.isTrashed }
        val current = _currentTrack.value
        if (current != null) saveTrackPosition(current.uri, player.currentPosition)
        if (active.isEmpty()) {
            if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
            return
        }
        val index = active.indexOfFirst { it.uri == current?.uri }
        val previousIndex = if (index <= 0) active.lastIndex else index - 1
        if (previousIndex >= 0 && previousIndex < active.size) {
            playTrack(active[previousIndex], active)
        }
    }

    fun nextFrom(uri: String, queue: List<AudioTrackEntity>) {
        val active = queue.filterNot { it.isTrashed }
        if (active.isEmpty()) return
        val index = active.indexOfFirst { it.uri == uri }
        val target = if (index < 0) 0 else (index + 1) % active.size
        playTrack(active[target], active)
    }

    fun previousFrom(uri: String, queue: List<AudioTrackEntity>) {
        val active = queue.filterNot { it.isTrashed }
        if (active.isEmpty()) return
        val index = active.indexOfFirst { it.uri == uri }
        val target = if (index <= 0) active.lastIndex else index - 1
        playTrack(active[target], active)
    }

    fun toggleRepeat() {
        val enabled = !_repeatOne.value
        _repeatOne.value = enabled
        _controller.value?.repeatMode = if (enabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    fun setPitch(level: Int) {
        val safeLevel = level.coerceIn(-2, 2)
        _pitchLevel.value = safeLevel
        applyPlaybackParameters()
    }

    fun setSpeed(speed: Float) {
        _speed.value = speed.coerceIn(0.75f, 1.50f)
        applyPlaybackParameters()
    }

    private fun applyPlaybackParameters() {
        val semitones = _pitchLevel.value.toFloat()
        val pitch = Math.pow(2.0, semitones.toDouble() / 12.0).toFloat()
        _controller.value?.setPlaybackParameters(PlaybackParameters(_speed.value, pitch))
    }

    fun setSkipSeconds(seconds: Int) {
        val value = seconds.coerceIn(1, 86_400)
        _skipSeconds.value = value
        prefs.edit().putInt(PlaybackService.KEY_SKIP_SECONDS, value).apply()
        runCatching {
            app.startService(
                Intent(app, PlaybackService::class.java)
                    .setAction(PlaybackService.ACTION_SET_SKIP)
                    .putExtra(PlaybackService.EXTRA_SECONDS, value)
            )
        }.onFailure { _message.value = "تعذر تطبيق مدة التقديم والرجوع" }
    }

    fun setSleepTimer(minutes: Int) {
        if (minutes <= 0) return cancelSleepTimer()
        val safeMinutes = minutes.coerceAtMost(1_440)
        val endAt = System.currentTimeMillis() + safeMinutes * 60_000L
        _sleepEndsAt.value = endAt
        prefs.edit().putLong(PlaybackService.KEY_SLEEP_END, endAt).apply()
        runCatching {
            app.startService(
                Intent(app, PlaybackService::class.java)
                    .setAction(PlaybackService.ACTION_SET_SLEEP)
                    .putExtra(PlaybackService.EXTRA_MINUTES, safeMinutes)
            )
        }.onFailure {
            _sleepEndsAt.value = 0L
            prefs.edit().remove(PlaybackService.KEY_SLEEP_END).apply()
            _message.value = "تعذر تفعيل مؤقت النوم"
        }
    }

    fun cancelSleepTimer() {
        _sleepEndsAt.value = 0L
        prefs.edit().remove(PlaybackService.KEY_SLEEP_END).apply()
        runCatching {
            app.startService(
                Intent(app, PlaybackService::class.java).setAction(PlaybackService.ACTION_CANCEL_SLEEP)
            )
        }
    }

    fun toggleMute() {
        val player = _controller.value ?: return
        if (_muted.value) {
            player.volume = savedVolume
            _muted.value = false
        } else {
            savedVolume = player.volume
            player.volume = 0f
            _muted.value = true
        }
    }

    fun saveArtwork(uri: Uri) = viewModelScope.launch {
        repository.saveArtwork(uri)?.let {
            _artworkPath.value = it
            lastTrackPrefs.edit().putString("artwork_path", it).apply()
            _message.value = "تم حفظ صورة واجهة المشغل على الجهاز"
        } ?: run { _message.value = "تعذر حفظ الصورة" }
    }

    fun clearArtwork() {
        _artworkPath.value = null
        lastTrackPrefs.edit().remove("artwork_path").apply()
        runCatching { java.io.File(app.filesDir, "player-artwork.jpg").delete() }
        _message.value = "تمت إزالة صورة الغلاف"
    }

    fun trashTrack(track: AudioTrackEntity) = viewModelScope.launch {
        if (_currentTrack.value?.uri == track.uri) {
            _currentTrack.value = null
            _isPlaying.value = false
        }
        repository.trash(track)
        _message.value = "تم نقل المقطع إلى السلة"
    }

    fun removeDuplicates() = viewModelScope.launch {
        if (_isRemovingDuplicates.value) return@launch
        _isRemovingDuplicates.value = true
        try {
            val count = withContext(Dispatchers.IO) { repository.removeDuplicates() }
            _message.value = if (count > 0) {
                "تم نقل $count ملف مكرر مطابق تماماً إلى السلة"
            } else "لم يتم العثور على ملفات مكررة متطابقة"
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _message.value = "تعذر فحص المكررات: ${error.localizedMessage ?: "خطأ غير معروف"}"
        } finally {
            _isRemovingDuplicates.value = false
        }
    }

    fun trashAll() = viewModelScope.launch {
        repository.trashAll()
        _message.value = "تم نقل جميع ملفات المكتبة إلى السلة"
    }

    fun restoreTrack(track: AudioTrackEntity) = viewModelScope.launch {
        repository.restore(track.uri)
        _message.value = "تمت استعادة ${track.title}"
    }

    fun deleteForever(track: AudioTrackEntity, requestConsent: (IntentSender) -> Unit) = viewModelScope.launch {
        when (val result = repository.deleteForever(track.uri)) {
            AudioRepository.DeleteResult.Deleted -> _message.value = "تم حذف الملف نهائياً من الهاتف"
            is AudioRepository.DeleteResult.NeedsConsent -> requestConsent(result.sender)
            is AudioRepository.DeleteResult.Failed -> _message.value = result.reason
        }
    }

    fun completePermanentDelete(track: AudioTrackEntity) = viewModelScope.launch {
        repository.completePermanentDelete(track.uri)
        _message.value = "تم حذف سجل الملف نهائياً بعد موافقة النظام"
    }

    fun emptyTrash(requestConsent: (IntentSender, List<String>) -> Unit) = viewModelScope.launch {
        when (val result = repository.emptyTrash()) {
            is AudioRepository.EmptyTrashResult.NeedsConsent -> requestConsent(result.sender, result.uris)
            is AudioRepository.EmptyTrashResult.Finished -> {
                _message.value = if (result.retainedCount == 0) {
                    "تم حذف ${result.deletedCount} ملفاً نهائياً من الهاتف"
                } else {
                    "حُذف ${result.deletedCount} ملفاً، وبقي ${result.retainedCount} ملف لتعذر إذن مزود الملفات"
                }
            }
        }
    }

    fun completeBulkPermanentDelete(uris: List<String>) = viewModelScope.launch {
        repository.completePermanentDeleteMany(uris)
        _message.value = "تم حذف ${uris.size} ملفاً نهائياً بعد موافقة النظام"
    }

    fun shareCurrentFile() {
        val track = _currentTrack.value ?: return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "audio/*"
            putExtra(Intent.EXTRA_STREAM, Uri.parse(track.uri))
            putExtra(Intent.EXTRA_SUBJECT, track.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(Intent.createChooser(send, "مشاركة الملف الصوتي").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { _message.value = "تعذرت مشاركة الملف" }
    }

    fun clearMessage() { _message.value = null }
    fun showMessage(msg: String) { _message.value = msg }

    override fun onCleared() {
        val player = _controller.value
        val current = _currentTrack.value
        if (player != null && current != null) saveTrackPosition(current.uri, player.currentPosition)
        playbackBuildJob?.cancel()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        pollJob?.cancel()
        super.onCleared()
    }
}
