package com.nagham.videoplayer

import android.app.Application
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.nagham.videoplayer.data.VideoDatabase
import com.nagham.videoplayer.data.VideoRepository
import com.nagham.videoplayer.data.VideoTrackEntity
import com.nagham.videoplayer.playback.VideoPlaybackService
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

@androidx.media3.common.util.UnstableApi
class VideoViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val db = VideoDatabase.get(application)
    private val repository = VideoRepository(application, db.videoDao())
    private val prefs = application.getSharedPreferences(VideoPlaybackService.PREFS, 0)

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    val videos: StateFlow<List<VideoTrackEntity>> = repository.active
        .map { rows -> withContext(Dispatchers.Default) {
            rows.map { item ->
                val p = prefs.getLong("pos_${item.uri}", item.lastPositionMs).coerceAtLeast(0L)
                if (p == item.lastPositionMs) item else item.copy(lastPositionMs = p)
            }
        } }
        .catch { e -> CrashLogger.record(app, "LIBRARY_FLOW", e); _message.value = "تعذر تحميل مكتبة الفيديو"; emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val trash: StateFlow<List<VideoTrackEntity>> = repository.trash
        .catch { e -> CrashLogger.record(app, "TRASH_FLOW", e); _message.value = "تعذر قراءة سلة الفيديو"; emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val folders = videos.map { rows -> withContext(Dispatchers.Default) { com.nagham.videoplayer.data.VideoGrouping.buildFolders(rows) } }
        .catch { e -> CrashLogger.record(app, "FOLDER_GROUPING", e); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _controller = MutableStateFlow<MediaController?>(null)
    val controller: StateFlow<MediaController?> = _controller.asStateFlow()
    private val _currentVideo = MutableStateFlow<VideoTrackEntity?>(null)
    val currentVideo: StateFlow<VideoTrackEntity?> = _currentVideo.asStateFlow()
    private val _lastVideoUri = MutableStateFlow(prefs.getString(VideoPlaybackService.KEY_LAST, null))
    val lastVideoUri: StateFlow<String?> = _lastVideoUri.asStateFlow()
    private val _openPlayerRequest = MutableStateFlow(false)
    val openPlayerRequest: StateFlow<Boolean> = _openPlayerRequest.asStateFlow()
    private val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position.asStateFlow()
    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _isSeeking = MutableStateFlow(false)
    val isSeeking: StateFlow<Boolean> = _isSeeking.asStateFlow()
    private val _speed = MutableStateFlow(prefs.getFloat(KEY_SPEED, 1f).coerceIn(0.5f, 4f))
    val speed: StateFlow<Float> = _speed.asStateFlow()
    private val _pitch = MutableStateFlow(prefs.getInt(KEY_PITCH, 0).coerceIn(-6, 6))
    val pitch: StateFlow<Int> = _pitch.asStateFlow()
    private val _skipSeconds = MutableStateFlow(prefs.getInt(VideoPlaybackService.KEY_SKIP, 20).coerceIn(1, 600))
    val skipSeconds: StateFlow<Int> = _skipSeconds.asStateFlow()
    private val _volume = MutableStateFlow(prefs.getFloat(VideoPlaybackService.KEY_VOLUME, 1f).coerceIn(0f, 1f))
    val volume: StateFlow<Float> = _volume.asStateFlow()
    private val _audioOnly = MutableStateFlow(prefs.getBoolean(VideoPlaybackService.KEY_AUDIO_ONLY, false))
    val audioOnly: StateFlow<Boolean> = _audioOnly.asStateFlow()
    private val _repeat = MutableStateFlow(prefs.getBoolean(VideoPlaybackService.KEY_REPEAT, false))
    val repeat: StateFlow<Boolean> = _repeat.asStateFlow()
    private val _sleepEndAt = MutableStateFlow(prefs.getLong(VideoPlaybackService.KEY_SLEEP_END, 0L))
    val sleepEndAt: StateFlow<Long> = _sleepEndAt.asStateFlow()
    private val _controlsTimeoutSeconds = MutableStateFlow(
        prefs.getInt(KEY_CONTROLS_TIMEOUT, 30).let { if (it in setOf(30, 60, 120)) it else 30 }
    )
    val controlsTimeoutSeconds: StateFlow<Int> = _controlsTimeoutSeconds.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controllerConnecting = false
    private var pendingStart: Pair<List<VideoTrackEntity>, String>? = null
    private var activeQueue: List<VideoTrackEntity> = emptyList()
    private var pollJob: Job? = null
    private var buildJob: Job? = null
    private var requestVersion = 0L
    private var seekJob: Job? = null
    private var positionPersistJob: Job? = null
    private var pendingSeekTarget: Long? = null

    init {
        pollJob = viewModelScope.launch {
            while (true) {
                val player = _controller.value
                if (player != null && player.currentMediaItem != null) {
                    val uri = player.currentMediaItem?.mediaId
                    if (uri != null && uri != _currentVideo.value?.uri) {
                        _currentVideo.value = videos.value.firstOrNull { it.uri == uri }
                        _lastVideoUri.value = uri
                    }
                    _position.value = player.currentPosition.coerceAtLeast(0L)
                    _duration.value = player.duration.takeIf { it > 0L } ?: (_currentVideo.value?.durationMs ?: 0L)
                    _isPlaying.value = player.isPlaying
                }
                delay(if (player?.isPlaying == true) 750L else 1_800L)
            }
        }
    }

    fun scanLibrary(force: Boolean = false) = viewModelScope.launch {
        if (_busy.value) return@launch
        val now = System.currentTimeMillis()
        val lastScan = prefs.getLong(KEY_LAST_SCAN, 0L)
        if (!force && lastScan > 0L && now - lastScan < 60_000L) return@launch
        _busy.value = true
        try {
            val count = withContext(Dispatchers.IO) { repository.scanDevice() }
            prefs.edit().putLong(KEY_LAST_SCAN, System.currentTimeMillis()).apply()
            _message.value = "تم تحديث مكتبة الفيديو: $count ملف"
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (e: SecurityException) { CrashLogger.record(app, "VIDEO_SCAN_PERMISSION", e); _message.value = "اسمح للتطبيق بالوصول إلى الفيديوهات من إعدادات أندرويد" }
        catch (e: Exception) { CrashLogger.record(app, "VIDEO_SCAN", e); _message.value = "تعذر فحص الفيديوهات: ${e.localizedMessage ?: "خطأ غير معروف"}" }
        finally { _busy.value = false }
    }

    fun importVideos(uris: List<Uri>) = viewModelScope.launch {
        if (uris.isEmpty()) return@launch
        _busy.value = true
        try {
            val count = repository.importUris(uris)
            _message.value = "تمت إضافة $count فيديو إلى المكتبة"
        } catch (e: Exception) { CrashLogger.record(app, "IMPORT_SELECTED", e); _message.value = "تعذر استيراد بعض الفيديوهات" }
        finally { _busy.value = false }
    }

    fun importAndPlay(uri: Uri) = viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) { repository.importUris(listOf(uri)) }
            val item = withContext(Dispatchers.IO) { db.videoDao().byUri(uri.toString()) }
            if (item != null) {
                playVideo(item)
                _openPlayerRequest.value = true
            } else _message.value = "تعذر فتح الفيديو المحدد"
        } catch (e: Exception) {
            CrashLogger.record(app, "OPEN_EXTERNAL_VIDEO", e)
            _message.value = "تعذر فتح الفيديو القادم من تطبيق آخر"
        }
    }

    fun playVideo(item: VideoTrackEntity, queue: List<VideoTrackEntity> = videos.value) {
        val candidates = (queue.filterNot { it.isTrashed } + item).distinctBy { it.uri }
        val selectedIndex = candidates.indexOfFirst { it.uri == item.uri }
        if (selectedIndex < 0) return
        activeQueue = candidates
        saveCurrentPosition()
        val windowStart = (selectedIndex - 12).coerceAtLeast(0)
        val bounded = candidates.drop(windowStart).take(36)
        val mediaIndex = selectedIndex - windowStart
        _currentVideo.value = item
        _lastVideoUri.value = item.uri
        prefs.edit().putString(VideoPlaybackService.KEY_LAST, item.uri).apply()
        val player = _controller.value
        if (player == null) {
            pendingStart = candidates to item.uri
            connectController()
            return
        }
        val version = ++requestVersion
        buildJob?.cancel()
        buildJob = viewModelScope.launch {
            try {
                val savedPosition = prefs.getLong("pos_${item.uri}", item.lastPositionMs).coerceAtLeast(0L)
                val mediaItems = withContext(Dispatchers.Default) {
                    bounded.map { video ->
                        val meta = MediaMetadata.Builder().setTitle(video.title).build()
                        MediaItem.Builder().setMediaId(video.uri).setUri(Uri.parse(video.uri)).setMediaMetadata(meta).build()
                    }
                }
                if (version != requestVersion || _controller.value !== player) return@launch
                _position.value = savedPosition
                _duration.value = item.durationMs.coerceAtLeast(0L)
                player.stop()
                player.setMediaItems(mediaItems, mediaIndex, savedPosition)
                player.prepare()
                player.play()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { CrashLogger.record(app, "PLAY_VIDEO", e); _isPlaying.value = false; _message.value = "تعذر تشغيل هذا الفيديو: ${e.localizedMessage ?: e.javaClass.simpleName}" }
        }
    }

    private fun connectController() {
        if (_controller.value != null || controllerConnecting) return
        controllerConnecting = true
        val token = SessionToken(app, ComponentName(app, VideoPlaybackService::class.java))
        val future = try {
            MediaController.Builder(app, token).buildAsync()
        } catch (e: Exception) {
            controllerConnecting = false
            CrashLogger.record(app, "CREATE_MEDIA_CONTROLLER", e)
            _message.value = "تعذر تهيئة مشغل الفيديو"
            return
        }
        controllerFuture = future
        future.addListener({
            val controller = try {
                future.get()
            } catch (e: Exception) {
                controllerConnecting = false
                controllerFuture = null
                CrashLogger.record(app, "CONNECT_MEDIA_CONTROLLER", e)
                _message.value = "تعذر الاتصال بخدمة تشغيل الفيديو"
                return@addListener
            }
            controllerConnecting = false
            try {
                _controller.value = controller
                controller.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) { _isPlaying.value = isPlaying; if (!isPlaying) saveCurrentPosition() }
                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        val id = mediaItem?.mediaId ?: return
                        _currentVideo.value = videos.value.firstOrNull { it.uri == id }
                        _lastVideoUri.value = id
                        prefs.edit().putString(VideoPlaybackService.KEY_LAST, id).apply()
                        _position.value = controller.currentPosition.coerceAtLeast(0L)
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        _isPlaying.value = false
                        CrashLogger.record(app, "MEDIA3_PLAYBACK/${error.errorCodeName}", error)
                        _message.value = "تعذر تشغيل الفيديو (${error.errorCodeName})"
                    }
                })
                applyPlaybackSettings()
                pendingStart?.let { (list, uri) -> pendingStart = null; list.firstOrNull { it.uri == uri }?.let { playVideo(it, list) } }
                controller.currentMediaItem?.mediaId?.let { id -> _currentVideo.value = videos.value.firstOrNull { it.uri == id } }
            } catch (e: Exception) { CrashLogger.record(app, "SETUP_MEDIA_CONTROLLER", e); _message.value = "حدث خطأ أثناء تجهيز مشغل الفيديو" }
        }, ContextCompat.getMainExecutor(app))
    }

    fun consumeOpenPlayerRequest() { _openPlayerRequest.value = false }

    fun openPlayerFromNotification() {
        _openPlayerRequest.value = true
        if (_controller.value == null) connectController()
    }

    fun resumeLastVideo(): Boolean {
        val last = _lastVideoUri.value ?: prefs.getString(VideoPlaybackService.KEY_LAST, null) ?: return false
        val item = videos.value.firstOrNull { it.uri == last } ?: return false
        playVideo(item)
        return true
    }

    fun togglePlayPause() {
        val player = _controller.value
        if (player == null) { resumeLastVideo(); return }
        if (player.isPlaying) { saveCurrentPosition(); player.pause() }
        else if (player.mediaItemCount == 0) resumeLastVideo() else player.play()
    }

    fun previousVideo() {
        val queue = activeQueue.ifEmpty { videos.value }
        val index = queue.indexOfFirst { it.uri == _currentVideo.value?.uri }
        if (index > 0) playVideo(queue[index - 1], queue) else seekTo(0L)
    }
    fun nextVideo() {
        val queue = activeQueue.ifEmpty { videos.value }
        val index = queue.indexOfFirst { it.uri == _currentVideo.value?.uri }
        if (index >= 0 && index < queue.lastIndex) playVideo(queue[index + 1], queue)
        else _message.value = "وصلت إلى آخر فيديو في القائمة"
    }
    fun seekTo(value: Long) {
        val player = _controller.value ?: return
        seekJob?.cancel()
        pendingSeekTarget = null
        val max = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = value.coerceIn(0L, max)
        player.seekTo(target)
        _position.value = target
        _isSeeking.value = false
        val uri = player.currentMediaItem?.mediaId ?: _currentVideo.value?.uri
        if (uri != null) persistSeekPosition(uri, target)
    }

    fun seekBy(seconds: Int) {
        val player = _controller.value ?: return
        val max = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val base = pendingSeekTarget ?: player.currentPosition
        val target = (base + seconds.toLong() * 1_000L).coerceIn(0L, max)
        pendingSeekTarget = target

        // Dispatch the seek immediately; only the pending target is retained briefly
        // so consecutive double-taps accumulate instead of losing their increments.
        _isSeeking.value = false
        player.seekTo(target)
        _position.value = target
        val uri = player.currentMediaItem?.mediaId ?: _currentVideo.value?.uri
        if (uri != null) persistSeekPosition(uri, target)

        seekJob?.cancel()
        seekJob = viewModelScope.launch {
            delay(900L)
            if (pendingSeekTarget == target) pendingSeekTarget = null
        }
    }

    private fun persistSeekPosition(uri: String, positionMs: Long) {
        val safe = positionMs.coerceAtLeast(0L)
        prefs.edit().putLong("pos_$uri", safe).putString(VideoPlaybackService.KEY_LAST, uri).apply()
        positionPersistJob?.cancel()
        positionPersistJob = viewModelScope.launch(Dispatchers.IO) {
            delay(250L)
            runCatching { repository.updatePosition(uri, safe) }
                .onFailure { CrashLogger.record(app, "PERSIST_SEEK_POSITION", it) }
        }
    }

    private fun flushPendingSeek() {
        seekJob?.cancel()
        val target = pendingSeekTarget ?: return
        pendingSeekTarget = null
        val player = _controller.value
        if (player != null && player.currentMediaItem != null) {
            player.seekTo(target)
            _position.value = target
            val uri = player.currentMediaItem?.mediaId ?: _currentVideo.value?.uri
            if (uri != null) persistSeekPosition(uri, target)
        }
        _isSeeking.value = false
    }

    private fun saveCurrentPosition(overridePosition: Long? = null) {
        val uri = _controller.value?.currentMediaItem?.mediaId ?: _currentVideo.value?.uri ?: return
        val pos = (overridePosition ?: _controller.value?.currentPosition ?: _position.value).coerceAtLeast(0L)
        prefs.edit().putLong("pos_$uri", pos).putString(VideoPlaybackService.KEY_LAST, uri).apply()
        viewModelScope.launch(Dispatchers.IO) { runCatching { repository.updatePosition(uri, pos) }
            .onFailure { CrashLogger.record(app, "PERSIST_POSITION", it) } }
    }

    fun setSpeed(value: Float) {
        _speed.value = value.coerceIn(0.5f, 4f); prefs.edit().putFloat(KEY_SPEED, _speed.value).apply(); applyPlaybackSettings()
    }
    fun resetSpeed() = setSpeed(1.0f)
    fun resetPitch() = setPitch(0)

    fun setControlsTimeoutSeconds(seconds: Int) {
        val safe = if (seconds in setOf(30, 60, 120)) seconds else 30
        _controlsTimeoutSeconds.value = safe
        prefs.edit().putInt(KEY_CONTROLS_TIMEOUT, safe).apply()
    }

    fun setPitch(semitones: Int) {
        _pitch.value = semitones.coerceIn(-6, 6); prefs.edit().putInt(KEY_PITCH, _pitch.value).apply(); applyPlaybackSettings()
    }

    private fun applyPlaybackSettings() {
        val player = _controller.value ?: return
        val pitchFactor = Math.pow(2.0, _pitch.value.toDouble() / 12.0).toFloat()
        player.setPlaybackParameters(PlaybackParameters(_speed.value, pitchFactor))
        player.volume = _volume.value
        player.repeatMode = if (_repeat.value) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, _audioOnly.value).build()
    }
    fun setSkipSeconds(value: Int) {
        _skipSeconds.value = value.coerceIn(1, 600); prefs.edit().putInt(VideoPlaybackService.KEY_SKIP, _skipSeconds.value).apply()
        sendServiceAction(VideoPlaybackService.ACTION_SET_SKIP, VideoPlaybackService.EXTRA_VALUE, _skipSeconds.value)
    }
    fun setVolume(value: Float) {
        _volume.value = value.coerceIn(0f, 1f); prefs.edit().putFloat(VideoPlaybackService.KEY_VOLUME, _volume.value).apply()
        _controller.value?.volume = _volume.value
        val intent = Intent(app, VideoPlaybackService::class.java).setAction(VideoPlaybackService.ACTION_SET_VOLUME)
            .putExtra(VideoPlaybackService.EXTRA_VALUE_FLOAT, _volume.value)
        runCatching { app.startService(intent) }.onFailure { CrashLogger.record(app, "SET_VOLUME", it) }
    }
    fun setAudioOnly(value: Boolean) {
        _audioOnly.value = value; prefs.edit().putBoolean(VideoPlaybackService.KEY_AUDIO_ONLY, value).apply(); applyPlaybackSettings()
        sendServiceAction(VideoPlaybackService.ACTION_SET_AUDIO_ONLY, VideoPlaybackService.EXTRA_ENABLED, value)
    }
    fun setRepeat(value: Boolean) {
        _repeat.value = value; prefs.edit().putBoolean(VideoPlaybackService.KEY_REPEAT, value).apply(); applyPlaybackSettings()
        sendServiceAction(VideoPlaybackService.ACTION_SET_REPEAT, VideoPlaybackService.EXTRA_ENABLED, value)
    }
    fun toggleRepeat() = setRepeat(!_repeat.value)
    fun setSleepTimer(minutes: Int) {
        val safe = minutes.coerceIn(1, 1_440)
        val end = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(safe.toLong())
        _sleepEndAt.value = end; prefs.edit().putLong(VideoPlaybackService.KEY_SLEEP_END, end).apply()
        sendServiceAction(VideoPlaybackService.ACTION_SET_SLEEP, VideoPlaybackService.EXTRA_VALUE, safe)
    }
    fun cancelSleepTimer() {
        _sleepEndAt.value = 0L; prefs.edit().remove(VideoPlaybackService.KEY_SLEEP_END).apply()
        runCatching { app.startService(Intent(app, VideoPlaybackService::class.java).setAction(VideoPlaybackService.ACTION_CANCEL_SLEEP)) }
    }
    private fun sendServiceAction(action: String, extra: String, value: Int) {
        runCatching { app.startService(Intent(app, VideoPlaybackService::class.java).setAction(action).putExtra(extra, value)) }
            .onFailure { CrashLogger.record(app, "SERVICE_ACTION/$action", it) }
    }
    private fun sendServiceAction(action: String, extra: String, value: Boolean) {
        runCatching { app.startService(Intent(app, VideoPlaybackService::class.java).setAction(action).putExtra(extra, value)) }
            .onFailure { CrashLogger.record(app, "SERVICE_ACTION/$action", it) }
    }

    fun moveToTrash(items: List<VideoTrackEntity>) = viewModelScope.launch {
        try { repository.moveToTrash(items); _message.value = "تم نقل ${items.size} إلى سلة الفيديو" }
        catch (e: Exception) { CrashLogger.record(app, "MOVE_TO_TRASH", e); _message.value = "تعذر نقل الفيديو إلى السلة" }
    }
    fun restore(item: VideoTrackEntity) = viewModelScope.launch {
        try { repository.restore(item.uri); _message.value = "تمت استعادة الفيديو" }
        catch (e: Exception) { CrashLogger.record(app, "RESTORE_VIDEO", e); _message.value = "تعذرت استعادة الفيديو" }
    }
    fun removeDuplicates() = viewModelScope.launch {
        if (_busy.value) return@launch
        _busy.value = true
        try { val count = repository.moveExactDuplicatesToTrash(); _message.value = "تم نقل $count نسخة مطابقة تماماً إلى السلة" }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { CrashLogger.record(app, "DUPLICATE_SCAN", e); _message.value = "تعذر فحص النسخ المكررة" }
        finally { _busy.value = false }
    }
    fun copyToPhone(items: List<VideoTrackEntity>) = viewModelScope.launch {
        if (_busy.value) return@launch
        _busy.value = true; var done = 0
        try { items.forEach { runCatching { repository.copyToPhone(it); done++ }.onFailure { e -> CrashLogger.record(app, "COPY_TO_PHONE", e) } }; _message.value = "تم نسخ $done من ${items.size} إلى Movies/NaghamVideo" }
        finally { _busy.value = false }
    }
    fun copyToTree(items: List<VideoTrackEntity>, treeUri: Uri) = viewModelScope.launch {
        if (_busy.value) return@launch
        _busy.value = true; var done = 0
        try { items.forEach { runCatching { repository.copyToTree(it, treeUri); done++ }.onFailure { e -> CrashLogger.record(app, "COPY_TO_SD", e) } }; _message.value = "تم نسخ $done من ${items.size} إلى المجلد المختار" }
        finally { _busy.value = false }
    }
    fun toggleFavorite(item: VideoTrackEntity) = viewModelScope.launch {
        try {
            repository.setFavorite(item.uri, !item.isFavorite)
            _message.value = if (!item.isFavorite) "أضيف الفيديو إلى المفضلة" else "أزيل الفيديو من المفضلة"
        } catch (e: Exception) { CrashLogger.record(app, "VIDEO_FAVORITE", e); _message.value = "تعذر تحديث المفضلة" }
    }

    fun renameVideo(item: VideoTrackEntity, newTitle: String) = viewModelScope.launch {
        try { repository.renameVideo(item, newTitle); _message.value = "تم تعديل اسم الفيديو" }
        catch (e: Exception) { CrashLogger.record(app, "RENAME_VIDEO", e); _message.value = "تعذر تعديل اسم الفيديو: ${e.localizedMessage ?: "تحقق من إذن الملف"}" }
    }

    fun share(items: List<VideoTrackEntity>) {
        if (items.isEmpty()) return
        try {
            val uris = ArrayList(items.map { Uri.parse(it.uri) })
            val intent = if (uris.size == 1) Intent(Intent.ACTION_SEND).apply {
                type = items.first().mimeType.ifBlank { "video/*" }; putExtra(Intent.EXTRA_STREAM, uris.first())
            } else Intent(Intent.ACTION_SEND_MULTIPLE).apply { type = "video/*"; putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris) }
            intent.clipData = ClipData.newUri(app.contentResolver, "Video", uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            app.startActivity(Intent.createChooser(intent, "مشاركة الفيديو").addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
            ))
        } catch (e: Exception) { CrashLogger.record(app, "SHARE_VIDEO", e); _message.value = "تعذرت مشاركة الفيديو" }
    }
    fun onPlayerScreenClosed() {
        flushPendingSeek()
        saveCurrentPosition()
        if (!_audioOnly.value) _controller.value?.pause()
    }
    fun onHostBackground() {
        flushPendingSeek()
        saveCurrentPosition()
        if (!_audioOnly.value) _controller.value?.pause()
    }
    fun clearMessage() { _message.value = null }
    override fun onCleared() {
        flushPendingSeek()
        pollJob?.cancel(); buildJob?.cancel(); seekJob?.cancel(); positionPersistJob?.cancel()
        controllerFuture?.let { runCatching { MediaController.releaseFuture(it) } }
        saveCurrentPosition()
        super.onCleared()
    }
    companion object {
        private const val KEY_SPEED = "playback_speed"
        private const val KEY_PITCH = "playback_pitch"
        private const val KEY_LAST_SCAN = "last_scan_at"
        private const val KEY_CONTROLS_TIMEOUT = "video_controls_timeout_seconds"
    }
}
