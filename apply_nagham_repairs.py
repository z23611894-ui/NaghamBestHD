#!/usr/bin/env python3
# Safe, idempotent source repair for NaghamBestHD.
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def read(rel):
    p = ROOT / rel
    if not p.is_file():
        raise SystemExit(f"MISSING FILE: {rel}")
    return p.read_text(encoding="utf-8")

def once(s, old, new, label):
    if new in s:
        return s
    n = s.count(old)
    if n != 1:
        raise SystemExit(f"PATCH CHECK FAILED: {label}: expected one anchor, found {n}")
    return s.replace(old, new, 1)

def between(s, start, end, replacement, label, already=None):
    if start not in s:
        if already and already in s:
            return s
        raise SystemExit(f"PATCH CHECK FAILED: {label}: start anchor missing")
    if s.count(start) != 1 or s.count(end) != 1:
        raise SystemExit(f"PATCH CHECK FAILED: {label}: anchor not unique")
    a = s.index(start)
    b = s.index(end, a + len(start))
    if b < 0:
        raise SystemExit(f"PATCH CHECK FAILED: {label}: end anchor missing")
    return s[:a] + replacement + s[b:]

def add_import(s, line, after):
    if line in s:
        return s
    if after not in s:
        raise SystemExit(f"PATCH CHECK FAILED: import anchor missing: {after}")
    return s.replace(after, after + "\n" + line, 1)

changes = {}

# A) Repository: complete-content SHA-256, streaming in IO; exact copies go to Trash.
p = "app/src/main/java/com/naghambest/hd/data/AudioRepository.kt"
s = read(p)
s = add_import(s, "import kotlinx.coroutines.currentCoroutineContext", "import kotlinx.coroutines.Dispatchers")
s = add_import(s, "import kotlinx.coroutines.ensureActive", "import kotlinx.coroutines.currentCoroutineContext")
s = add_import(s, "import java.io.IOException", "import java.io.File")
s = once(
    s,
    "    suspend fun updatePosition(uri: String, positionMs: Long) {\n        dao.updatePosition(uri, positionMs.coerceAtLeast(0L))\n    }",
    "    suspend fun updatePosition(uri: String, positionMs: Long) = withContext(Dispatchers.IO) {\n"
    "        dao.updatePosition(uri, positionMs.coerceAtLeast(0L))\n"
    "    }",
    "repository position write on IO"
)
dup = r'''    suspend fun removeDuplicates(): Int = withContext(Dispatchers.IO) {
        val contextJob = currentCoroutineContext()
        val groups = dao.allOnce()
            .asSequence()
            .filter { !it.isTrashed && it.sizeBytes > 0L }
            .sortedBy { it.dateAddedSec }
            .groupBy { it.sizeBytes }
            .values
            .filter { it.size > 1 }

        val duplicates = LinkedHashSet<String>()
        var processed = 0
        for (group in groups) {
            val firstByHash = HashSet<String>()
            for (track in group) {
                contextJob.ensureActive()
                val hash = contentSha256(track.uri, contextJob)
                if (hash != null && !firstByHash.add(hash)) duplicates.add(track.uri)
                processed++
                if (processed % 2 == 0) kotlinx.coroutines.yield()
            }
        }

        val deletedAt = System.currentTimeMillis()
        for (uri in duplicates) {
            contextJob.ensureActive()
            dao.moveToTrash(uri, "ملف مكرر - تطابق كامل ببصمة SHA-256", deletedAt)
        }
        duplicates.size
    }

    private suspend fun contentSha256(
        uriString: String,
        contextJob: kotlin.coroutines.CoroutineContext
    ): String? {
        return try {
            val stream = context.contentResolver.openInputStream(Uri.parse(uriString)) ?: return null
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            stream.use { input ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    contextJob.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count > 0) digest.update(buffer, 0, count)
                }
            }
            digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
'''
s = between(s, "    suspend fun removeDuplicates(): Int = withContext(Dispatchers.IO) {",
            "    suspend fun saveArtwork(", dup, "SHA-256 duplicate detector",
            already="private suspend fun contentSha256(")
changes[p] = s

