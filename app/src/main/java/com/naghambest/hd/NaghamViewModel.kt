package com.naghambest.hd

import android.app.Application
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
    private val _sleepEndsAt = MutableStateFlow(lastTrackPrefs.getLong(PlaybackService.KEY_SLEEP_END, 0L))
    val sleepEndsAt: StateFlow<Long> = _sleepEndsAt.asStateFlow()
    private val _artworkPath = MutableStateFlow<String?>(lastTrackPrefs.getString("artwork_path", null))
    val artworkPath: StateFlow<String?> = _artworkPath.asStateFlow()
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()
    private val _repeatOne = MutableStateFlow(false)
    val repeatOne: StateFlow<Boolean> = _repeatOne.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var pendingQueue: Pair<List<AudioTrackEntity>, String>? = null
    private var pollJob: Job? = null
    private var savedVolume = 1f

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
                delay(500L)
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

    fun refreshMetadataDates() = viewModelScope.launch(Dispatchers.IO) {
        runCatching { repository.fillMissingMetadataDates() }
            .onSuccess { count ->
                if (count > 0) withContext(Dispatchers.Main) { _message.value = "تم فحص بيانات التاريخ داخل $count ملف" }
            }
    }

    fun scanLibrary() = viewModelScope.launch {
        runCatching { repository.scanDevice() }
            .onSuccess { _message.value = "تم تحديث المكتبة: $it ملف" }
            .onFailure { _message.value = "تعذر قراءة الملفات الصوتية: ${it.localizedMessage ?: "خطأ غير معروف"}" }
    }

    fun importUris(uris: List<Uri>) = viewModelScope.launch {
        var imported = 0
        uris.forEach { uri -> runCatching { repository.importUri(uri); imported++ } }
        _message.value = if (imported > 0) "تم استيراد $imported ملف صوتي" else "لم يتم استيراد ملفات"
    }

    fun playTrack(track: AudioTrackEntity, queue: List<AudioTrackEntity> = tracks.value) {
        lastTrackPrefs.edit().putString(LAST_TRACK_KEY, track.uri).putLong(LAST_POS_KEY, track.lastPositionMs).apply()
        _lastSavedTrack.value = track
        val controller = _controller.value
        if (controller == null) {
            pendingQueue = queue to track.uri
            return
        }
        val playable = queue.filterNot { it.isTrashed }
        val index = playable.indexOfFirst { it.uri == track.uri }.coerceAtLeast(0)
        val items = playable.map { item ->
            val metadataBuilder = MediaMetadata.Builder().setTitle(item.title).setArtist("نغم الأفضل")
            val artwork = _artworkPath.value?.let { path ->
                runCatching { androidx.core.content.FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", java.io.File(path)) }.getOrNull()
            }
            if (artwork != null) metadataBuilder.setArtworkUri(artwork)
            val metadata = metadataBuilder.build()
            MediaItem.Builder().setMediaId(item.uri).setUri(Uri.parse(item.uri)).setMediaMetadata(metadata).build()
        }
        if (items.isEmpty()) return
        _currentTrack.value?.let { prev ->
            if (prev.uri != track.uri) {
                val prevPos = controller.currentPosition.coerceAtLeast(0L)
                lastTrackPrefs.edit()
                    .putLong("pos_${prev.uri}", prevPos)
                    .putString(LAST_TRACK_KEY, prev.uri)
                    .putLong(LAST_POS_KEY, prevPos)
                    .apply()
                viewModelScope.launch { repository.updatePosition(prev.uri, prevPos) }
            }
        }
        val savedPos = maxOf(
            track.lastPositionMs.coerceAtLeast(0L),
            lastTrackPrefs.getLong("pos_${track.uri}", 0L)
        )
        _currentTrack.value = track
        lastTrackPrefs.edit()
            .putString(LAST_TRACK_KEY, track.uri)
            .putLong(LAST_POS_KEY, savedPos)
            .apply()
        controller.setMediaItems(items, index, savedPos)
        controller.prepare()
        controller.play()
    }

    fun togglePlayPause() {
        val player = _controller.value ?: return
        if (player.isPlaying) {
            val pos = player.currentPosition.coerceAtLeast(0L)
            _currentTrack.value?.let { cur ->
                lastTrackPrefs.edit()
                    .putLong("pos_${cur.uri}", pos)
                    .putString(LAST_TRACK_KEY, cur.uri)
                    .putLong(LAST_POS_KEY, pos)
                    .apply()
                viewModelScope.launch { repository.updatePosition(cur.uri, pos) }
            }
            player.pause()
        } else {
            if (player.mediaItemCount == 0) {
                val track = tracks.value.firstOrNull() ?: return
                playTrack(track, tracks.value)
            } else player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        _controller.value?.seekTo(target)
        currentTrack.value?.let { cur ->
            viewModelScope.launch { repository.updatePosition(cur.uri, target) }
        }
    }

    fun seekBy(seconds: Int) {
        val player = _controller.value ?: return
        val target = (player.currentPosition + seconds * 1_000L).coerceIn(0L, player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
        player.seekTo(target)
        currentTrack.value?.let { cur ->
            viewModelScope.launch { repository.updatePosition(cur.uri, target) }
        }
    }

    fun next(queue: List<AudioTrackEntity> = tracks.value) {
        val player = _controller.value ?: return
        val cur = currentTrack.value
        if (cur != null) {
            val pos = player.currentPosition.coerceAtLeast(0L)
            viewModelScope.launch { repository.updatePosition(cur.uri, pos) }
        }
        if (queue.isNotEmpty()) {
            val currentIndex = queue.indexOfFirst { it.uri == cur?.uri }
            val nextTrack = queue[(currentIndex + 1).mod(queue.size)]
            playTrack(nextTrack, queue)
        } else if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
        }
    }

    fun previous(queue: List<AudioTrackEntity> = tracks.value) {
        val player = _controller.value ?: return
        val cur = currentTrack.value
        if (cur != null) {
            val pos = player.currentPosition.coerceAtLeast(0L)
            viewModelScope.launch { repository.updatePosition(cur.uri, pos) }
        }
        if (queue.isNotEmpty()) {
            val currentIndex = queue.indexOfFirst { it.uri == cur?.uri }
            val prevTrack = queue[(currentIndex - 1).mod(queue.size)]
            playTrack(prevTrack, queue)
        } else if (player.hasPreviousMediaItem()) {
            player.seekToPreviousMediaItem()
        }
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
        lastTrackPrefs.edit().putInt(PlaybackService.KEY_SKIP_SECONDS, value).apply()
        runCatching {
            app.startService(Intent(app, PlaybackService::class.java)
                .setAction(PlaybackService.ACTION_SET_SKIP)
                .putExtra(PlaybackService.EXTRA_SECONDS, value))
        }
    }

    fun setSleepTimer(minutes: Int) {
        if (minutes <= 0) return cancelSleepTimer()
        _sleepEndsAt.value = System.currentTimeMillis() + minutes * 60_000L
        runCatching {
            app.startService(Intent(app, PlaybackService::class.java)
                .setAction(PlaybackService.ACTION_SET_SLEEP)
                .putExtra(PlaybackService.EXTRA_MINUTES, minutes))
        }.onFailure { _message.value = "تعذر تفعيل مؤقت النوم" }
    }

    fun cancelSleepTimer() {
        _sleepEndsAt.value = 0L
        runCatching { app.startService(Intent(app, PlaybackService::class.java).setAction(PlaybackService.ACTION_CANCEL_SLEEP)) }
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
            runCatching {
                controller?.stop()
                controller?.clearMediaItems()
            }
            _currentTrack.value = null
            _isPlaying.value = false
            _positionMs.value = 0L
        }
        repository.trash(track)
        _message.value = "تم نقل المقطع إلى السلة"
    }

    fun removeDuplicates() = viewModelScope.launch {
        val count = repository.removeDuplicates()
        _message.value = "تم نقل $count ملف مكرر إلى السلة"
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

    override fun onCleared() {
        _controller.value?.let { player ->
            _currentTrack.value?.let { cur ->
                val pos = player.currentPosition.coerceAtLeast(0L)
                lastTrackPrefs.edit()
                    .putLong("pos_${cur.uri}", pos)
                    .putString(LAST_TRACK_KEY, cur.uri)
                    .putLong(LAST_POS_KEY, pos)
                    .apply()
            }
        }
        controllerFuture?.let { MediaController.releaseFuture(it) }
        pollJob?.cancel()
        super.onCleared()
    }
}
