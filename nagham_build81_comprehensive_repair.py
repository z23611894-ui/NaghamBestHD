#!/usr/bin/env python3
# NaghamBestHD Build 81 comprehensive source repair
# Applies only to the exact Build 81 source commit. No files are deleted or moved.
from pathlib import Path
import subprocess
import sys

BASE = "fd5432ab300e5acf828ed8efa10001172b596183"
ROOT = Path.cwd()

FILES = {
    "video_ui": ROOT / "app/src/main/java/com/nagham/videoplayer/ui/VideoApp.kt",
    "video_service": ROOT / "app/src/main/java/com/nagham/videoplayer/playback/VideoPlaybackService.kt",
    "audio_ui": ROOT / "app/src/main/java/com/naghambest/hd/ui/NaghamScreens.kt",
    "audio_vm": ROOT / "app/src/main/java/com/naghambest/hd/NaghamViewModel.kt",
}

def run(*args):
    return subprocess.check_output(args, cwd=ROOT, text=True).strip()

def replace_once(src, old, new, label):
    count = src.count(old)
    if count != 1:
        raise RuntimeError(f"{label}: expected one exact match, found {count}. No files were written.")
    return src.replace(old, new, 1)

def main():
    if not (ROOT / ".git").exists():
        raise SystemExit("شغّل السكربت من جذر مستودع NaghamBestHD.")
    head = run("git", "rev-parse", "HEAD")
    if head != BASE:
        raise SystemExit(
            "توقف آمن: هذا الإصلاح مخصص لمصدر Build 81 فقط.\n"
            f"المطلوب: {BASE}\nالموجود: {head}\n"
            "لا تطبّقه فوق فرع آخر أو فوق ملفات مختلفة."
        )
    for label, path in FILES.items():
        if not path.is_file():
            raise SystemExit(f"ملف مطلوب غير موجود: {path.relative_to(ROOT)}")
        rel = str(path.relative_to(ROOT))
        dirty = subprocess.run(["git", "diff", "--quiet", "HEAD", "--", rel], cwd=ROOT).returncode
        staged = subprocess.run(["git", "diff", "--cached", "--quiet", "--", rel], cwd=ROOT).returncode
        if dirty != 0 or staged != 0:
            raise SystemExit(f"توقف آمن: الملف عليه تعديلات سابقة: {rel}")

    data = {k: p.read_text(encoding="utf-8") for k, p in FILES.items()}

    # VIDEO UI: keep navigation origin (videos root or the exact opened folder).
    s = data["video_ui"]
    s = replace_once(
        s,
        '''private val videoThumbCache = object : LruCache<String, Bitmap>(6 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
}''',
        '''private val videoThumbnailDispatcher = Dispatchers.IO.limitedParallelism(2)
private val videoThumbCache = object : LruCache<String, Bitmap>(10 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
}''',
        "video thumbnail cache"
    )
    s = replace_once(
        s,
        '''    var page by rememberSaveable { mutableStateOf("videos") }
    var selectedFolderKey by rememberSaveable { mutableStateOf<String?>(null) }''',
        '''    var page by rememberSaveable { mutableStateOf("videos") }
    var selectedFolderKey by rememberSaveable { mutableStateOf<String?>(null) }
    var playerReturnPage by rememberSaveable { mutableStateOf("videos") }
    var playerReturnFolderKey by rememberSaveable { mutableStateOf<String?>(null) }''',
        "video navigation state"
    )
    s = replace_once(
        s,
        '''    val lastVideo = remember(videos, lastUri) { videos.firstOrNull { it.uri == lastUri } }
    val selectedFolder = folders.firstOrNull { it.key == selectedFolderKey }
    val query = search.trim().lowercase(Locale.ROOT)
    val filteredVideos = remember(videos, query, sortMode) {
        val found = videos.filter { query.isBlank() || it.title.lowercase(Locale.ROOT).contains(query) || it.relativePath.lowercase(Locale.ROOT).contains(query) }
        when (sortMode) {
            "oldest" -> found.sortedBy { it.dateAddedSec }
            "name_asc" -> found.sortedBy { it.title.lowercase(Locale.ROOT) }
            "name_desc" -> found.sortedByDescending { it.title.lowercase(Locale.ROOT) }
            "longest" -> found.sortedByDescending { it.durationMs }
            "shortest" -> found.sortedBy { it.durationMs }
            "largest" -> found.sortedByDescending { it.sizeBytes }
            "added" -> found.sortedByDescending { it.dateAddedSec }
            else -> found.sortedByDescending { it.dateModifiedSec }
        }
    }''',
        '''    val lastVideo = remember(videos, lastUri) { videos.firstOrNull { it.uri == lastUri } }
    val selectedFolder = folders.firstOrNull { it.key == selectedFolderKey }
    val closeVideoPlayer: () -> Unit = {
        viewModel.onPlayerScreenClosed()
        page = playerReturnPage
        selectedFolderKey = playerReturnFolderKey
    }
    val openVideo: (VideoTrackEntity, List<VideoTrackEntity>) -> Unit = { item, queue ->
        playerReturnPage = page
        playerReturnFolderKey = selectedFolderKey
        viewModel.playVideo(item, queue)
        page = "player"
    }
    val query = search.trim().lowercase(Locale.ROOT)
    val filteredVideos by produceState(
        initialValue = emptyList<VideoTrackEntity>(),
        key1 = videos,
        key2 = query,
        key3 = sortMode
    ) {
        if (query.isNotBlank()) delay(120L)
        value = withContext(Dispatchers.Default) {
            val found = videos.filter {
                query.isBlank() ||
                    it.title.lowercase(Locale.ROOT).contains(query) ||
                    it.relativePath.lowercase(Locale.ROOT).contains(query)
            }
            when (sortMode) {
                "oldest" -> found.sortedBy { it.dateAddedSec }
                "name_asc" -> found.sortedBy { it.title.lowercase(Locale.ROOT) }
                "name_desc" -> found.sortedByDescending { it.title.lowercase(Locale.ROOT) }
                "longest" -> found.sortedByDescending { it.durationMs }
                "shortest" -> found.sortedBy { it.durationMs }
                "largest" -> found.sortedByDescending { it.sizeBytes }
                "added" -> found.sortedByDescending { it.dateAddedSec }
                else -> found.sortedByDescending { it.dateModifiedSec }
            }
        }
    }''',
        "background video filtering and sorting"
    )
    s = replace_once(
        s,
        '''        if (openPlayerRequest) {
            page = "player"
            viewModel.consumeOpenPlayerRequest()
        }''',
        '''        if (openPlayerRequest) {
            playerReturnPage = "videos"
            playerReturnFolderKey = null
            page = "player"
            viewModel.consumeOpenPlayerRequest()
        }''',
        "external video open route"
    )
    s = replace_once(
        s,
        '''            page == "player" -> { viewModel.onPlayerScreenClosed(); page = "videos" }''',
        '''            page == "player" -> closeVideoPlayer()''',
        "video system back route"
    )
    s = replace_once(
        s,
        '''                        selected = false, onClick = { if (lastVideo != null) { viewModel.playVideo(lastVideo); page = "player" } else page = "videos" },''',
        '''                        selected = false, onClick = {
                            if (lastVideo != null) {
                                playerReturnPage = "videos"
                                playerReturnFolderKey = null
                                viewModel.playVideo(lastVideo)
                                page = "player"
                            } else page = "videos"
                        },''',
        "resume last video route"
    )
    s = replace_once(
        s,
        '''                    onBack = { viewModel.onPlayerScreenClosed(); page = "videos" },''',
        '''                    onBack = closeVideoPlayer,''',
        "video player back callback"
    )
    s = replace_once(
        s,
        '''                                onOpen = { viewModel.playVideo(it, selectedFolder.items); page = "player" },''',
        '''                                onOpen = { openVideo(it, selectedFolder.items) },''',
        "folder video open"
    )
    s = replace_once(
        s,
        '''                            onOpen = { viewModel.playVideo(it, filteredVideos); page = "player" },''',
        '''                            onOpen = { openVideo(it, filteredVideos) },''',
        "main video open"
    )
    s = replace_once(
        s,
        '''                    items(list, key = { it.uri }) { item -> VideoFileCard(item, onClick = { com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(diagnosticContext, "اختيار فيديو: ${item.title}"); onOpen(item) }, onActions = { onActions(item) }) }''',
        '''                    items(list, key = { it.uri }, contentType = { "video-row" }) { item ->
                        VideoFileCard(
                            item,
                            onClick = {
                                com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(diagnosticContext, "اختيار فيديو: ${item.title}")
                                onOpen(item)
                            },
                            onActions = { onActions(item) }
                        )
                    }''',
        "stable video row content type"
    )
    s = replace_once(
        s,
        '''            value = withContext(Dispatchers.IO) {
                videoThumbCache.get(uriText) ?: runCatching {''',
        '''            value = withContext(videoThumbnailDispatcher) {
                videoThumbCache.get(uriText) ?: runCatching {''',
        "bounded thumbnail decoding"
    )
    s = replace_once(
        s,
        '''        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, color = SoftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)''',
        '''        Column(Modifier.weight(1f).padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, color = SoftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)''',
        "video row text bounds"
    )
    s = replace_once(
        s,
        '''                        PlayerControl(if (audioOnly) Icons.Default.Headphones else Icons.Default.Headset, "الصوت فقط") {''',
        '''                        PlayerControl(if (audioOnly) Icons.Default.Headphones else Icons.Default.Headset, "الصوت فقط", modifier = Modifier.weight(1f)) {''',
        "player audio control width"
    )
    s = replace_once(
        s,
        '''                        PlayerControl(Icons.Default.SkipPrevious, "السابق") { viewModel.previousVideo() }''',
        '''                        PlayerControl(Icons.Default.SkipPrevious, "السابق", modifier = Modifier.weight(1f)) { viewModel.previousVideo() }''',
        "player previous control width"
    )
    s = replace_once(
        s,
        '''                        PlayerControl(if (playing) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled, if (playing) "إيقاف" else "تشغيل",
                            large = true) { viewModel.togglePlayPause() }''',
        '''                        PlayerControl(if (playing) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled, if (playing) "إيقاف" else "تشغيل",
                            large = true, modifier = Modifier.weight(1f)) { viewModel.togglePlayPause() }''',
        "player play control width"
    )
    s = replace_once(
        s,
        '''                        PlayerControl(Icons.Default.SkipNext, "التالي") { viewModel.nextVideo() }''',
        '''                        PlayerControl(Icons.Default.SkipNext, "التالي", modifier = Modifier.weight(1f)) { viewModel.nextVideo() }''',
        "player next control width"
    )
    s = replace_once(
        s,
        '''                        PlayerControl(Icons.Default.Lock, "قفل") { locked = true; controlsVisible = false }''',
        '''                        PlayerControl(Icons.Default.Lock, "قفل", modifier = Modifier.weight(1f)) { locked = true; controlsVisible = false }''',
        "player lock control width"
    )
    s = replace_once(
        s,
        '''    large: Boolean = false,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    TextButton(onClick = {
        com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(context, "زر مشغل الفيديو: $label")
        onClick()
    }, contentPadding = PaddingValues(horizontal = 3.dp, vertical = 2.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = if (active) AccentPink else SoftText, modifier = Modifier.size(if (large) 36.dp else 23.dp))
            Text(label, color = if (active) AccentPink else MutedText, fontSize = 8.sp)
        }
    }
}''',
        '''    large: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    TextButton(modifier = modifier, onClick = {
        com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(context, "زر مشغل الفيديو: $label")
        onClick()
    }, contentPadding = PaddingValues(horizontal = 1.dp, vertical = 2.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = if (active) AccentPink else SoftText, modifier = Modifier.size(if (large) 36.dp else 23.dp))
            Text(label, color = if (active) AccentPink else MutedText, fontSize = 8.sp,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}''',
        "bounded player control component"
    )
    data["video_ui"] = s

    # VIDEO SERVICE: seek to the closest sync sample for quicker local-file seeking.
    s = data["video_service"]
    s = replace_once(
        s,
        '''import androidx.media3.exoplayer.ExoPlayer''',
        '''import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters''',
        "seek parameters import"
    )
    s = replace_once(
        s,
        '''            .build()
            .apply { setWakeMode(C.WAKE_MODE_LOCAL) }''',
        '''            .build()
            .apply {
                setSeekParameters(SeekParameters.CLOSEST_SYNC)
                setWakeMode(C.WAKE_MODE_LOCAL)
            }''',
        "fast sync-point seek configuration"
    )
    data["video_service"] = s

    # AUDIO UI: preserve the source page and exact queue (library/favorites/summaries).
    s = data["audio_ui"]
    s = replace_once(
        s,
        '''    var page by rememberSaveable { mutableStateOf(AppPage.LIBRARY) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }''',
        '''    var page by rememberSaveable { mutableStateOf(AppPage.LIBRARY) }
    var playerReturnPage by rememberSaveable { mutableStateOf(AppPage.LIBRARY) }
    var activePlaybackQueue by remember { mutableStateOf<List<AudioTrackEntity>>(emptyList()) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }''',
        "audio return-page state"
    )
    s = replace_once(
        s,
        '''    val libraryListState = rememberLazyListState()
    var search by rememberSaveable { mutableStateOf("") }''',
        '''    val libraryListState = rememberLazyListState()
    val summaryListState = rememberLazyListState()
    var search by rememberSaveable { mutableStateOf("") }''',
        "stable summaries scroll state"
    )
    s = replace_once(
        s,
        '''    val selectSort: (SortMode) -> Unit = { mode ->
        sortMode = mode
        if (mode == SortMode.NEWEST_METADATA || mode == SortMode.OLDEST_METADATA) viewModel.refreshMetadataDates()
    }
    LaunchedEffect(openPlayerRequest) {
        if (openPlayerRequest > 0) page = AppPage.PLAYER
    }''',
        '''    val selectSort: (SortMode) -> Unit = { mode ->
        sortMode = mode
        if (mode == SortMode.NEWEST_METADATA || mode == SortMode.OLDEST_METADATA) viewModel.refreshMetadataDates()
    }
    val startAudioTrack: (AudioTrackEntity, List<AudioTrackEntity>, AppPage) -> Unit = { selected, queue, sourcePage ->
        activePlaybackQueue = queue
        playerReturnPage = sourcePage
        viewModel.playTrack(selected, queue)
        page = AppPage.PLAYER
    }
    LaunchedEffect(openPlayerRequest) {
        if (openPlayerRequest > 0) {
            val selected = current ?: lastSavedTrack
            if (selected != null) {
                val fromSummaries = selected.durationMs >= 3_600_000L
                val queue = if (fromSummaries) summaryTracks else visiblePlaybackQueue
                activePlaybackQueue = queue
                playerReturnPage = if (fromSummaries) AppPage.SUMMARIES else AppPage.LIBRARY
            }
            page = AppPage.PLAYER
        }
    }''',
        "audio player launch source"
    )
    s = replace_once(
        s,
        '''    BackHandler(enabled = playlistOpen || settingsOpen || page != AppPage.LIBRARY) {
        when {
            playlistOpen -> playlistOpen = false
            settingsOpen -> settingsOpen = false
            else -> page = AppPage.LIBRARY
        }
    }''',
        '''    BackHandler(enabled = playlistOpen || settingsOpen || page != AppPage.LIBRARY) {
        when {
            playlistOpen -> playlistOpen = false
            settingsOpen -> settingsOpen = false
            page == AppPage.PLAYER -> page = playerReturnPage
            else -> page = AppPage.LIBRARY
        }
    }''',
        "audio system back route"
    )
    s = replace_once(
        s,
        '''                    onTrackClick = { selected -> viewModel.playTrack(selected, visiblePlaybackQueue); page = AppPage.PLAYER },''',
        '''                    onTrackClick = { selected -> startAudioTrack(selected, visiblePlaybackQueue, AppPage.LIBRARY) },''',
        "audio library playback queue"
    )
    s = replace_once(
        s,
        '''                    onResume = {
                        (current ?: lastSavedTrack)?.let { viewModel.playTrack(it, visiblePlaybackQueue); page = AppPage.PLAYER }
                    },''',
        '''                    onResume = {
                        (current ?: lastSavedTrack)?.let { selected ->
                            val fromSummaries = selected.durationMs >= 3_600_000L
                            startAudioTrack(
                                selected,
                                if (fromSummaries) summaryTracks else visiblePlaybackQueue,
                                if (fromSummaries) AppPage.SUMMARIES else AppPage.LIBRARY
                            )
                        }
                    },''',
        "resume audio source queue"
    )
    s = replace_once(
        s,
        '''                    onOpenPlayer = { page = AppPage.PLAYER },''',
        '''                    onOpenPlayer = {
                        (current ?: lastSavedTrack)?.let { selected ->
                            val fromSummaries = selected.durationMs >= 3_600_000L
                            startAudioTrack(
                                selected,
                                if (fromSummaries) summaryTracks else visiblePlaybackQueue,
                                if (fromSummaries) AppPage.SUMMARIES else AppPage.LIBRARY
                            )
                        } ?: run {
                            activePlaybackQueue = visiblePlaybackQueue
                            playerReturnPage = AppPage.LIBRARY
                            page = AppPage.PLAYER
                        }
                    },''',
        "mini player source queue"
    )
    s = replace_once(
        s,
        '''                    listState = rememberLazyListState(),
                    tracks = summaryTracks,''',
        '''                    listState = summaryListState,
                    tracks = summaryTracks,''',
        "stable summary list state"
    )
    s = replace_once(
        s,
        '''                    onTrackClick = { selected ->
                        viewModel.playTrack(selected, playbackQueue)
                        page = AppPage.PLAYER
                    },''',
        '''                    onTrackClick = { selected ->
                        startAudioTrack(selected, summaryTracks, AppPage.SUMMARIES)
                    },''',
        "summary playback queue"
    )
    s = replace_once(
        s,
        '''                    tracks = visiblePlaybackQueue,
                    current = current,
                    libraryCount = tracks.size,
                    onLibrary = { page = AppPage.LIBRARY },''',
        '''                    tracks = activePlaybackQueue.ifEmpty { visiblePlaybackQueue },
                    current = current,
                    libraryCount = tracks.size,
                    onLibrary = { page = playerReturnPage },''',
        "player uses active source queue"
    )
    s = replace_once(
        s,
        '''                    onPlayer = { page = AppPage.PLAYER },''',
        '''                    onPlayer = {
                        (current ?: lastSavedTrack)?.let { selected ->
                            val fromSummaries = selected.durationMs >= 3_600_000L
                            startAudioTrack(
                                selected,
                                if (fromSummaries) summaryTracks else visiblePlaybackQueue,
                                if (fromSummaries) AppPage.SUMMARIES else AppPage.LIBRARY
                            )
                        } ?: run {
                            activePlaybackQueue = visiblePlaybackQueue
                            playerReturnPage = AppPage.LIBRARY
                            page = AppPage.PLAYER
                        }
                    },''',
        "bottom navigation player route"
    )
    s = replace_once(
        s,
        '''                onSelect = { selected -> viewModel.playTrack(selected, visiblePlaybackQueue) },''',
        '''                onSelect = {
                    activePlaybackQueue = playbackQueue
                    playerReturnPage = AppPage.LIBRARY
                    viewModel.playTrack(it, playbackQueue)
                },''',
        "playlist selection queue"
    )
    s = replace_once(
        s,
        '''            Text(track.title, color = if (isCurrent) Champagne else TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)''',
        '''            Text(track.title, color = if (isCurrent) Champagne else TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)''',
        "audio filename wrapping"
    )
    s = replace_once(
        s,
        '''        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("ملف صوتي رقم ${track.trackNumber}",''',
        '''        Column(Modifier.weight(1f).padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("ملف صوتي رقم ${track.trackNumber}",''',
        "audio row text bounds"
    )
    data["audio_ui"] = s

    # AUDIO VIEWMODEL: notification/headset next/previous use the queue that started playback.
    s = data["audio_vm"]
    s = replace_once(
        s,
        '''    private var playbackBuildJob: Job? = null
    private var playRequestVersion = 0L''',
        '''    private var playbackBuildJob: Job? = null
    private var playRequestVersion = 0L
    @Volatile private var activePlaybackQueue: List<AudioTrackEntity> = emptyList()''',
        "audio active queue field"
    )
    s = replace_once(
        s,
        '''        val playable = (queue.filterNot { it.isTrashed } + track).distinctBy { it.uri }
        if (playable.isEmpty()) return''',
        '''        val playable = (queue.filterNot { it.isTrashed } + track).distinctBy { it.uri }
        if (playable.isEmpty()) return
        activePlaybackQueue = playable''',
        "audio queue capture"
    )
    s = replace_once(
        s,
        '''    fun next(queue: List<AudioTrackEntity> = tracks.value) {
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
    }''',
        '''    fun next(queue: List<AudioTrackEntity>? = null) {
        val player = _controller.value ?: return
        val active = (queue ?: activePlaybackQueue.takeIf { it.isNotEmpty() } ?: tracks.value)
            .filterNot { it.isTrashed }
        val current = _currentTrack.value
        if (current != null) saveTrackPosition(current.uri, player.currentPosition)
        if (active.isEmpty()) return
        val index = active.indexOfFirst { it.uri == current?.uri }
        val nextIndex = if (index < 0) 0 else (index + 1) % active.size
        playTrack(active[nextIndex], active)
    }

    fun previous(queue: List<AudioTrackEntity>? = null) {
        val player = _controller.value ?: return
        val active = (queue ?: activePlaybackQueue.takeIf { it.isNotEmpty() } ?: tracks.value)
            .filterNot { it.isTrashed }
        val current = _currentTrack.value
        if (current != null) saveTrackPosition(current.uri, player.currentPosition)
        if (active.isEmpty()) return
        val index = active.indexOfFirst { it.uri == current?.uri }
        val previousIndex = if (index <= 0) active.lastIndex else index - 1
        if (previousIndex >= 0 && previousIndex < active.size) {
            playTrack(active[previousIndex], active)
        }
    }''',
        "audio next and previous queue scope"
    )
    data["audio_vm"] = s

    # Write only after every exact anchor has passed.
    for key, path in FILES.items():
        path.write_text(data[key], encoding="utf-8")
    print("[OK] تم تطبيق إصلاحات Build 81 على أربعة ملفات.")
    print("الخطوة التالية: نفّذ git diff --check ثم افحص git diff قبل الرفع.")

if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        print("[STOP]", exc, file=sys.stderr)
        sys.exit(2)