# B) ViewModel: one per-URI position preference shared by every navigation method.
p = "app/src/main/java/com/naghambest/hd/NaghamViewModel.kt"
s = read(p)
s = once(s,
    "    private val _sleepEndsAt = MutableStateFlow(lastTrackPrefs.getLong(PlaybackService.KEY_SLEEP_END, 0L))",
    "    private val _sleepEndsAt = MutableStateFlow(prefs.getLong(PlaybackService.KEY_SLEEP_END, 0L))",
    "sleep timer preference source")
s = once(s,
    "    val message: StateFlow<String?> = _message.asStateFlow()",
    "    val message: StateFlow<String?> = _message.asStateFlow()\n"
    "    private val _isRemovingDuplicates = MutableStateFlow(false)\n"
    "    val isRemovingDuplicates: StateFlow<Boolean> = _isRemovingDuplicates.asStateFlow()\n"
    "    private val _openPlayerRequest = MutableStateFlow(0)\n"
    "    val openPlayerRequest: StateFlow<Int> = _openPlayerRequest.asStateFlow()",
    "ViewModel UI state")
s = once(s, "    private var savedVolume = 1f",
    "    private var savedVolume = 1f\n    private var playbackBuildJob: Job? = null\n    private var playRequestVersion = 0L",
    "async queue build state")
s = once(s, "                delay(500L)",
    "                delay(if (_controller.value?.isPlaying == true) 1_000L else 2_500L)",
    "reduce polling frequency")

open_audio = r'''    fun openAudio(uri: Uri) = viewModelScope.launch {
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

'''
s = once(s, "    fun refreshMetadataDates() = viewModelScope.launch(Dispatchers.IO) {",
          open_audio + "    fun refreshMetadataDates() = viewModelScope.launch(Dispatchers.IO) {",
          "ACTION_VIEW entry point")

helpers = r'''    private fun savedPositionFor(track: AudioTrackEntity): Long {
        val key = "pos_${track.uri}"
        val stored = if (lastTrackPrefs.contains(key)) lastTrackPrefs.getLong(key, 0L)
                     else track.lastPositionMs
        val upper = if (track.durationMs > 0L) (track.durationMs - 500L).coerceAtLeast(0L)
                    else Long.MAX_VALUE
        return stored.coerceIn(0L, upper)
    }

    // Shared persistence entry point for seek bar, skip, pause and track transitions.
    private fun saveTrackPosition(uri: String, positionMs: Long) {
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

'''
s = once(s, "    fun playTrack(track: AudioTrackEntity, queue: List<AudioTrackEntity> = tracks.value) {",
          helpers + "    fun playTrack(track: AudioTrackEntity, queue: List<AudioTrackEntity> = tracks.value) {",
          "unified position helpers")

play = r'''    fun playTrack(track: AudioTrackEntity, queue: List<AudioTrackEntity> = tracks.value) {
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
        val request = ++playRequestVersion
        playbackBuildJob?.cancel()
        playbackBuildJob = viewModelScope.launch {
            val mediaItems = withContext(Dispatchers.Default) {
                val artworkUri = _artworkPath.value?.let { path ->
                    runCatching {
                        androidx.core.content.FileProvider.getUriForFile(
                            app, "${app.packageName}.fileprovider", java.io.File(path)
                        )
                    }.getOrNull()
                }
                playable.map { item ->
                    val metadata = MediaMetadata.Builder()
                        .setTitle(item.title)
                        .setArtist("نغم الأفضل")
                        .apply { if (artworkUri != null) setArtworkUri(artworkUri) }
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
            controller.setMediaItems(mediaItems, targetIndex, startPosition)
            controller.prepare()
            controller.play()
        }
    }

'''
s = between(s, "    fun playTrack(track: AudioTrackEntity, queue: List<AudioTrackEntity> = tracks.value) {",
            "    fun togglePlayPause() {", play, "build queue off main thread",
            already="val mediaItems = withContext(Dispatchers.Default)")
toggle = r'''    fun togglePlayPause() {
        val player = _controller.value ?: return
        if (player.isPlaying) {
            _currentTrack.value?.let { saveTrackPosition(it.uri, player.currentPosition) }
            player.pause()
        } else {
            if (player.mediaItemCount == 0) {
                val first = tracks.value.firstOrNull() ?: return
                playTrack(first, tracks.value)
            } else player.play()
        }
    }

'''
s = between(s, "    fun togglePlayPause() {", "    fun seekTo(positionMs: Long) {",
            toggle, "pause position persistence", already="saveTrackPosition(it.uri")
