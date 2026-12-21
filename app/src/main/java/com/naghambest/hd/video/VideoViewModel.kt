package com.naghambest.hd.video

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.naghambest.hd.video.data.VideoDatabase
import com.naghambest.hd.video.data.VideoRepository
import com.naghambest.hd.video.data.VideoTrackEntity
import com.naghambest.hd.video.playback.VideoPlaybackService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

@OptIn(androidx.media3.common.util.UnstableApi::class)
class VideoViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val db = VideoDatabase.get(application)
    private val repository = VideoRepository(application, db.videoDao())
    private val prefs = application.getSharedPreferences("nagham_video_preferences", 0)

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val videos: StateFlow<List<VideoTrackEntity>> = repository.active
        .map { source ->
            withContext(Dispatchers.Default) {
                source.map { item ->
                    val position = prefs.getLong("pos_${item.uri}", item.lastPositionMs).coerceAtLeast(0L)
                    if (position == item.lastPositionMs) item else item.copy(lastPositionMs = position)
                }
            }
        }
        .catch { error ->
            _message.value = "تعذر تحميل فهرس الفيديو: ${error.localizedMessage ?: "خطأ في قاعدة البيانات"}"
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val trash: StateFlow<List<VideoTrackEntity>> = repository.trash
        .catch { error ->
            _message.value = "تعذر قراءة سلة الفيديو: ${error.localizedMessage ?: "خطأ غير معروف"}"
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val folders = videos
        .map { source ->
            withContext(Dispatchers.Default) { com.naghambest.hd.video.data.VideoGrouping.buildFolders(source) }
        }
        .catch { error ->
            _message.value = "تعذر تجميع مجلدات الفيديو: ${error.localizedMessage ?: "خطأ غير معروف"}"
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _controller = MutableStateFlow<MediaController?>(null)
    val controller: StateFlow<MediaController?> = _controller.asStateFlow()
    private val _currentVideo = MutableStateFlow<VideoTrackEntity?>(null)
    val currentVideo: StateFlow<VideoTrackEntity?> = _currentVideo.asStateFlow()
    private val _lastVideoUri = MutableStateFlow(prefs.getString(KEY_LAST_VIDEO, null))
    val lastVideoUri: StateFlow<String?> = _lastVideoUri.asStateFlow()
    private val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position.asStateFlow()
    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _speed = MutableStateFlow(prefs.getFloat(KEY_SPEED, 1f).coerceIn(0.5f, 2f))
    val speed: StateFlow<Float> = _speed.asStateFlow()
    private val _pitch = MutableStateFlow(prefs.getInt(KEY_PITCH, 0).coerceIn(-6, 6))
    val pitch: StateFlow<Int> = _pitch.asStateFlow()
    private val _skipSeconds = MutableStateFlow(prefs.getInt(KEY_SKIP, 20).coerceIn(1, 600))
    val skipSeconds: StateFlow<Int> = _skipSeconds.asStateFlow()
    private val _volume = MutableStateFlow(prefs.getFloat(KEY_VOLUME, 1f).coerceIn(0f, 1f))
    val volume: StateFlow<Float> = _volume.asStateFlow()
    private val _audioOnly = MutableStateFlow(prefs.getBoolean(KEY_AUDIO_ONLY, false))
    val audioOnly: StateFlow<Boolean> = _audioOnly.asStateFlow()
    private val _repeat = MutableStateFlow(prefs.getBoolean(KEY_REPEAT, false))
    val repeat: StateFlow<Boolean> = _repeat.asStateFlow()
    private val _sleepEndAt = MutableStateFlow(prefs.getLong(KEY_SLEEP_END, 0L))
    val sleepEndAt: StateFlow<Long> = _sleepEndAt.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var pendingStart: Pair<List<VideoTrackEntity>, String>? = null
    private var activeQueue: List<VideoTrackEntity> = emptyList()
    private var pollJob: Job? = null
    private var playbackBuildJob: Job? = null
    private var playRequestVersion = 0L

    init {
        // Do not create an ExoPlayer/MediaSession just to browse the video library.
        // The dedicated playback service is connected only after the user chooses a video.
        pollJob = viewModelScope.launch {
            while (true) {
                val player = _controller.value
                if (player != null && player.currentMediaItem != null) {
                    val id = player.currentMediaItem?.mediaId
                    if (id != null && id != _currentVideo.value?.uri) {
                        _currentVideo.value = videos.value.firstOrNull { it.uri == id }
                    }
                    _position.value = player.currentPosition.coerceAtLeast(0L)
                    _duration.value = player.duration.takeIf { it > 0L } ?: (_currentVideo.value?.durationMs ?: 0L)
                    _isPlaying.value = player.isPlaying
                }
                delay(if (_controller.value?.isPlaying == true) 1_000L else 2_500L)
            }
        }
    }

    private var controllerConnecting = false

    private fun connectController() {
        if (_controller.value != null || controllerConnecting) return
        controllerConnecting = true
        val token = SessionToken(app, ComponentName(app, VideoPlaybackService::class.java))
        val future = runCatching { MediaController.Builder(app, token).buildAsync() }
            .getOrElse { error ->
                controllerConnecting = false
                _message.value = "تعذر تهيئة خدمة الفيديو: ${error.localizedMessage ?: "خطأ غير معروف"}"
                return
            }
        controllerFuture = future
        future.addListener({
            val mediaController = runCatching { future.get() }.getOrElse { error ->
                controllerConnecting = false
                controllerFuture = null
                _message.value = "تعذر الاتصال بمشغل الفيديو: ${error.localizedMessage ?: "خطأ غير معروف"}"
                return@addListener
            }
            controllerConnecting = false
            runCatching {
                _controller.value = mediaController
                mediaController.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        _isPlaying.value = isPlaying
                        if (!isPlaying) saveCurrentPosition()
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        _isPlaying.value = false
                        _message.value = "تعذر تشغيل هذا الفيديو: ${error.errorCodeName}"
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        val uri = mediaItem?.mediaId ?: return
                        _currentVideo.value = videos.value.firstOrNull { it.uri == uri }
                        _currentVideo.value?.let { item ->
                            _lastVideoUri.value = item.uri
                            prefs.edit().putString(KEY_LAST_VIDEO, item.uri).apply()
                        }
                        _position.value = mediaController.currentPosition.coerceAtLeast(0L)
                    }
                })
                applyPlaybackSettings()
                pendingStart?.let { (queue, uri) ->
                    pendingStart = null
                    queue.firstOrNull { it.uri == uri }?.let { playVideo(it, queue) }
                }
                mediaController.currentMediaItem?.mediaId?.let { id ->
                    _currentVideo.value = videos.value.firstOrNull { it.uri == id }
                }
            }.onFailure { error ->
                _message.value = "تعذر تجهيز جلسة الفيديو: ${error.localizedMessage ?: "خطأ غير معروف"}"
            }
        }, ContextCompat.getMainExecutor(app))
    }

    fun scanLibrary(force: Boolean = false) = viewModelScope.launch {
        if (_busy.value) return@launch
        val now = System.currentTimeMillis()
        val lastScan = prefs.getLong(KEY_LAST_SCAN, 0L)
        // Opening the section again should not rescan the entire phone each time.
        // The refresh button explicitly bypasses this short cache.
        if (!force && lastScan > 0L && now - lastScan in 0L until SCAN_CACHE_MS) return@launch
        _busy.value = true
        try {
            val count = withContext(Dispatchers.IO) { repository.scanDevice() }
            prefs.edit().putLong(KEY_LAST_SCAN, System.currentTimeMillis()).apply()
            _message.value = "تم تحديث مكتبة الفيديو: $count ملف"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: SecurityException) {
            _message.value = "اسمح لنغم بالوصول إلى الفيديوهات من إعدادات أندرويد"
        } catch (error: Exception) {
            _message.value = "تعذر فحص الفيديوهات: ${error.localizedMessage ?: "خطأ غير معروف"}"
        } finally {
            _busy.value = false
        }
    }

    fun playVideo(item: VideoTrackEntity, queue: List<VideoTrackEntity> = videos.value) {
        // Retain the complete logical queue for next/previous, but give Media3 a bounded window.
        val candidates = (queue.filterNot { it.isTrashed } + item).distinctBy { it.uri }
        val selectedIndex = candidates.indexOfFirst { it.uri == item.uri }
        if (selectedIndex < 0) return
        activeQueue = candidates
        val windowStart = (selectedIndex - MAX_QUEUE_BEFORE).coerceAtLeast(0)
        val playable = candidates.drop(windowStart).take(MAX_QUEUE_ITEMS)
        val mediaIndex = selectedIndex - windowStart
        val player = _controller.value
        if (player == null) {
            pendingStart = candidates to item.uri
            _currentVideo.value = item
            _lastVideoUri.value = item.uri
            prefs.edit().putString(KEY_LAST_VIDEO, item.uri).apply()
            connectController()
            return
        }
        val request = ++playRequestVersion
        playbackBuildJob?.cancel()
        _currentVideo.value = item
        _lastVideoUri.value = item.uri
        prefs.edit().putString(KEY_LAST_VIDEO, item.uri).apply()
        playbackBuildJob = viewModelScope.launch {
            try {
                val savedPosition = prefs.getLong("pos_${item.uri}", item.lastPositionMs).coerceAtLeast(0L)
                val mediaItems = withContext(Dispatchers.Default) {
                    playable.map { video ->
                        val metadata = MediaMetadata.Builder().setTitle(video.title).setArtist("نغم الأفضل · فيديو").build()
                        MediaItem.Builder().setMediaId(video.uri).setUri(Uri.parse(video.uri)).setMediaMetadata(metadata).build()
                    }
                }
                if (request != playRequestVersion || _controller.value !== player) return@launch
                _position.value = savedPosition
                _duration.value = item.durationMs.coerceAtLeast(0L)
                player.setMediaItems(mediaItems, mediaIndex, savedPosition)
                player.prepare()
                player.play()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _isPlaying.value = false
                _message.value = "تعذر فتح الفيديو: ${error.localizedMessage ?: error.javaClass.simpleName}"
            }
        }
    }

    fun previousVideo() {
        val queue = activeQueue.ifEmpty { videos.value }
        val index = queue.indexOfFirst { it.uri == _currentVideo.value?.uri }
        if (index > 0) playVideo(queue[index - 1], queue)
        else seekTo(0L)
    }

    fun nextVideo() {
        val queue = activeQueue.ifEmpty { videos.value }
        val index = queue.indexOfFirst { it.uri == _currentVideo.value?.uri }
        if (index >= 0 && index < queue.lastIndex) playVideo(queue[index + 1], queue)
        else _message.value = "وصلت إلى آخر فيديو في هذه القائمة"
    }

    fun reportMissingVideoPermission() {
        _message.value = "امنح نغم إذن الوصول إلى جميع الفيديوهات، وليس الصور/الفيديوهات المحددة فقط"
    }

    fun resumeLastVideo(): Boolean {
        val item = videos.value.firstOrNull { it.uri == _lastVideoUri.value } ?: return false
        playVideo(item)
        return true
    }

    fun togglePlayPause() {
        val player = _controller.value ?: return
        if (player.isPlaying) {
            saveCurrentPosition()
            player.pause()
        } else {
            if (player.mediaItemCount == 0) resumeLastVideo() else player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val player = _controller.value ?: return
        val max = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = positionMs.coerceIn(0L, max)
        player.seekTo(target)
        _position.value = target
        saveCurrentPosition(target)
    }

    fun seekBy(seconds: Int) {
        val player = _controller.value ?: return
        val max = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        seekTo((player.currentPosition + seconds.toLong() * 1_000L).coerceIn(0L, max))
    }

    private fun saveCurrentPosition(overridePosition: Long? = null) {
        val id = _controller.value?.currentMediaItem?.mediaId ?: _currentVideo.value?.uri ?: return
        val position = (overridePosition ?: _controller.value?.currentPosition ?: _position.value).coerceAtLeast(0L)
        prefs.edit().putLong("pos_$id", position).putString(KEY_LAST_VIDEO, id).apply()
        viewModelScope.launch(Dispatchers.IO) { runCatching { repository.updatePosition(id, position) } }
    }

    fun setSpeed(value: Float) {
        _speed.value = value.coerceIn(0.5f, 2f)
        prefs.edit().putFloat(KEY_SPEED, _speed.value).apply()
        applyPlaybackSettings()
    }

    fun setPitch(semitones: Int) {
        _pitch.value = semitones.coerceIn(-6, 6)
        prefs.edit().putInt(KEY_PITCH, _pitch.value).apply()
        applyPlaybackSettings()
    }

    private fun applyPlaybackSettings() {
        val player = _controller.value ?: return
        val pitchFactor = Math.pow(2.0, _pitch.value.toDouble() / 12.0).toFloat()
        player.setPlaybackParameters(PlaybackParameters(_speed.value, pitchFactor))
        player.volume = _volume.value
        player.repeatMode = if (_repeat.value) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        val parameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, _audioOnly.value)
            .build()
        player.trackSelectionParameters = parameters
    }

    fun setAudioOnly(enabled: Boolean) {
        _audioOnly.value = enabled
        prefs.edit().putBoolean(KEY_AUDIO_ONLY, enabled).apply()
        applyPlaybackSettings()
    }

    fun toggleRepeat() {
        _repeat.value = !_repeat.value
        prefs.edit().putBoolean(KEY_REPEAT, _repeat.value).apply()
        _controller.value?.repeatMode = if (_repeat.value) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    fun setVolume(value: Float) {
        _volume.value = value.coerceIn(0f, 1f)
        prefs.edit().putFloat(KEY_VOLUME, _volume.value).apply()
        _controller.value?.volume = _volume.value
        runCatching {
            app.startService(Intent(app, VideoPlaybackService::class.java)
                .setAction(VideoPlaybackService.ACTION_SET_VOLUME)
                .putExtra(VideoPlaybackService.EXTRA_VOLUME, _volume.value))
        }
    }

    fun setSkipSeconds(value: Int) {
        _skipSeconds.value = value.coerceIn(1, 600)
        prefs.edit().putInt(KEY_SKIP, _skipSeconds.value).apply()
        runCatching {
            app.startService(Intent(app, VideoPlaybackService::class.java).setAction(VideoPlaybackService.ACTION_SET_SKIP).putExtra(VideoPlaybackService.EXTRA_SECONDS, _skipSeconds.value))
        }
    }

    fun setSleepTimer(minutes: Int) {
        val safe = minutes.coerceIn(1, 1_440)
        val end = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(safe.toLong())
        _sleepEndAt.value = end
        prefs.edit().putLong(KEY_SLEEP_END, end).apply()
        runCatching {
            app.startService(Intent(app, VideoPlaybackService::class.java).setAction(VideoPlaybackService.ACTION_SET_SLEEP).putExtra(VideoPlaybackService.EXTRA_MINUTES, safe))
        }.onFailure { _message.value = "تعذر تشغيل مؤقت الفيديو" }
    }

    fun cancelSleepTimer() {
        _sleepEndAt.value = 0L
        prefs.edit().remove(KEY_SLEEP_END).apply()
        runCatching { app.startService(Intent(app, VideoPlaybackService::class.java).setAction(VideoPlaybackService.ACTION_CANCEL_SLEEP)) }
    }

    fun onPlayerScreenClosed() {
        val player = _controller.value ?: return
        if (!_audioOnly.value) {
            saveCurrentPosition()
            player.pause()
        }
    }

    fun onHostBackground() {
        val player = _controller.value ?: return
        if (_audioOnly.value && player.isPlaying) {
            // Keep the MediaSession playing; its dedicated service owns background playback.
        } else {
            saveCurrentPosition()
            player.pause()
        }
    }

    fun moveToTrash(items: List<VideoTrackEntity>) = viewModelScope.launch {
        repository.moveManyToTrash(items)
        if (items.any { it.uri == _currentVideo.value?.uri }) {
            saveCurrentPosition()
            _controller.value?.pause()
        }
        _message.value = "تم نقل ${items.size} فيديو إلى سلة الفيديو"
    }

    fun restore(item: VideoTrackEntity) = viewModelScope.launch {
        repository.restore(item.uri)
        _message.value = "تمت استعادة الفيديو"
    }

    fun removeDuplicates() = viewModelScope.launch {
        if (_busy.value) return@launch
        _busy.value = true
        try {
            val count = withContext(Dispatchers.IO) { repository.removeExactDuplicates() }
            _message.value = if (count > 0) "تم نقل $count نسخة مطابقة تماماً إلى السلة" else "لم يتم العثور على نسخ مطابقة تماماً"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _message.value = "تعذر فحص المكررات: ${error.localizedMessage ?: "خطأ غير معروف"}"
        } finally {
            _busy.value = false
        }
    }

    fun copyToInternal(items: List<VideoTrackEntity>) = viewModelScope.launch {
        if (_busy.value) return@launch
        _busy.value = true
        try {
            var copied = 0
            withContext(Dispatchers.IO) {
                items.forEach { item ->
                    try { repository.copyToInternal(item); copied++ }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* keep processing the remaining selected files */ }
                }
            }
            _message.value = "تم نسخ $copied من ${items.size} إلى Movies/Nagham"
        } finally {
            _busy.value = false
        }
    }

    fun copyToTree(items: List<VideoTrackEntity>, treeUri: Uri) = viewModelScope.launch {
        if (_busy.value) return@launch
        _busy.value = true
        try {
            var copied = 0
            withContext(Dispatchers.IO) {
                items.forEach { item ->
                    try { repository.copyToTree(item, treeUri); copied++ }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* keep processing the remaining selected files */ }
                }
            }
            _message.value = "تم نسخ $copied من ${items.size} إلى المجلد المحدد"
        } finally {
            _busy.value = false
        }
    }

    fun shareCurrentOrSelected(items: List<VideoTrackEntity>) {
        if (items.isEmpty()) return
        try {
            val uris = ArrayList(items.map { Uri.parse(it.uri) })
            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = items.first().mimeType.ifBlank { "video/*" }
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "video/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                }
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            app.startActivity(Intent.createChooser(intent, "مشاركة الفيديو").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Exception) {
            _message.value = "تعذرت مشاركة الفيديو: ${error.localizedMessage ?: "خطأ"}"
        }
    }

    fun clearMessage() { _message.value = null }

    override fun onCleared() {
        pollJob?.cancel()
        playbackBuildJob?.cancel()
        controllerFuture?.let { runCatching { MediaController.releaseFuture(it) } }
        super.onCleared()
    }

    companion object {
        private const val KEY_LAST_VIDEO = "last_video_uri"
        private const val KEY_LAST_SCAN = "video_last_scan_at"
        private const val SCAN_CACHE_MS = 60_000L
        private const val KEY_SPEED = "video_speed"
        private const val KEY_PITCH = "video_pitch"
        private const val KEY_SKIP = "video_skip_seconds"
        private const val KEY_VOLUME = "video_volume"
        private const val KEY_AUDIO_ONLY = "video_audio_only"
        private const val KEY_REPEAT = "video_repeat"
        private const val KEY_SLEEP_END = "video_sleep_end"
        private const val MAX_QUEUE_ITEMS = 60
        private const val MAX_QUEUE_BEFORE = 15
    }
}