seekto = r'''    fun seekTo(positionMs: Long) {
        val player = _controller.value ?: return
        val max = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = positionMs.coerceIn(0L, max)
        player.seekTo(target)
        _currentTrack.value?.let { saveTrackPosition(it.uri, target) }
    }

'''
s = between(s, "    fun seekTo(positionMs: Long) {", "    fun seekBy(seconds: Int) {",
            seekto, "seek bar saves immediately", already="saveTrackPosition(it.uri, target)")
seekby = r'''    fun seekBy(seconds: Int) {
        val player = _controller.value ?: return
        val max = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (player.currentPosition + seconds.toLong() * 1_000L).coerceIn(0L, max)
        player.seekTo(target)
        _currentTrack.value?.let { saveTrackPosition(it.uri, target) }
    }

'''
s = between(s, "    fun seekBy(seconds: Int) {", "    fun next(queue: List<AudioTrackEntity> = tracks.value) {",
            seekby, "skip button saves immediately", already="seconds.toLong() * 1_000L")
nextfn = r'''    fun next(queue: List<AudioTrackEntity> = tracks.value) {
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

'''
s = between(s, "    fun next(queue: List<AudioTrackEntity> = tracks.value) {",
            "    fun previous(queue: List<AudioTrackEntity> = tracks.value) {",
            nextfn, "next saves old track", already="saveTrackPosition(current.uri, player.currentPosition)")
prevfn = r'''    fun previous(queue: List<AudioTrackEntity> = tracks.value) {
        val player = _controller.value ?: return
        val active = queue.filterNot { it.isTrashed }
        val current = _currentTrack.value
        if (current != null) saveTrackPosition(current.uri, player.currentPosition)
        if (active.isEmpty()) {
            if (player.hasPreviousMediaItem()) player.seekToPreviousMediaItem()
            return
        }
        val index = active.indexOfFirst { it.uri == current?.uri }
        val previousIndex = if (index < 0) active.lastIndex else (index - 1 + active.size) % active.size
        playTrack(active[previousIndex], active)
    }

'''
s = between(s, "    fun previous(queue: List<AudioTrackEntity> = tracks.value) {",
            "    fun toggleRepeat() {", prevfn, "previous saves old track",
            already="saveTrackPosition(current.uri, player.currentPosition)")

skipfn = r'''    fun setSkipSeconds(seconds: Int) {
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

'''
s = between(s, "    fun setSkipSeconds(seconds: Int) {", "    fun setSleepTimer(minutes: Int) {",
            skipfn, "skip settings persistence", already="prefs.edit().putInt(PlaybackService.KEY_SKIP_SECONDS")
sleepfn = r'''    fun setSleepTimer(minutes: Int) {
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

'''
s = between(s, "    fun setSleepTimer(minutes: Int) {", "    fun cancelSleepTimer() {",
            sleepfn, "sleep timer persisted in shared preference")
cancelfn = r'''    fun cancelSleepTimer() {
        _sleepEndsAt.value = 0L
        prefs.edit().remove(PlaybackService.KEY_SLEEP_END).apply()
        runCatching {
            app.startService(
                Intent(app, PlaybackService::class.java).setAction(PlaybackService.ACTION_CANCEL_SLEEP)
            )
        }
    }

'''
s = between(s, "    fun cancelSleepTimer() {", "    fun toggleMute() {",
            cancelfn, "sleep timer cancellation", already="prefs.edit().remove(PlaybackService.KEY_SLEEP_END)")
dupfn = r'''    fun removeDuplicates() = viewModelScope.launch {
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

'''
s = between(s, "    fun removeDuplicates() = viewModelScope.launch {", "    fun trashAll() = viewModelScope.launch {",
            dupfn, "duplicate scan UI state", already="_isRemovingDuplicates.value = true")
s = between(s, "    override fun onCleared() {", "\n}", r'''    override fun onCleared() {
        val player = _controller.value
        val current = _currentTrack.value
        if (player != null && current != null) saveTrackPosition(current.uri, player.currentPosition)
        playbackBuildJob?.cancel()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        pollJob?.cancel()
        super.onCleared()
    }''', "ViewModel final position save", already="playbackBuildJob?.cancel()")
changes[p] = s

# C) Service: same preferences and restoration for physical headset/system next/previous.
p = "app/src/main/java/com/naghambest/hd/playback/PlaybackService.kt"
s = read(p)
s = add_import(s, "import kotlinx.coroutines.Job", "import kotlinx.coroutines.Dispatchers")
s = add_import(s, "import kotlinx.coroutines.withContext", "import kotlinx.coroutines.launch")
listener = r'''        player.addListener(object : Player.Listener {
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
                    persistPosition(newId, newPosition.positionMs)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                mediaItem?.mediaId?.let { restorePosition(it) }
            }
        })
'''
s = between(s, "        player.addListener(object : Player.Listener {",
            "        val activityIntent = Intent(this, com.naghambest.hd.MainActivity::class.java)",
            listener, "Media3 listener saves and restores by track", already="restorePosition(it)")
save = r'''    private fun persistPosition(mediaId: String, positionMs: Long): Job {
        val safe = positionMs.coerceAtLeast(0L)
        getSharedPreferences(POSITION_PREFS, MODE_PRIVATE).edit()
            .putLong("pos_$mediaId", safe)
            .putString("last_played_uri", mediaId)
            .putString("last_track_uri", mediaId)
            .putLong("last_played_pos_ms", safe)
            .apply()
        return serviceScope.launch {
            runCatching {
                NaghamDatabase.get(this@PlaybackService)
                    .audioDao()
                    .updatePosition(mediaId, safe)
            }
        }
    }

    private fun saveCurrentPosition(): Job? {
        val id = player.currentMediaItem?.mediaId ?: return null
        return persistPosition(id, player.currentPosition)
    }

    private fun restorePosition(mediaId: String) {
        serviceScope.launch {
            val prefs = getSharedPreferences(POSITION_PREFS, MODE_PRIVATE)
            val saved = if (prefs.contains("pos_$mediaId")) prefs.getLong("pos_$mediaId", 0L) else {
                runCatching {
                    NaghamDatabase.get(this@PlaybackService).audioDao().byUri(mediaId)?.lastPositionMs ?: 0L
                }.getOrDefault(0L)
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

'''
s = between(s, "    private fun saveCurrentPosition() {", "    override fun onTaskRemoved(rootIntent: Intent?) {",
            save, "service local store and restoration", already="private fun restorePosition(mediaId: String)")
s = once(s,
    "    override fun onDestroy() {\n"
    "        handler.removeCallbacksAndMessages(null)\n"
    "        saveCurrentPosition()\n"
    "        mediaSession?.run {\n"
    "            player.release()\n"
    "            release()\n"
    "        } ?: player.release()\n"
    "        serviceScope.cancel()\n"
    "        mediaSession = null\n"
    "        super.onDestroy()\n"
    "    }",
    "    override fun onDestroy() {\n"
    "        handler.removeCallbacksAndMessages(null)\n"
    "        val finalSave = saveCurrentPosition()\n"
    "        mediaSession?.run {\n"
    "            player.release()\n"
    "            release()\n"
    "        } ?: player.release()\n"
    "        finalSave?.invokeOnCompletion { serviceScope.cancel() } ?: serviceScope.cancel()\n"
    "        mediaSession = null\n"
    "        super.onDestroy()\n"
    "    }",
    "finish final database save before cancelling scope")
s = once(s, '        const val PREFS = "nagham_preferences"',
          '        const val PREFS = "nagham_preferences"\n        const val POSITION_PREFS = "nagham_prefs"',
          "position preference constant")
changes[p] = s

# D) UI performance and settings controls; preserve existing visual theme and LazyColumn.
p = "app/src/main/java/com/naghambest/hd/ui/NaghamScreens.kt"
s = read(p)
s = add_import(s, "import android.content.Intent", "import android.app.Activity")
s = add_import(s, "import kotlinx.coroutines.Dispatchers", "import kotlinx.coroutines.delay")
s = add_import(s, "import kotlinx.coroutines.withContext", "import kotlinx.coroutines.launch")
s = once(s,
    "    val sleepEndsAt by viewModel.sleepEndsAt.collectAsState()\n",
    "    val sleepEndsAt by viewModel.sleepEndsAt.collectAsState()\n"
    "    val openPlayerRequest by viewModel.openPlayerRequest.collectAsState()\n"
    "    val libraryTracks = remember(tracks, sortMode, search) { sortedTracks(tracks, sortMode, search) }\n"
    "    val playbackQueue = remember(tracks, sortMode) { sortedTracks(tracks, sortMode, \"\") }\n",
    "cache sorted track lists")
s = once(s, "    BackHandler(enabled = settingsOpen || page != AppPage.LIBRARY) {",
    "    LaunchedEffect(openPlayerRequest) {\n        if (openPlayerRequest > 0) page = AppPage.PLAYER\n    }\n\n"
    "    BackHandler(enabled = settingsOpen || page != AppPage.LIBRARY) {",
    "open player when launched from a file")
s = s.replace("tracks = sortedTracks(tracks, sortMode, search)", "tracks = libraryTracks")
s = s.replace("viewModel.playTrack(selected, sortedTracks(tracks, sortMode, \"\"))", "viewModel.playTrack(selected, playbackQueue)")
s = s.replace("viewModel.playTrack(it, sortedTracks(tracks, sortMode, \"\"))", "viewModel.playTrack(it, playbackQueue)")
s = s.replace("tracks = sortedTracks(tracks, sortMode, \"\"),", "tracks = playbackQueue")
s = once(s,
    "    val bitmap = remember(artworkPath) {\n"
    "        artworkPath?.let { runCatching { BitmapFactory.decodeFile(it)?.asImageBitmap() }.getOrNull() }\n"
    "    }",
    "    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, artworkPath) {\n"
    "        value = artworkPath?.let { path ->\n"
    "            withContext(Dispatchers.IO) {\n"
    "                runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()\n"
    "            }\n"
    "        }\n"
    "    }",
    "decode artwork off the UI thread")
s = once(s,
    "    var sliderPosition by remember(position) { mutableFloatStateOf(position.toFloat()) }",
    "    var sliderDragging by remember { mutableStateOf(false) }\n"
    "    var sliderPosition by remember { mutableFloatStateOf(position.toFloat()) }\n"
    "    LaunchedEffect(position, sliderDragging) {\n"
    "        if (!sliderDragging) sliderPosition = position.toFloat()\n"
    "    }",
    "preserve slider drag position")
s = once(s,
    "                onValueChange = { sliderPosition = it },\n"
    "                onValueChangeFinished = { viewModel.seekTo(sliderPosition.toLong()) },",
    "                onValueChange = { sliderDragging = true; sliderPosition = it },\n"
    "                onValueChangeFinished = {\n"
    "                    viewModel.seekTo(sliderPosition.toLong())\n"
    "                    sliderDragging = false\n"
    "                },",
    "slider updates persist without fighting drag")
s = once(s, "    val sleepEnd by viewModel.sleepEndsAt.collectAsState()\n",
    "    val sleepEnd by viewModel.sleepEndsAt.collectAsState()\n"
    "    val removingDuplicates by viewModel.isRemovingDuplicates.collectAsState()\n"
    "    val context = LocalContext.current\n",
    "settings duplicate loading state")
s = once(s,
    '        SettingsSection("إدارة المكتبة", Icons.Default.LibraryMusic) {',
    '        SettingsSection("إدارة المكتبة", Icons.Default.LibraryMusic, initiallyExpanded = true) {',
    "expand library settings")
s = once(s,
    '            if (deleteArmed) Text("سيتم نقل الملفات كلها إلى سلة المهملات خلال 4 ثوانٍ؛ لن تُحذف من الهاتف.", color = Danger, fontSize = 10.sp)\n'
    "        }\n\n"
    '        SettingsSection("الترتيب حسب", Icons.Default.Sort) {',
    '            if (deleteArmed) Text("سيتم نقل الملفات كلها إلى سلة المهملات خلال 4 ثوانٍ؛ لن تُحذف من الهاتف.", color = Danger, fontSize = 10.sp)\n'
    "            OutlinedButton(\n"
    "                onClick = viewModel::removeDuplicates,\n"
    "                enabled = !removingDuplicates && libraryCount > 1,\n"
    "                modifier = Modifier.fillMaxWidth(),\n"
    "                border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold),\n"
    "                colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne, disabledContentColor = TextMuted)\n"
    "            ) {\n"
    "                if (removingDuplicates) {\n"
    "                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)\n"
    "                    Spacer(Modifier.width(7.dp))\n"
    "                    Text(\"جارٍ فحص تطابق الملفات…\", fontSize = 11.sp)\n"
    "                } else {\n"
    "                    Icon(Icons.Default.FindReplace, null, modifier = Modifier.size(16.dp))\n"
    "                    Spacer(Modifier.width(5.dp))\n"
    "                    Text(\"فحص وإزالة الملفات المكررة\", fontSize = 11.sp)\n"
    "                }\n"
    "            }\n"
    "        }\n\n"
    '        SettingsSection("الترتيب حسب", Icons.Default.Sort) {',
    "show duplicate removal button")

new_settings = r'''        SettingsSection("مدة التقديم والرجوع", Icons.Default.FastForward, initiallyExpanded = true) {
            Text("حدد مقدار التقديم أو الرجوع عند استخدام الزرين أو أزرار السماعة.", color = TextMuted, fontSize = 10.sp)
            val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
            OutlinedTextField(
                value = skipInput,
                onValueChange = { skipInput = it.filter(Char::isDigit).take(5) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    onDone = {
                        viewModel.setSkipSeconds(skipInput.toIntOrNull()?.coerceIn(1, 86_400) ?: skip)
                        keyboard?.hide()
                    }
                ),
                label = { Text("عدد الثواني") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Champagne, unfocusedBorderColor = Color(0xFF344055),
                    focusedLabelColor = Champagne
                )
            )
            GoldButton("حفظ مدة التقديم والرجوع", Icons.Default.Check) {
                viewModel.setSkipSeconds(skipInput.toIntOrNull()?.coerceIn(1, 86_400) ?: skip)
                keyboard?.hide()
            }
            Text("سيتم تطبيق القيمة نفسها على أزرار المشغل وأزرار السماعة.", color = TextMuted, fontSize = 10.sp)
        }

        SettingsSection("مؤقت النوم", Icons.Default.Bedtime, initiallyExpanded = true) {
            Text("أوقف التشغيل تلقائياً بعد المدة المحددة مع حفظ موضع المقطع الحالي.", color = TextMuted, fontSize = 10.sp)
            OutlinedTextField(
                value = minutesInput,
                onValueChange = { minutesInput = it.filter(Char::isDigit).take(4) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = { Text("مدة المؤقت بالدقائق") },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Champagne, unfocusedBorderColor = Color(0xFF344055),
                    focusedLabelColor = Champagne
                )
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                GoldButton("تشغيل مؤقت النوم", Icons.Default.Timer) {
                    viewModel.setSleepTimer(minutesInput.toIntOrNull()?.coerceIn(1, 1_440) ?: 30)
                }
                OutlinedButton(
                    onClick = viewModel::cancelSleepTimer,
                    border = androidx.compose.foundation.BorderStroke(1.dp, Danger),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger)
                ) { Text("إلغاء المؤقت", fontSize = 11.sp) }
            }
            if (sleepEnd > System.currentTimeMillis()) {
                Text(
                    "المؤقت نشط · المتبقي ${formatTime((sleepEnd - System.currentTimeMillis()).coerceAtLeast(0L))}",
                    color = Champagne, fontSize = 11.sp
                )
            } else {
                Text("مؤقت النوم غير نشط", color = TextMuted, fontSize = 10.sp)
            }
        }

        SettingsSection("فتح الملفات الصوتية افتراضياً", Icons.Default.FolderOpen) {
            Text(
                "يمكن فتح ملفات الصوت من مدير الملفات. لتعيين نغم الأفضل، اختره ثم اختر «دائماً» عندما يعرض Android نافذة اختيار التطبيق.",
                color = TextMuted, fontSize = 10.sp
            )
            OutlinedButton(
                onClick = {
                    val settingsIntent = Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                    runCatching { context.startActivity(settingsIntent) }.onFailure {
                        val fallback = Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${context.packageName}")
                        )
                        runCatching { context.startActivity(fallback) }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne)
            ) {
                Icon(Icons.Default.OpenInNew, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("فتح إعدادات التطبيقات الافتراضية", fontSize = 11.sp)
            }
        }

'''
s = between(s, '        SettingsSection("مدة التقديم والرجوع", Icons.Default.FastForward) {',
            '        Text("نغم الأفضل HD', new_settings, "separate skip and sleep settings",
            already='SettingsSection("مؤقت النوم", Icons.Default.Bedtime')
s = once(s,
    "private fun SettingsSection(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, content: @Composable ColumnScope.() -> Unit) {\n"
    "    var expanded by remember { mutableStateOf(false) }",
    "private fun SettingsSection(\n"
    "    title: String,\n"
    "    icon: androidx.compose.ui.graphics.vector.ImageVector,\n"
    "    initiallyExpanded: Boolean = false,\n"
    "    content: @Composable ColumnScope.() -> Unit\n"
    ") {\n"
    "    var expanded by remember { mutableStateOf(initiallyExpanded) }",
    "settings section expansion parameter")
changes[p] = s

# E) Register ACTION_VIEW in activity and manifest for audio files.
p = "app/src/main/java/com/naghambest/hd/MainActivity.kt"
s = read(p)
s = add_import(s, "import android.content.Intent", "import android.Manifest")
s = once(s,
    "        viewModel = ViewModelProvider(this)[NaghamViewModel::class.java]\n",
    "        viewModel = ViewModelProvider(this)[NaghamViewModel::class.java]\n"
    "        handleAudioIntent(intent)\n",
    "handle audio intent on launch")
s = once(s, "    override fun onResume() {",
    "    override fun onNewIntent(intent: Intent) {\n"
    "        super.onNewIntent(intent)\n"
    "        setIntent(intent)\n"
    "        handleAudioIntent(intent)\n"
    "    }\n\n"
    "    private fun handleAudioIntent(source: Intent?) {\n"
    "        if (source?.action == Intent.ACTION_VIEW) source.data?.let(viewModel::openAudio)\n"
    "    }\n\n"
    "    override fun onResume() {",
    "handle audio intent when app already exists")
changes[p] = s

p = "app/src/main/AndroidManifest.xml"
s = read(p)
s = once(s,
    '            android:name=".MainActivity"\n'
    '            android:configChanges="orientation|screenSize|keyboardHidden"\n'
    '            android:exported="true"\n'
    '            android:screenOrientation="unspecified">\n'
    '            <intent-filter>\n'
    '                <action android:name="android.intent.action.MAIN" />\n'
    '                <category android:name="android.intent.category.LAUNCHER" />\n'
    '            </intent-filter>',
    '            android:name=".MainActivity"\n'
    '            android:configChanges="orientation|screenSize|keyboardHidden"\n'
    '            android:exported="true"\n'
    '            android:launchMode="singleTop"\n'
    '            android:screenOrientation="unspecified">\n'
    '            <intent-filter>\n'
    '                <action android:name="android.intent.action.MAIN" />\n'
    '                <category android:name="android.intent.category.LAUNCHER" />\n'
    '            </intent-filter>\n'
    '            <intent-filter>\n'
    '                <action android:name="android.intent.action.VIEW" />\n'
    '                <category android:name="android.intent.category.DEFAULT" />\n'
    '                <category android:name="android.intent.category.BROWSABLE" />\n'
    '                <data android:mimeType="audio/*" />\n'
    '            </intent-filter>',
    "audio MIME type intent filter")
changes[p] = s

# Fail closed before writing if any required implementation is missing.
required = {
    "app/src/main/java/com/naghambest/hd/data/AudioRepository.kt":
        ["contentSha256", "MessageDigest", "تطابق كامل ببصمة SHA-256"],
    "app/src/main/java/com/naghambest/hd/NaghamViewModel.kt":
        ["saveTrackPosition", "savedPositionFor", "playbackBuildJob", "_isRemovingDuplicates", "fun openAudio"],
    "app/src/main/java/com/naghambest/hd/playback/PlaybackService.kt":
        ["POSITION_PREFS", "persistPosition", "restorePosition", "onMediaItemTransition", "finalSave?.invokeOnCompletion"],
    "app/src/main/java/com/naghambest/hd/ui/NaghamScreens.kt":
        ["فحص وإزالة الملفات المكررة", "حفظ مدة التقديم والرجوع", "مؤقت النوم", "فتح الملفات الصوتية افتراضياً", "sliderDragging"],
    "app/src/main/java/com/naghambest/hd/MainActivity.kt":
        ["Intent.ACTION_VIEW", "viewModel::openAudio"],
    "app/src/main/AndroidManifest.xml":
        ['android:mimeType="audio/*"', 'android:launchMode="singleTop"']
}
for rel, tokens in required.items():
    for token in tokens:
        if token not in changes[rel]:
            raise SystemExit(f"VALIDATION FAILED: {rel} missing {token}")

for rel, content in changes.items():
    target = ROOT / rel
    target.write_text(content, encoding="utf-8")
    print("UPDATED:", rel)

print(f"OK: {len(changes)} source files patched and validated.")
