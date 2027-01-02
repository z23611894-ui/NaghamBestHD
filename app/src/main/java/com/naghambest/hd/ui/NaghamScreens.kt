@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.naghambest.hd

import androidx.compose.ui.res.painterResource

import android.graphics.BitmapFactory
import android.util.LruCache

import android.media.MediaMetadataRetriever

import android.graphics.Bitmap

import android.app.Activity
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.RepeatMode
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.Image

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll



import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale


import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged

import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.drawscope.Stroke
import com.naghambest.hd.data.AudioTrackEntity
import com.naghambest.hd.data.AudioArtworkEntity
import com.naghambest.hd.data.NaghamDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first


import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import com.nagham.theme.NaghamPalette
import com.nagham.theme.NaghamThemePicker

private val Obsidian: Color get() = NaghamPalette.background
private val SurfaceDark: Color get() = NaghamPalette.surface
private val CardDark: Color get() = NaghamPalette.card
private val Champagne: Color get() = NaghamPalette.accent
private val RoyalGold: Color get() = NaghamPalette.accentStrong
private val DeepGold: Color get() = NaghamPalette.accentMuted
private val TextMain: Color get() = NaghamPalette.text
private val TextMuted: Color get() = NaghamPalette.muted
private val Gem: Color get() = NaghamPalette.button
private val GemActive: Color get() = NaghamPalette.buttonActive
private val Danger: Color get() = NaghamPalette.danger

private val NaghamOrangeBrush = Brush.verticalGradient(
    listOf(Color(0xFF15213A), Color(0xFF98512E), Color(0xFFD98745))
)
private val NaghamOrangeBorder = Color(0xFFE0A15D)
private val audioArtworkDispatcher = Dispatchers.IO.limitedParallelism(2)
private val audioArtworkCache = object : LruCache<String, Bitmap>(12 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
}
private val audioArtworkMisses = LruCache<String, Boolean>(512)


private enum class AppPage { LIBRARY, FAVORITES, SUMMARIES, PLAYER, TRASH, CONVERTER, COLOR_PREVIEW, ERROR_REPORTS }

private enum class SortMode(val title: String, val key: Int) {
    NEWEST_DEVICE("الأحدث تنزيلاً على الهاتف", 0),
    OLDEST_DEVICE("الأقدم تنزيلاً على الهاتف", 1),
    NEWEST_MODIFIED("الأحدث في تاريخ تعديل الملف", 2),
    OLDEST_MODIFIED("الأقدم في تاريخ تعديل الملف", 3),
    NEWEST_METADATA("الأحدث حسب التاريخ المكتوب في الملف", 4),
    OLDEST_METADATA("الأقدم حسب التاريخ المكتوب في الملف", 5),
    DOWNLOADS_NEWEST("مجلد التنزيلات الأحدث أولاً", 6),
    NAME_ASC("الاسم تصاعدي (أ - ي)", 7),
    NAME_DESC("الاسم تنازلي (ي - أ)", 8),
    LONGEST("الأطول مدة أولاً", 9),
    SHORTEST("الأقصر مدة أولاً", 10),
    BIGGEST("الأكبر حجماً أولاً", 11);

    companion object {
        fun fromKey(key: Int) = entries.firstOrNull { it.key == key } ?: NEWEST_DEVICE
    }
}

private fun sortedTracks(source: List<AudioTrackEntity>, sort: SortMode, query: String): List<AudioTrackEntity> {
    val filtered = if (query.isBlank()) source else source.filter { it.title.contains(query.trim(), ignoreCase = true) }
    return when (sort) {
        SortMode.NEWEST_DEVICE -> filtered.sortedByDescending { it.dateAddedSec }
        SortMode.OLDEST_DEVICE -> filtered.sortedBy { it.dateAddedSec }
        SortMode.NEWEST_MODIFIED -> filtered.sortedByDescending { it.dateModifiedSec }
        SortMode.OLDEST_MODIFIED -> filtered.sortedBy { it.dateModifiedSec }
        SortMode.NEWEST_METADATA -> filtered.sortedByDescending { it.metadataDateMs ?: it.dateAddedSec * 1_000L }
        SortMode.OLDEST_METADATA -> filtered.sortedBy { it.metadataDateMs ?: it.dateAddedSec * 1_000L }
        SortMode.DOWNLOADS_NEWEST -> filtered.sortedWith(
            compareByDescending<AudioTrackEntity> { it.relativePath.contains("download", true) }
                .thenByDescending { it.dateAddedSec }
        )
        SortMode.NAME_ASC -> filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        SortMode.NAME_DESC -> filtered.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.title })
        SortMode.LONGEST -> filtered.sortedByDescending { it.durationMs }
        SortMode.SHORTEST -> filtered.sortedBy { it.durationMs }
        SortMode.BIGGEST -> filtered.sortedByDescending { it.sizeBytes }
    }
}

@Composable
fun NaghamTheme(content: @Composable () -> Unit) {
    val scheme = if (NaghamPalette.mode == "light") {
        lightColorScheme(
            primary = Champagne, onPrimary = Color.White,
            secondary = RoyalGold, onSecondary = Color.White,
            background = Obsidian, onBackground = TextMain,
            surface = SurfaceDark, onSurface = TextMain, error = Danger
        )
    } else {
        darkColorScheme(
            primary = Champagne, onPrimary = Obsidian,
            secondary = RoyalGold, onSecondary = Obsidian,
            background = Obsidian, onBackground = TextMain,
            surface = SurfaceDark, onSurface = TextMain, error = Danger
        )
    }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides androidx.compose.ui.unit.Density(density.density, fontScale = density.fontScale),
        LocalOverscrollFactory provides null
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

@Composable
fun NaghamApp(viewModel: NaghamViewModel) {
    val context = LocalContext.current
    val tracks by viewModel.tracks.collectAsState()
    val trash by viewModel.trash.collectAsState()
    val current by viewModel.currentTrack.collectAsState()
    val lastSavedTrack by viewModel.lastSavedTrack.collectAsState()
    val message by viewModel.message.collectAsState()
    val sleepEndsAt by viewModel.sleepEndsAt.collectAsState()
    val openPlayerRequest by viewModel.openPlayerRequest.collectAsState()
    var page by rememberSaveable { mutableStateOf(AppPage.LIBRARY) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var settingsSubpageReturn by rememberSaveable { mutableStateOf(false) }
    var settingsReturnPage by rememberSaveable {
        mutableStateOf(AppPage.LIBRARY)
    }

    val openSettings: () -> Unit = {
        settingsReturnPage = page
        settingsSubpageReturn = false
        settingsOpen = true
    }

    val returnToSettings: () -> Unit = {
        page = settingsReturnPage
        settingsSubpageReturn = false
        settingsOpen = true
    }
    var displayWidthScale by rememberSaveable {
        mutableFloatStateOf(
            context.getSharedPreferences("nagham_preferences", 0)
                .getFloat("display_width_scale", 1.0f).coerceIn(0.70f, 1.30f)
        )
    }
    var playlistOpen by rememberSaveable { mutableStateOf(false) }
    var showFavorites by rememberSaveable { mutableStateOf(false) }
    var playerReturnPage by rememberSaveable { mutableStateOf(AppPage.LIBRARY) }
    var miniPlayerCollapsed by rememberSaveable { mutableStateOf(false) }
    var lastSummaryTrackUri by rememberSaveable {
        mutableStateOf(context.getSharedPreferences("nagham_preferences", 0)
            .getString("last_summary_track_uri", null))
    }
    val libraryListState = rememberLazyListState()
    val favoritesListState = rememberLazyListState()
    val summariesListState = rememberLazyListState()
    var libraryNavHeightPx by remember { mutableIntStateOf(0) }
    val libraryNavHeight = with(LocalDensity.current) {
        libraryNavHeightPx.toDp()
    }
    var search by rememberSaveable { mutableStateOf("") }
    var sortMode by rememberSaveable {
        mutableStateOf(SortMode.fromKey(context.getSharedPreferences("nagham_preferences", 0).getInt("sort_mode", 0)))
    }
    val playbackQueue by produceState(initialValue = tracks, key1 = tracks, key2 = sortMode) {
        value = withContext(Dispatchers.Default) { sortedTracks(tracks, sortMode, "") }
    }
    val visiblePlaybackQueue = remember(playbackQueue, showFavorites) {
        if (showFavorites) {
            playbackQueue.filter {
                it.isFavorite && it.durationMs < 3_600_000L
            }
        } else {
            playbackQueue
        }
    }
    val numberedLibraryTracks = remember(playbackQueue, showFavorites) {
        playbackQueue.filter {
            it.durationMs < 3_600_000L && (!showFavorites || it.isFavorite)
        }
    }
    val libraryDisplayNumbers = remember(numberedLibraryTracks) {
        numberedLibraryTracks.mapIndexed { index, track ->
            track.uri to (index + 1)
        }.toMap()
    }
    val libraryTracks by produceState(
        initialValue = tracks,
        key1 = playbackQueue,
        key2 = search,
        key3 = showFavorites
    ) {
        if (search.isBlank()) {
            value = playbackQueue
        } else {
            delay(160L)
            val normalizedQuery = search.trim().map { ch ->
                when (ch.code) {
                    in 1632..1641 -> (ch.code - 1584).toChar()
                    in 1776..1785 -> (ch.code - 1728).toChar()
                    else -> ch
                }
            }.joinToString("")
            value = withContext(Dispatchers.Default) {
                val numberMatch = Regex(
                    """^(?:(?:ملف(?: صوتي)?(?: رقم)?|رقم(?: الملف)?)\s*)?(\d+)$"""
                ).matchEntire(normalizedQuery)
                val number = numberMatch?.groupValues?.getOrNull(1)?.toIntOrNull()

                if (number != null && number > 0) {
                    numberedLibraryTracks.getOrNull(number - 1)?.let { listOf(it) }
                        ?: emptyList()
                } else {
                    playbackQueue.filter {
                        it.title.contains(normalizedQuery, ignoreCase = true)
                    }
                }
            }
        }
    }
    val mainLibraryTracks = remember(libraryTracks) {
        libraryTracks.filter { it.durationMs < 3_600_000L }
    }
    val favoriteTracks = remember(mainLibraryTracks) {
        mainLibraryTracks.filter { it.isFavorite }
    }
    val summaryTracks = remember(libraryTracks) {
        libraryTracks.filter { it.durationMs >= 3_600_000L }
    }

    // Update the summary resume target after every player transition,
    // but only while playback belongs to the summaries queue.
    LaunchedEffect(page, playerReturnPage, current?.uri, summaryTracks) {
        if (
            page == AppPage.PLAYER &&
            playerReturnPage == AppPage.SUMMARIES
        ) {
            val activeSummaryUri = current?.uri
            if (
                activeSummaryUri != null &&
                summaryTracks.any { it.uri == activeSummaryUri }
            ) {
                lastSummaryTrackUri = activeSummaryUri
                context.getSharedPreferences("nagham_preferences", 0)
                    .edit()
                    .putString("last_summary_track_uri", activeSummaryUri)
                    .apply()
            }
        }
    }
    val summaryResumeTrack = remember(summaryTracks, lastSummaryTrackUri, current, lastSavedTrack) {
        summaryTracks.firstOrNull { it.uri == lastSummaryTrackUri }
            ?: current?.takeIf { track -> summaryTracks.any { it.uri == track.uri } }
            ?: lastSavedTrack?.takeIf { track -> summaryTracks.any { it.uri == track.uri } }
    }
    val favoriteResumeTrack = remember(favoriteTracks, current, lastSavedTrack) {
        current?.takeIf { candidate -> favoriteTracks.any { it.uri == candidate.uri } }
            ?: lastSavedTrack?.takeIf { candidate -> favoriteTracks.any { it.uri == candidate.uri } }
            ?: favoriteTracks.firstOrNull()
    }
    val displayResumeTrack = if (page == AppPage.FAVORITES) {
        favoriteResumeTrack
    } else {
        current ?: lastSavedTrack
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.importUris(uris)
    }
    val artworkLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) viewModel.saveArtwork(uri)
    }
    val snackbar = remember { SnackbarHostState() }
    val selectSort: (SortMode) -> Unit = { mode ->
        sortMode = mode
        if (mode == SortMode.NEWEST_METADATA || mode == SortMode.OLDEST_METADATA) viewModel.refreshMetadataDates()
    }
    LaunchedEffect(openPlayerRequest) {
        if (openPlayerRequest > 0) page = AppPage.PLAYER
    }

    BackHandler(
        enabled = playlistOpen || settingsOpen ||
            settingsSubpageReturn || page != AppPage.LIBRARY
    ) {
        when {
            playlistOpen -> {
                playlistOpen = false
            }

            settingsOpen -> {
                settingsOpen = false
            }

            settingsSubpageReturn -> {
                returnToSettings()
            }

            page == AppPage.PLAYER -> {
                page = playerReturnPage
                showFavorites = playerReturnPage == AppPage.FAVORITES
            }

            else -> {
                page = AppPage.LIBRARY
                showFavorites = false
            }
        }
    }

    LaunchedEffect(sortMode) {
        context.getSharedPreferences("nagham_preferences", 0).edit().putInt("sort_mode", sortMode.key).apply()
    }
    LaunchedEffect(message) {
        if (!message.isNullOrBlank()) {
            snackbar.showSnackbar(message!!)
            viewModel.clearMessage()
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Box(Modifier.fillMaxSize().background(Obsidian)) {
            Box(
                Modifier.fillMaxSize().padding(
                    bottom = if (
                        page == AppPage.LIBRARY ||
                        page == AppPage.FAVORITES ||
                        page == AppPage.SUMMARIES
                    ) libraryNavHeight else 0.dp
                )
            ) {
            when (page) {
                AppPage.LIBRARY, AppPage.FAVORITES -> LibraryScreen(
                    listState = if (page == AppPage.FAVORITES) favoritesListState else libraryListState,
                    tracks = if (page == AppPage.FAVORITES) favoriteTracks else mainLibraryTracks,
                    displayNumbers = libraryDisplayNumbers,
                    resumeTrack = displayResumeTrack,
                    allCount = tracks.count { it.durationMs < 3_600_000L },
                    favoriteCount = tracks.count {
                        it.durationMs < 3_600_000L && it.isFavorite
                    },
                    showFavorites = page == AppPage.FAVORITES,
                    onToggleFavorites = {
                        showFavorites = !showFavorites
                        page = if (showFavorites) AppPage.FAVORITES else AppPage.LIBRARY
                    },
                    onFavorite = viewModel::toggleFavorite,
                    onRename = viewModel::renameTrack,
                    showMiniPlayer = !miniPlayerCollapsed,
                    onHideMiniPlayer = { miniPlayerCollapsed = true },
                    onShowMiniPlayer = { miniPlayerCollapsed = false },
                    current = current,
                    lastSavedTrack = lastSavedTrack,
                    sortMode = sortMode,
                    search = search,
                    onSearch = { search = it },
                    onSort = selectSort,
                    onSettings = openSettings,
                    screenTitle = if (page == AppPage.FAVORITES) "المفضلة" else "المقاطع الصوتية",
                    onTrackClick = {
                        selected ->
                        playerReturnPage = page
                        viewModel.playTrack(selected, if (page == AppPage.FAVORITES) favoriteTracks else mainLibraryTracks)
                        page = AppPage.PLAYER
                    },
                    onDelete = viewModel::trashTrack,
                    onDuplicates = viewModel::removeDuplicates,
                    onTrash = { page = AppPage.TRASH },
                    onConverter = { page = AppPage.CONVERTER },
                    onResume = {
                        displayResumeTrack?.let {
                            playerReturnPage = page
                            viewModel.playTrack(it, if (page == AppPage.FAVORITES) favoriteTracks else mainLibraryTracks)
                            page = AppPage.PLAYER
                        }
                    },
                    sleepEndsAt = sleepEndsAt,
                    onCancelSleep = viewModel::cancelSleepTimer,
                    onOpenPlayer = { playerReturnPage = page; page = AppPage.PLAYER },
                    onVideo = { context.startActivity(Intent(context, com.nagham.videoplayer.VideoPlayerActivity::class.java)) },
                    onSummaries = { showFavorites = false; page = AppPage.SUMMARIES }
                )
                AppPage.SUMMARIES -> SummaryScreen(
                    listState = summariesListState,
                    tracks = summaryTracks,
                    current = current,
                    resumeTrack = summaryResumeTrack,
                    onResumeLast = {
                        summaryResumeTrack?.let { selected ->
                            playerReturnPage = AppPage.SUMMARIES
                            viewModel.playTrack(selected, summaryTracks)
                            page = AppPage.PLAYER
                        }
                    },
                    onBack = { page = AppPage.LIBRARY },
                    onTrackClick = { selected ->
                        lastSummaryTrackUri = selected.uri
                        context.getSharedPreferences("nagham_preferences", 0)
                            .edit().putString("last_summary_track_uri", selected.uri).apply()
                        playerReturnPage = AppPage.SUMMARIES
                        viewModel.playTrack(selected, summaryTracks)
                        page = AppPage.PLAYER
                    },
                    onDelete = viewModel::trashTrack,
                    onFavorite = viewModel::toggleFavorite,
                    onRename = viewModel::renameTrack
                )
                AppPage.PLAYER -> PlayerScreen(
                    viewModel = viewModel,
                    tracks = when (playerReturnPage) {
                        AppPage.SUMMARIES -> summaryTracks
                        AppPage.FAVORITES -> favoriteTracks
                        else -> mainLibraryTracks
                    },
                    current = current,
                    libraryCount = tracks.size,
                    onLibrary = {
                        page = playerReturnPage
                        showFavorites = playerReturnPage == AppPage.FAVORITES
                    },
                    onSettings = openSettings,
                    onPlaylist = { playlistOpen = true },
                    onArtwork = { artworkLauncher.launch("image/*") },
                    onTimeSettings = openSettings
                )
                AppPage.TRASH -> TrashScreen(
                    items = trash,
                    onBack = {
                        if (settingsSubpageReturn) {
                            returnToSettings()
                        } else {
                            page = AppPage.LIBRARY
                        }
                    },
                    onRestore = viewModel::restoreTrack,
                    onDelete = { item, askConsent -> viewModel.deleteForever(item, askConsent) },
                    onCompleteDelete = viewModel::completePermanentDelete,
                    onCompleteBulkDelete = viewModel::completeBulkPermanentDelete,
                    onEmpty = { requestConsent -> viewModel.emptyTrash(requestConsent) }
                )
                AppPage.CONVERTER -> ConverterScreen(
                    tracks = tracks,
                    onBack = { page = AppPage.LIBRARY },
                    onImportAudio = { importLauncher.launch(arrayOf("audio/*")) }
                )
                AppPage.COLOR_PREVIEW -> ColorPreviewScreen(
                    onBack = {
                        if (settingsSubpageReturn) {
                            returnToSettings()
                        } else {
                            page = AppPage.LIBRARY
                        }
                    }
                )
                AppPage.ERROR_REPORTS -> ErrorReportsScreen(
                    viewModel = viewModel,
                    onBack = {
                        if (settingsSubpageReturn) {
                            returnToSettings()
                        } else {
                            page = AppPage.LIBRARY
                        }
                    }
                )
            }

            }
            if (page == AppPage.LIBRARY ||
                page == AppPage.FAVORITES ||
                page == AppPage.SUMMARIES
            ) {
                LibraryBottomNavigation(
                    currentPage = page,
                    showFavorites = page == AppPage.FAVORITES,
                    modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { libraryNavHeightPx = it.height },
                    onLibrary = {
                        showFavorites = false
                        page = AppPage.LIBRARY
                    },
                    onVideo = {
                        context.startActivity(
                            Intent(
                                context,
                                com.nagham.videoplayer.VideoPlayerActivity::class.java
                            )
                        )
                    },
                    onSummaries = {
                        showFavorites = false
                        page = AppPage.SUMMARIES
                    },
                    onSettings = openSettings,
                    onFavorites = {
                        showFavorites = true
                        page = AppPage.FAVORITES
                    },
                    onPlayer = {
                        playerReturnPage = page
                        page = AppPage.PLAYER
                    },
                    onTrash = { page = AppPage.TRASH },
                    onDuplicates = viewModel::removeDuplicates,
                    onConverter = { page = AppPage.CONVERTER }
                )
            }

            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp),
                snackbar = { data ->
                    Snackbar(
                        containerColor = Color(0xFF182033),
                        contentColor = Champagne,
                        shape = RoundedCornerShape(14.dp),
                        snackbarData = data
                    )
                }
            )
        }

        if (settingsOpen) {
            ModalBottomSheet(
                onDismissRequest = { settingsOpen = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                sheetGesturesEnabled = false,
                containerColor = SurfaceDark,
                contentColor = TextMain,
                dragHandle = { BottomSheetDefaults.DragHandle(color = DeepGold) }
            ) {
                SettingsSheet(
                    viewModel = viewModel,
                    current = current,
                    libraryCount = tracks.size,
                    sortMode = sortMode,
                    onSort = selectSort,
                    onClose = { settingsOpen = false },
                    onOpenTrash = {
                        settingsSubpageReturn = true
                        settingsOpen = false
                        page = AppPage.TRASH
                    },
                    onOpenColorPreview = {
                        settingsSubpageReturn = true
                        settingsOpen = false
                        page = AppPage.COLOR_PREVIEW
                    },
                    onOpenErrorReports = {
                        settingsSubpageReturn = true
                        settingsOpen = false
                        page = AppPage.ERROR_REPORTS
                    },
                    displayWidthScale = displayWidthScale,
                    onDisplayWidthScaleChange = {
                        displayWidthScale = it.coerceIn(0.70f, 1.30f)
                        context.getSharedPreferences("nagham_preferences", 0)
                            .edit().putFloat("display_width_scale", displayWidthScale).apply()
                    }
                )
            }
        }
        if (playlistOpen) {
            AudioPlaylistSheet(
                tracks = when (playerReturnPage) {
                    AppPage.SUMMARIES -> summaryTracks
                    AppPage.FAVORITES -> favoriteTracks
                    else -> mainLibraryTracks
                },
                currentUri = current?.uri,
                onDismiss = { playlistOpen = false },
                onSelect = { selected ->
                    val queue = when (playerReturnPage) {
                        AppPage.SUMMARIES -> summaryTracks
                        AppPage.FAVORITES -> favoriteTracks
                        else -> mainLibraryTracks
                    }
                    viewModel.playTrack(selected, queue)
                },
                onFavorite = viewModel::toggleFavorite,
                onRename = viewModel::renameTrack,
                onDelete = viewModel::trashTrack
            )
        }
    }
}

@Composable
private fun AudioPlaylistSheet(
    tracks: List<AudioTrackEntity>,
    currentUri: String?,
    onDismiss: () -> Unit,
    onSelect: (AudioTrackEntity) -> Unit,
    onFavorite: (AudioTrackEntity) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (AudioTrackEntity) -> Unit
) {
    var renameTrack by remember { mutableStateOf<AudioTrackEntity?>(null) }
    var renameValue by remember { mutableStateOf("") }
    val playlistState = rememberLazyListState()
    LaunchedEffect(tracks, currentUri) {
        val currentIndex = tracks.indexOfFirst { it.uri == currentUri }
        if (currentIndex >= 0) playlistState.scrollToItem(currentIndex)
    }
    val context = LocalContext.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceDark,
        contentColor = TextMain,
        dragHandle = { BottomSheetDefaults.DragHandle(color = DeepGold) }
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 14.dp).padding(bottom = 22.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("قائمة المقاطع الصوتية", color = Champagne, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                Text("${tracks.size} ملف", color = TextMuted, fontSize = 10.sp)
                TextButton(onClick = onDismiss) { Text("إغلاق القائمة", color = Champagne, fontSize = 10.sp) }
            }
            if (tracks.isEmpty()) {
                Text("لا توجد ملفات صوتية في المكتبة.", color = TextMuted, modifier = Modifier.padding(vertical = 24.dp))
            } else {
                LazyColumn(
                    state = playlistState,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
                    contentPadding = PaddingValues(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(tracks, key = { _, track -> track.uri }) { index, track ->
                        val active = track.uri == currentUri
                        var menuOpen by remember(track.uri) { mutableStateOf(false) }
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                                .background(if (active) GemActive else Gem)
                                .border(1.dp, if (active) DeepGold else Color.Transparent, RoundedCornerShape(13.dp))
                                .clickable { com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(context, "اختيار من قائمة الصوت: ${track.title}"); onSelect(track) }.padding(horizontal = 11.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(if (active) Icons.Default.Equalizer else Icons.Default.MusicNote, null,
                                tint = if (active) Champagne else TextMuted, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f)) {
                                Text("ملف صوتي رقم ${track.trackNumber} · ${track.title}", color = TextMain, fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(formatTime(track.durationMs), color = TextMuted, fontSize = 9.sp)
                            }
                            if (active) Text("قيد التشغيل", color = Champagne, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            Box {
                                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.MoreVert, "خيارات الملف", tint = Champagne)
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(text = { Text("مشاركة") }, leadingIcon = { Icon(Icons.Default.Share, null) }, onClick = {
                                        menuOpen = false
                                        runCatching {
                                            val share = Intent(Intent.ACTION_SEND).apply { type = "audio/*"; putExtra(Intent.EXTRA_STREAM, Uri.parse(track.uri)); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                                            context.startActivity(Intent.createChooser(share, "مشاركة الملف الصوتي"))
                                        }
                                    })
                                    DropdownMenuItem(text = { Text("تعديل الاسم") }, leadingIcon = { Icon(Icons.Default.Edit, null) }, onClick = { menuOpen = false; renameTrack = track; renameValue = track.title })
                                    DropdownMenuItem(text = { Text(if (track.isFavorite) "إزالة من المفضلة" else "إضافة إلى المفضلة") },
                                        leadingIcon = { Icon(if (track.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null) }, onClick = { menuOpen = false; onFavorite(track) })
                                    DropdownMenuItem(text = { Text("حذف", color = Danger) }, leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = Danger) }, onClick = { menuOpen = false; onDelete(track) })
                                }
                            }
                        }
                    }
                }
            }
            renameTrack?.let { target ->
                AlertDialog(
                    onDismissRequest = { renameTrack = null },
                    title = { Text("تعديل اسم الملف", color = Champagne) },
                    text = { OutlinedTextField(value = renameValue, onValueChange = { renameValue = it }, singleLine = true, label = { Text("الاسم الجديد") }) },
                    confirmButton = { TextButton(onClick = { val value = renameValue.trim(); if (value.isNotBlank()) onRename(target.uri, value); renameTrack = null }) { Text("حفظ", color = Champagne) } },
                    dismissButton = { TextButton(onClick = { renameTrack = null }) { Text("إلغاء", color = TextMuted) } }
                )
            }
        }
    }
}

@Composable
private fun LibraryScreen(
    listState: LazyListState,
    tracks: List<AudioTrackEntity>,
    displayNumbers: Map<String, Int>,
    resumeTrack: AudioTrackEntity?,
    allCount: Int,
    favoriteCount: Int,
    showFavorites: Boolean,
    onToggleFavorites: () -> Unit,
    onFavorite: (AudioTrackEntity) -> Unit,
    onRename: (String, String) -> Unit,
    showMiniPlayer: Boolean,
    onHideMiniPlayer: () -> Unit,
    onShowMiniPlayer: () -> Unit,
    current: AudioTrackEntity?,
    lastSavedTrack: AudioTrackEntity? = null,
    sortMode: SortMode,
    search: String,
    onSearch: (String) -> Unit,
    onSort: (SortMode) -> Unit,
    onSettings: () -> Unit,
    screenTitle: String,
    onTrackClick: (AudioTrackEntity) -> Unit,
    onDelete: (AudioTrackEntity) -> Unit,
    onDuplicates: () -> Unit,
    onTrash: () -> Unit,
    onConverter: () -> Unit,
    onResume: () -> Unit,
    sleepEndsAt: Long,
    onCancelSleep: () -> Unit,
    onOpenPlayer: () -> Unit,
    onVideo: () -> Unit,
    onSummaries: () -> Unit
) {
    val context = LocalContext.current
    val allowArtworkLoad = rememberArtworkLoadingAllowed(listState)
    LaunchedEffect(listState) {
        var observedScroll = false
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) {
                observedScroll = true
            } else if (observedScroll) {
                delay(250L)
                if (!listState.isScrollInProgress) {
                    com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(
                        context, "تمرير قائمة الموسيقى"
                    )
                }
                observedScroll = false
            }
        }
    }
    val scope = rememberCoroutineScope()
    var searchExpanded by rememberSaveable { mutableStateOf(search.isNotBlank()) }
    val navigationBarBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            LibraryTopControls(
                count = tracks.size,
                sortMode = sortMode,
                onSort = onSort,
                onSettings = onSettings,
                onToggleSearch = { searchExpanded = !searchExpanded }
            )
            if (resumeTrack != null) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    ResumeCard(track = resumeTrack, onClick = onResume)
                }
            }
            if (sleepEndsAt > System.currentTimeMillis()) SleepTimerBanner(sleepEndsAt, onCancelSleep)
            if (searchExpanded || search.isNotBlank()) SearchField(search, onSearch)
            Box(Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp)) {
                if (tracks.isEmpty()) {
                    EmptyLibrary(modifier = Modifier.align(Alignment.Center))
                } else {
                    LazyColumn(
                        state = listState,
                        overscrollEffect = null,
                        modifier = Modifier.fillMaxSize()
                            .clipToBounds()
                            .padding(start = 10.dp, end = 26.dp),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 160.dp + navigationBarBottomInset),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(
                            tracks,
                            key = { item -> item.uri },
                            contentType = { "audio-row" }
                        ) { item ->
                            val rowNumber = displayNumbers[item.uri]

                            val latestItem by rememberUpdatedState(item)

                            val rowClick = remember(
                                item.uri, rowNumber, item.title,
                                item.trackNumber, onTrackClick, context
                            ) {
                                {
                                    val selected = latestItem
                                    com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(
                                        context,
                                        "اختيار ملف صوتي رقم ${rowNumber ?: selected.trackNumber}: ${selected.title}"
                                    )
                                    onTrackClick(selected)
                                }
                            }

                            val rowDelete = remember(item.uri, onDelete) {
                                { onDelete(latestItem) }
                            }
                            val rowFavorite = remember(item.uri, onFavorite) {
                                { onFavorite(latestItem) }
                            }
                            val rowRename: (String) -> Unit = remember(item.uri, onRename) {
                                { name -> onRename(item.uri, name) }
                            }

                            AudioRow(
                                trackUri = item.uri,
                                trackTitle = item.title,
                                durationMs = item.durationMs,
                                sizeBytes = item.sizeBytes,
                                lastPositionMs = item.lastPositionMs,
                                isFavorite = item.isFavorite,
                                trackNumber = item.trackNumber,
                                isCurrent = item.uri == current?.uri,
                                allowArtworkLoad = allowArtworkLoad,
                                displayNumber = rowNumber,
                                onClick = rowClick,
                                onDelete = rowDelete,
                                onFavorite = rowFavorite,
                                onRename = rowRename
                            )
                        }
                    }
                    FastScroller(
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                            .padding(bottom = 100.dp + navigationBarBottomInset).width(24.dp),
                        listState = listState,
                        itemCount = tracks.size
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryTopControls(
    count: Int,
    sortMode: SortMode,
    onSort: (SortMode) -> Unit,
    onSettings: () -> Unit,
    onToggleSearch: () -> Unit
) {
    var sortExpanded by remember { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        IconButton(onClick = onSettings, modifier = Modifier.size(39.dp)) {
            Icon(Icons.Default.Settings, "الإعدادات", tint = Champagne)
        }
        Box {
            IconButton(onClick = { sortExpanded = true }, modifier = Modifier.size(39.dp)) {
                Icon(Icons.Default.Sort, "الترتيب حسب", tint = Champagne)
            }
            DropdownMenu(
                expanded = sortExpanded,
                onDismissRequest = { sortExpanded = false },
                modifier = Modifier.background(SurfaceDark).heightIn(max = 440.dp)
            ) {
                SortMode.entries.forEach { mode ->
                    DropdownMenuItem(
                        text = { Text(mode.title, color = if (mode == sortMode) Champagne else TextMain) },
                        onClick = { onSort(mode); sortExpanded = false }
                    )
                }
            }
        }
        IconButton(onClick = onToggleSearch, modifier = Modifier.size(39.dp)) {
            Icon(Icons.Default.Search, "البحث", tint = Champagne)
        }
        Spacer(Modifier.weight(1f))
        Text("$count ملف", color = Champagne, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LibraryBrandHeader() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.MusicNote, null, tint = Champagne, modifier = Modifier.size(25.dp))
        Spacer(Modifier.width(9.dp))
        Column {
            Text("نغم الأفضل", color = Champagne, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            Text("مكتبتك الصوتية", color = TextMuted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun LibraryActionStrip(
    showFavorites: Boolean,
    onAll: () -> Unit,
    onFavorites: () -> Unit,
    onPlayer: () -> Unit,
    onTrash: () -> Unit,
    onDuplicates: () -> Unit,
    onVideo: () -> Unit,
    onConverter: () -> Unit,
    onSettings: () -> Unit,
    onSummaries: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        QuickAction("الكل", Icons.Default.LibraryMusic, onAll, Modifier.width(78.dp))
        QuickAction("المفضلة", Icons.Default.Favorite, onFavorites, Modifier.width(82.dp))
        QuickAction("المشغل", Icons.Default.MusicNote, onPlayer, Modifier.width(78.dp))
        QuickAction("السلة", Icons.Default.DeleteOutline, onTrash, Modifier.width(78.dp))
        QuickAction("التطابق", Icons.Default.FindReplace, onDuplicates, Modifier.width(82.dp))
        QuickAction("الفيديو", Icons.Default.VideoLibrary, onVideo, Modifier.width(78.dp))
        QuickAction("التحويل", Icons.Default.Transform, onConverter, Modifier.width(78.dp))
        QuickAction("الملخصات", Icons.Default.FolderOpen, onSummaries, Modifier.width(86.dp))
        QuickAction("الإعدادات", Icons.Default.Settings, onSettings, Modifier.width(82.dp))
    }
}

@Composable
private fun SummaryScreen(
    listState: LazyListState,
    tracks: List<AudioTrackEntity>,
    current: AudioTrackEntity?,
    resumeTrack: AudioTrackEntity?,
    onResumeLast: () -> Unit,
    onBack: () -> Unit,
    onTrackClick: (AudioTrackEntity) -> Unit,
    onDelete: (AudioTrackEntity) -> Unit,
    onFavorite: (AudioTrackEntity) -> Unit,
    onRename: (String, String) -> Unit
) {
    val navigationBarBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val allowArtworkLoad = rememberArtworkLoadingAllowed(listState)
    Column(
        Modifier.fillMaxSize().statusBarsPadding()
            // Extra room above the persistent bottom controls.
            .padding(horizontal = 12.dp).padding(bottom = 78.dp + navigationBarBottomInset)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowForward, "العودة للمكتبة", tint = Champagne)
            }
            Icon(Icons.Default.FolderOpen, null, tint = Champagne, modifier = Modifier.size(23.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("قائمة الملخصات", color = Champagne, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("الملفات التي مدتها ساعة أو أكثر", color = TextMuted, fontSize = 10.sp)
            }
            Text("${tracks.size} ملف", color = TextMuted, fontSize = 10.sp)
        }
        if (resumeTrack != null) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.Center) {
                ResumeCard(track = resumeTrack, onClick = onResumeLast)
            }
        }
        if (tracks.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("لا توجد ملفات مدتها ساعة أو أكثر.", color = TextMuted, fontSize = 13.sp)
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(end = 26.dp),
                    contentPadding = PaddingValues(bottom = 90.dp + navigationBarBottomInset),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(
                        tracks,
                        key = { item -> item.uri },
                        contentType = { "audio-row" }
                    ) { item ->
                        val latestItem by rememberUpdatedState(item)
                        val rowClick = remember(item.uri, onTrackClick) {
                            { onTrackClick(latestItem) }
                        }
                        val rowDelete = remember(item.uri, onDelete) {
                            { onDelete(latestItem) }
                        }
                        val rowFavorite = remember(item.uri, onFavorite) {
                            { onFavorite(latestItem) }
                        }
                        val rowRename: (String) -> Unit = remember(item.uri, onRename) {
                            { name -> onRename(item.uri, name) }
                        }

                        AudioRow(
                            trackUri = item.uri,
                            trackTitle = item.title,
                            durationMs = item.durationMs,
                            sizeBytes = item.sizeBytes,
                            lastPositionMs = item.lastPositionMs,
                            isFavorite = item.isFavorite,
                            trackNumber = item.trackNumber,
                            isCurrent = item.uri == current?.uri,
                            allowArtworkLoad = allowArtworkLoad,
                            onClick = rowClick,
                            onDelete = rowDelete,
                            onFavorite = rowFavorite,
                            onRename = rowRename
                        )
                    }
                }
                FastScroller(
                    modifier = Modifier.align(Alignment.CenterEnd)
                        .fillMaxHeight().width(24.dp),
                    listState = listState,
                    itemCount = tracks.size
                )
            }
        }
    }
}

@Composable
private fun LibraryStatTile(
    title: String,
    count: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier.height(58.dp).clip(RoundedCornerShape(15.dp))
            .then(if (selected) Modifier.background(NaghamOrangeBrush) else Modifier.background(CardDark))
            .border(1.dp, if (selected) NaghamOrangeBorder else Color(0xFF30394B), RoundedCornerShape(15.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(count.toString(), color = if (selected) Color.White else TextMain, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(10.dp))
        Text(title, color = if (selected) Color.White else TextMuted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun LibraryTopBar(onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(47.dp).clip(RoundedCornerShape(15.dp)).background(CardDark)
                .border(1.dp, RoyalGold, RoundedCornerShape(15.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.MusicNote, null, tint = Champagne, modifier = Modifier.size(29.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("نغم الأفضل", color = Champagne, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            Text("مكتبتك الصوتية المحفوظة بالكامل", color = TextMuted, fontSize = 10.sp)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconButton(onClick = onSettings, modifier = Modifier.size(40.dp)) {
                Icon(Icons.Default.Settings, "الإعدادات", tint = TextMain)
            }
            Text("الإعدادات", color = TextMuted, fontSize = 9.sp)
        }
    }
}

@Composable
private fun SortBar(sortMode: SortMode, onSort: (SortMode) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp)).background(Color(0xFF101624))
            .border(1.dp, DeepGold.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .clickable { expanded = true }.padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Sort, null, tint = Champagne, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("الترتيب حسب", color = TextMuted, fontSize = 11.sp)
        Spacer(Modifier.width(8.dp))
        Text(sortMode.title, color = Champagne, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Icon(Icons.Default.ExpandMore, null, tint = RoyalGold)
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.background(SurfaceDark).heightIn(max = 440.dp)) {
            SortMode.entries.forEach { mode ->
                DropdownMenuItem(
                    text = { Text(mode.title, color = if (mode == sortMode) Champagne else TextMain, fontSize = 13.sp) },
                    leadingIcon = if (mode == sortMode) ({ Icon(Icons.Default.Check, null, tint = RoyalGold) }) else null,
                    onClick = { onSort(mode); expanded = false }
                )
            }
        }
    }
}

@Composable
private fun SearchField(value: String, onValue: (String) -> Unit) {
    val searchContext = LocalContext.current
    OutlinedTextField(
        value = value,
        onValueChange = { query ->
            com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(searchContext, "بحث الموسيقى: $query")
            onValue(query)
        },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp).heightIn(min = 48.dp),
        placeholder = { Text("ابحث بالاسم أو رقم الملف الصوتي...", color = TextMuted, fontSize = 13.sp) },
        leadingIcon = { Icon(Icons.Default.Search, null, tint = Champagne) },
        trailingIcon = if (value.isNotEmpty()) ({ IconButton(onClick = { onValue("") }) { Icon(Icons.Default.Close, "مسح", tint = TextMuted) } }) else null,
        singleLine = true,
        textStyle = LocalTextStyle.current.copy(color = TextMain, fontSize = 13.sp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = RoyalGold,
            unfocusedBorderColor = Color(0xFF283247),
            focusedContainerColor = SurfaceDark,
            unfocusedContainerColor = SurfaceDark,
            cursorColor = Champagne,
            focusedTextColor = TextMain,
            unfocusedTextColor = TextMain
        ),
        shape = RoundedCornerShape(14.dp)
    )
}

@Composable
private fun QuickAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier.widthIn(min = 78.dp).height(52.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(NaghamOrangeBrush)
            .border(0.8.dp, NaghamOrangeBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.height(3.dp))
        Text(
            label, color = Color.White, fontSize = 10.sp,
            maxLines = 1, softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun rememberArtworkLoadingAllowed(listState: LazyListState): State<Boolean> {
    val allowed = remember(listState) { mutableStateOf(false) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .distinctUntilChanged()
            .collectLatest { scrolling ->
                if (scrolling) {
                    allowed.value = false
                } else {
                    delay(550L)
                    if (!listState.isScrollInProgress) allowed.value = true
                }
            }
    }
    return allowed
}


@Composable
private fun AudioArtwork(
    trackUri: String,
    trackTitle: String,
    modifier: Modifier = Modifier,
    allowLoad: State<Boolean>
) {
    val context = LocalContext.current.applicationContext

    var bitmap by remember(trackUri) {
        mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    }

    // لا يرتبط التحميل بحالة التمرير أو إعادة إنشاء الشاشة.
    // المصدر الأساسي هو ملف الغلاف الدائم المسجل في Room.
    LaunchedEffect(trackUri) {
        snapshotFlow { allowLoad.value }.first { it }

        if (bitmap != null) return@LaunchedEffect

        val loaded = withContext(audioArtworkDispatcher) {
            val memory = audioArtworkCache.get(trackUri)
                ?.takeUnless { it.isRecycled }

            if (memory != null) {
                memory
            } else {
                val dao = NaghamDatabase.get(context).artworkDao()
                val saved = dao.byUri(trackUri)

                val savedBitmap = if (saved?.hasArtwork == true) {
                    val file = File(saved.filePath)
                    if (file.isFile && file.length() > 0L) {
                        runCatching {
                            BitmapFactory.decodeFile(file.absolutePath)
                        }.getOrNull()
                    } else null
                } else null

                if (savedBitmap != null && !savedBitmap.isRecycled) {
                    audioArtworkCache.put(trackUri, savedBitmap)
                    savedBitmap
                } else if (saved?.hasArtwork == false) {
                    null
                } else {
                    val retriever = MediaMetadataRetriever()
                    var decoded: Bitmap? = null

                    try {
                        retriever.setDataSource(
                            context,
                            Uri.parse(trackUri)
                        )

                        val bytes = retriever.embeddedPicture

                        if (bytes != null && bytes.size <= 2_500_000) {
                            val bounds = BitmapFactory.Options().apply {
                                inJustDecodeBounds = true
                            }

                            BitmapFactory.decodeByteArray(
                                bytes, 0, bytes.size, bounds
                            )

                            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                                var sample = 1
                                val largest = maxOf(
                                    bounds.outWidth,
                                    bounds.outHeight
                                )

                                while (largest > 256 * sample && sample < 32) {
                                    sample *= 2
                                }

                                decoded = BitmapFactory.decodeByteArray(
                                    bytes,
                                    0,
                                    bytes.size,
                                    BitmapFactory.Options().apply {
                                        inSampleSize = sample
                                    }
                                )
                            }
                        }
                    } catch (_: Exception) {
                        decoded = null
                    } finally {
                        runCatching { retriever.release() }
                    }

                    val digest = java.security.MessageDigest
                        .getInstance("SHA-256")
                        .digest(trackUri.toByteArray(Charsets.UTF_8))
                        .joinToString("") { "%02x".format(it) }

                    val directory = File(context.filesDir, "audio_artwork")
                    directory.mkdirs()

                    val artworkFile = File(directory, "$digest.jpg")

                    if (decoded != null && !decoded!!.isRecycled) {
                        val savedSuccessfully = runCatching {
                            java.io.FileOutputStream(artworkFile).use { output ->
                                decoded!!.compress(
                                    Bitmap.CompressFormat.JPEG,
                                    90,
                                    output
                                )
                                output.flush()
                            }
                            artworkFile.isFile && artworkFile.length() > 0L
                        }.getOrDefault(false)

                        if (savedSuccessfully) {
                            runCatching {
                                dao.upsert(
                                    AudioArtworkEntity(
                                        uri = trackUri,
                                        filePath = artworkFile.absolutePath,
                                        hasArtwork = true
                                    )
                                )
                            }
                            audioArtworkCache.put(trackUri, decoded!!)
                        }

                        decoded
                    } else {
                        runCatching {
                            dao.upsert(
                                AudioArtworkEntity(
                                    uri = trackUri,
                                    filePath = "",
                                    hasArtwork = false
                                )
                            )
                        }
                        null
                    }
                }
            }
        }

        if (loaded != null && !loaded.isRecycled) {
            bitmap = loaded.asImageBitmap()
        }
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap!!,
            contentDescription = "غلاف $trackTitle",
            modifier = modifier,
            contentScale = ContentScale.Fit,
            alignment = Alignment.TopCenter
        )
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            Icon(
                Icons.Default.MusicNote,
                null,
                tint = Color.White,
                modifier = Modifier.size(23.dp)
            )
        }
    }
}

@Composable
private fun AudioRow(
    trackUri: String,
    trackTitle: String,
    durationMs: Long,
    sizeBytes: Long,
    lastPositionMs: Long,
    isFavorite: Boolean,
    trackNumber: Int,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onFavorite: () -> Unit,
    onRename: (String) -> Unit,
    allowArtworkLoad: State<Boolean>,
    displayNumber: Int? = null
) {
    val ctx = LocalContext.current

    val numberLabel = remember(displayNumber, trackNumber) {
        "ملف صوتي رقم ${displayNumber ?: trackNumber}"
    }
    val resumeLabel = remember(lastPositionMs) {
        if (lastPositionMs > 500L) {
            "متابعة ${formatTime(lastPositionMs)}"
        } else {
            "جديد"
        }
    }
    val durationLabel = remember(durationMs) {
        formatTime(durationMs)
    }
    val sizeLabel = remember(sizeBytes) {
        formatSize(sizeBytes)
    }
    val hasResume = lastPositionMs > 500L

    var menuOpen by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }
    var deleteConfirm by remember { mutableStateOf(false) }
    var newName by remember(trackTitle) { mutableStateOf(trackTitle) }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(if (isCurrent) Color(0xFF1B2336) else CardDark)
            .then(
                if (isCurrent) {
                    Modifier.border(1.dp, Champagne, RoundedCornerShape(13.dp))
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 9.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // منطقة المحتوى وحدها قابلة للنقر؛ زر القائمة مستقل عنها.
        Row(
            Modifier
                .weight(1f)
                .clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                Color(0xFF17213A),
                                Color(0xFF9B542F),
                                Color(0xFFD98745)
                            )
                        )
                    )
                    .border(0.8.dp, Champagne, RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center
            ) {
                AudioArtwork(
                    trackUri = trackUri,
                    trackTitle = trackTitle,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(11.dp)),
                    allowLoad = allowArtworkLoad
                )
            }

            Spacer(Modifier.width(10.dp))

            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    numberLabel,
                    color = TextMuted,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    trackTitle,
                    color = if (isCurrent) Champagne else TextMain,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        resumeLabel,
                        color = if (hasResume) Champagne else TextMuted,
                        fontSize = 9.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (hasResume) Color(0xFF26324D)
                                else Color(0xFF182231)
                            )
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        durationLabel,
                        color = TextMuted,
                        fontSize = 9.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        sizeLabel,
                        color = TextMuted,
                        fontSize = 9.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Box {
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(NaghamOrangeBrush)
                    .border(1.dp, NaghamOrangeBorder, RoundedCornerShape(10.dp))
            ) {
                Icon(
                    Icons.Default.MoreVert,
                    "خيارات",
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }

            if (menuOpen) {
                DropdownMenu(
                    expanded = true,
                    onDismissRequest = { menuOpen = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("مشاركة") },
                        leadingIcon = {
                            Icon(Icons.Default.Share, null, tint = Champagne)
                        },
                        onClick = {
                            menuOpen = false
                            runCatching {
                                val share = android.content.Intent(
                                    android.content.Intent.ACTION_SEND
                                ).apply {
                                    type = "audio/*"
                                    putExtra(
                                        android.content.Intent.EXTRA_STREAM,
                                        android.net.Uri.parse(trackUri)
                                    )
                                    addFlags(
                                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    )
                                }
                                ctx.startActivity(
                                    android.content.Intent.createChooser(
                                        share,
                                        "مشاركة الملف الصوتي"
                                    )
                                )
                            }
                        }
                    )

                    DropdownMenuItem(
                        text = { Text("تعديل الاسم") },
                        leadingIcon = {
                            Icon(Icons.Default.Edit, null, tint = Champagne)
                        },
                        onClick = {
                            menuOpen = false
                            newName = trackTitle
                            renameOpen = true
                        }
                    )

                    DropdownMenuItem(
                        text = {
                            Text(
                                if (isFavorite) {
                                    "إزالة من المفضلة"
                                } else {
                                    "إضافة إلى المفضلة"
                                }
                            )
                        },
                        leadingIcon = {
                            Icon(
                                if (isFavorite) {
                                    Icons.Default.Favorite
                                } else {
                                    Icons.Default.FavoriteBorder
                                },
                                null,
                                tint = Champagne
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onFavorite()
                        }
                    )

                    DropdownMenuItem(
                        text = { Text("حذف", color = Danger) },
                        leadingIcon = {
                            Icon(
                                Icons.Default.DeleteOutline,
                                null,
                                tint = Danger
                            )
                        },
                        onClick = {
                            menuOpen = false
                            deleteConfirm = true
                        }
                    )
                }
            }
        }
    }

    if (renameOpen) {
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            title = { Text("تعديل الاسم", color = Champagne) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = { Text("الاسم الجديد") }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val safeName = newName.trim()
                        if (safeName.isNotBlank()) onRename(safeName)
                        renameOpen = false
                    }
                ) {
                    Text("حفظ", color = Champagne)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameOpen = false }) {
                    Text("إلغاء", color = TextMuted)
                }
            }
        )
    }

    if (deleteConfirm) {
        AlertDialog(
            onDismissRequest = { deleteConfirm = false },
            title = { Text("تأكيد حذف المقطع", color = Champagne) },
            text = {
                Text(
                    "سيتم نقل هذا المقطع إلى سلة المهملات. هل تريد المتابعة؟",
                    color = TextMuted
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteConfirm = false
                        onDelete()
                    }
                ) {
                    Text("نقل إلى السلة", color = Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirm = false }) {
                    Text("إلغاء", color = TextMuted)
                }
            }
        )
    }
}

@Composable
private fun rememberCappedNaghamFlingBehavior(): FlingBehavior {
    return remember {
        object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                return 0f
            }
        }
    }
}


@Composable
private fun FastScroller(
    modifier: Modifier,
    listState: androidx.compose.foundation.lazy.LazyListState,
    itemCount: Int
) {
        val scope = rememberCoroutineScope()
var dragFraction by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var indicatorVisible by remember { mutableStateOf(false) }

    val scrollFraction by remember(listState, itemCount) {
        derivedStateOf {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo

            if (itemCount <= 1 || visible.isEmpty()) {
                0f
            } else {
                var total = 0f
                visible.forEach { total += it.size.toFloat() }

                val average = (total / visible.size).coerceAtLeast(1f)
                val estimatedTotal =
                    (average * itemCount).coerceAtLeast(info.viewportSize.height.toFloat())
                val scrollRange =
                    (estimatedTotal - info.viewportSize.height).coerceAtLeast(1f)

                val first = visible.first()
                val currentPixel =
                    first.index * average + listState.firstVisibleItemScrollOffset

                (currentPixel / scrollRange).coerceIn(0f, 1f)
            }
        }
    }

    LaunchedEffect(dragging, listState.isScrollInProgress) {
        if (dragging || listState.isScrollInProgress) {
            indicatorVisible = true
        } else {
            delay(900L)
            if (!dragging && !listState.isScrollInProgress) {
                indicatorVisible = false
            }
        }
    }

    val pendingScrollDelta = remember(listState) {
        floatArrayOf(0f)
    }
    val pendingScrollLock = remember(listState) { Any() }
    val scrollWakeups = remember(listState) {
        kotlinx.coroutines.channels.Channel<Unit>(
            kotlinx.coroutines.channels.Channel.CONFLATED
        )
    }

    LaunchedEffect(listState, scrollWakeups) {
        for (signal in scrollWakeups) {
            androidx.compose.runtime.withFrameNanos { }

            val delta = synchronized(pendingScrollLock) {
                pendingScrollDelta[0].also {
                    pendingScrollDelta[0] = 0f
                }
            }

            if (delta != 0f) {
                listState.scrollBy(delta)
            }
        }
    }

    Column(
        modifier.padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        IconButton(
            onClick = {
                scope.launch {
                    listState.scrollToItem(0)
                }
            },
            modifier = Modifier.size(23.dp)
        ) {
            Icon(
                Icons.Default.KeyboardArrowUp,
                null,
                tint = RoyalGold,
                modifier = Modifier.size(19.dp)
            )
        }

        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(listState, itemCount) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)

                        dragging = true
                        indicatorVisible = true

                        val trackHeight = size.height.toFloat().coerceAtLeast(1f)
                        var lastY = down.position.y
                        dragFraction = (lastY / trackHeight).coerceIn(0f, 1f)

                        val info = listState.layoutInfo
                        val visible = info.visibleItemsInfo

                        var totalVisiblePixels = 0f
                        visible.forEach { totalVisiblePixels += it.size.toFloat() }

                        val averageItemPixels = if (visible.isNotEmpty()) {
                            totalVisiblePixels / visible.size
                        } else {
                            info.viewportSize.height.toFloat()
                        }.coerceAtLeast(1f)

                        // هذا تقدير لمقياس المحتوى بالبكسل فقط.
                        // لا نستخدم scrollToItem ولا نقفز إلى رقم ملف.
                        val estimatedContentPixels =
                            averageItemPixels * itemCount.coerceAtLeast(1)

                        val scrollablePixels = (
                            estimatedContentPixels - info.viewportSize.height
                        ).coerceAtLeast(1f)

                        val pixelsPerTrackPixel =
                            scrollablePixels / trackHeight

                        try {
                            while (true) {
                                val event = awaitPointerEvent()

                                val change = event.changes.firstOrNull {
                                    it.id == down.id
                                } ?: break

                                val currentY = change.position.y
                                val fingerDeltaPixels = currentY - lastY

                                if (fingerDeltaPixels != 0f) {
                                    change.consume()

                                    dragFraction =
                                        (currentY / trackHeight).coerceIn(0f, 1f)

                                    val pixelDelta =
                                        fingerDeltaPixels * pixelsPerTrackPixel

                                    synchronized(pendingScrollLock) {
                                        pendingScrollDelta[0] += pixelDelta
                                    }

                                    scrollWakeups.trySend(Unit)
                                }

                                lastY = currentY

                                if (!change.pressed) break
                            }
                        } finally {
                            dragging = false
                        }
                    }
                },
            contentAlignment = Alignment.TopCenter
        ) {
            Box(
                Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .drawBehind {
                        if (indicatorVisible) {
                            drawRoundRect(
                                color = Color(0xFF273247),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(
                                    size.width / 2f
                                )
                            )
                        }
                    }
            )

            val available = (maxHeight - 35.dp).coerceAtLeast(0.dp)
            val thumbFraction = if (dragging) dragFraction else scrollFraction

            Box(
                Modifier
                    .offset {
                        androidx.compose.ui.unit.IntOffset(
                            0,
                            (available * thumbFraction).roundToPx()
                        )
                    }
                    .width(13.dp)
                    .height(35.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (indicatorVisible) Champagne
                        else RoyalGold.copy(alpha = 0.65f)
                    )
            )
        }

        IconButton(
            onClick = {
                scope.launch {
                    listState.scrollToItem((itemCount - 1).coerceAtLeast(0))
                }
            },
            modifier = Modifier.size(23.dp)
        ) {
            Icon(
                Icons.Default.KeyboardArrowDown,
                null,
                tint = RoyalGold,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun ResumeCard(track: AudioTrackEntity, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.width(196.dp).height(48.dp),
        color = Color(0xFF1F2418),
        shape = RoundedCornerShape(29.dp),
        border = androidx.compose.foundation.BorderStroke(2.dp, Color(0xFFD1D5DB))
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.radialGradient(
                    colors = listOf(Color(0xBBD97706), Color(0x55554A2A), Color(0xFF1E2417)),
                    radius = 78f
                )
            )
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.MusicNote, null, tint = Color(0xFFFEF3C7), modifier = Modifier.size(21.dp))
                Spacer(Modifier.width(7.dp))
                Column(Modifier.weight(1f)) {
                    Text(track.title, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("المقطع الحالي / آخر استماع", color = Color(0xFFE9D9A8), fontSize = 8.sp, maxLines = 1)
                }
                Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun SleepTimerBanner(endAt: Long, onCancel: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(endAt) { while (endAt > System.currentTimeMillis()) { now = System.currentTimeMillis(); delay(1_000L) } }
    val seconds = ((endAt - now).coerceAtLeast(0L) / 1000L)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(12.dp)).background(Color(0xFF141923))
            .border(1.dp, DeepGold, RoundedCornerShape(12.dp)).padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Bedtime, null, tint = Champagne, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(8.dp))
        Text("مؤقت النوم نشط · ${formatTime(seconds * 1000L)}", color = Champagne, fontSize = 11.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onCancel, contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text("إلغاء المؤقت", color = Danger, fontSize = 10.sp)
        }
    }
}

@Composable
private fun EmptyLibrary(modifier: Modifier = Modifier) {
    Column(modifier.padding(25.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.LibraryMusic, null, tint = DeepGold, modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(12.dp))
        Text("مكتبتك الصوتية جاهزة", color = Champagne, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text("امنح التطبيق إذن الوصول إلى ملفات الصوت في الهاتف لعرض مكتبتك تلقائياً.", color = TextMuted, fontSize = 12.sp)
    }
}

@Composable
private fun PlayerScreen(
    viewModel: NaghamViewModel,
    tracks: List<AudioTrackEntity>,
    current: AudioTrackEntity?,
    libraryCount: Int,
    onLibrary: () -> Unit,
    onSettings: () -> Unit,
    onPlaylist: () -> Unit,
    onArtwork: () -> Unit,
    onTimeSettings: () -> Unit
) {
    val position by viewModel.position.collectAsState()
    val duration by viewModel.duration.collectAsState()
    val isPlaying by viewModel.isPlaying.collectAsState()
    val pitch by viewModel.pitchLevel.collectAsState()
    val speed by viewModel.speed.collectAsState()
    val muted by viewModel.muted.collectAsState()
    val repeat by viewModel.repeatOne.collectAsState()
    val artworkPath by viewModel.artworkPath.collectAsState()
    val skip by viewModel.skipSeconds.collectAsState()
    val context = LocalContext.current
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, artworkPath) {
        value = artworkPath?.let { path ->
            withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
            }
        }
    }
    var showTimeDrawer by rememberSaveable { mutableStateOf(false) }
    var showCoverDialog by rememberSaveable { mutableStateOf(false) }
    val coverPrefs = remember {
        context.getSharedPreferences("nagham_preferences", 0)
    }
    var coverHeight by rememberSaveable {
        mutableFloatStateOf(coverPrefs.getFloat("cover_height", 230f).coerceIn(160f, 380f))
    }
    var coverZoom by rememberSaveable {
        mutableFloatStateOf(coverPrefs.getFloat("cover_zoom", 1f).coerceIn(1f, 3f))
    }
    var coverPanX by rememberSaveable {
        mutableFloatStateOf(coverPrefs.getFloat("cover_pan_x", 0f).coerceIn(-1f, 1f))
    }
    var coverPanY by rememberSaveable {
        mutableFloatStateOf(coverPrefs.getFloat("cover_pan_y", 0f).coerceIn(-1f, 1f))
    }
    var coverCrop by rememberSaveable {
        mutableStateOf(coverPrefs.getBoolean("cover_crop", true))
    }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(coverHeight, coverZoom, coverPanX, coverPanY, coverCrop) {
        coverPrefs.edit()
            .putFloat("cover_height", coverHeight)
            .putFloat("cover_zoom", coverZoom)
            .putFloat("cover_pan_x", coverPanX)
            .putFloat("cover_pan_y", coverPanY)
            .putBoolean("cover_crop", coverCrop)
            .apply()
    }
    var sliderDragging by remember { mutableStateOf(false) }
    var sliderPosition by remember { mutableFloatStateOf(position.toFloat()) }
    LaunchedEffect(position, sliderDragging) {
        if (!sliderDragging) sliderPosition = position.toFloat()
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(Modifier.weight(1f).clip(RoundedCornerShape(13.dp)).background(Gem).padding(3.dp)) {
                Surface(onClick = {}, color = Color(0xFF26324D), shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f)) {
                    Text("المشغل", color = Champagne, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 9.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
                Surface(onClick = onLibrary, color = Color.Transparent, shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f)) {
                    Text("المكتبة ($libraryCount)", color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 9.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onSettings, modifier = Modifier.size(38.dp)) { Icon(Icons.Default.Settings, "الإعدادات", tint = TextMain) }
        }
        Column(
            Modifier.fillMaxSize().padding(horizontal = 15.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().height(coverHeight.dp).clip(RoundedCornerShape(25.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF101725), Color(0xFF080B12), Color(0xFF1A2030))))
                    .border(1.2.dp, RoyalGold, RoundedCornerShape(25.dp))
                    .pointerInput(current?.uri, tracks) {
                        var drag = 0f
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { change, amount -> drag += amount; change.consume() },
                            onDragEnd = {
                                if (drag > 55f) viewModel.previous(tracks)
                                else if (drag < -55f) viewModel.next(tracks)
                                drag = 0f
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                val artworkBitmap = bitmap
                val coverScale = if (coverCrop) {
                    androidx.compose.ui.layout.ContentScale.Crop
                } else {
                    androidx.compose.ui.layout.ContentScale.Fit
                }
                val coverModifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = coverZoom
                        scaleY = coverZoom
                        translationX = coverPanX * size.width * 0.25f
                        translationY = coverPanY * size.height * 0.25f
                    }
                if (artworkBitmap != null) {
                    androidx.compose.foundation.Image(
                        bitmap = artworkBitmap,
                        contentDescription = "غلاف المقطع",
                        modifier = coverModifier,
                        contentScale = coverScale
                    )
                } else {
                    androidx.compose.foundation.Image(
                        painter = androidx.compose.ui.res.painterResource(com.naghambest.hd.R.drawable.music_cover_default),
                        contentDescription = "غلاف افتراضي",
                        modifier = coverModifier,
                        contentScale = coverScale
                    )
                }
                Row(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .clickable(onClick = onArtwork),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.PhotoCamera,
                            "استيراد صورة من الاستديو",
                            tint = Champagne,
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .clickable { showCoverDialog = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Settings,
                            "إعدادات مظهر الغلاف",
                            tint = Champagne,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(13.dp))
            Waveform(isPlaying)
            Spacer(Modifier.height(7.dp))
            AnimatedVisibility(showTimeDrawer) {
                TimeJumpDrawer(
                    currentPosition = position,
                    duration = duration.takeIf { it > 0L } ?: (current?.durationMs ?: 0L),
                    onJump = { h, m, s -> viewModel.seekTo((h * 3_600L + m * 60L + s) * 1_000L); showTimeDrawer = false }
                )
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(Modifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { showTimeDrawer = !showTimeDrawer }, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(Gem).border(1.dp, DeepGold, RoundedCornerShape(14.dp))) {
                        Icon(Icons.Default.Schedule, "ضبط الوقت", tint = Champagne)
                    }
                    Spacer(Modifier.weight(1f))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${formatTime(position)} / ${formatTime(duration.takeIf { it > 0 } ?: current?.durationMs ?: 0L)}", color = Champagne, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("الوقت المنقضي / المدة الكاملة", color = TextMuted, fontSize = 9.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = viewModel::toggleRepeat, modifier = Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(if (repeat) GemActive else Gem).border(1.dp, if (repeat) Champagne else DeepGold, RoundedCornerShape(14.dp))) {
                        Icon(Icons.Default.RepeatOne, "تكرار المقطع", tint = if (repeat) Champagne else TextMuted)
                    }
                }
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Slider(
                value = sliderPosition.coerceIn(0f, (duration.takeIf { it > 0 } ?: current?.durationMs ?: 1L).toFloat().coerceAtLeast(1f)),
                onValueChange = { sliderDragging = true; sliderPosition = it },
                onValueChangeFinished = {
                    viewModel.seekTo(sliderPosition.toLong())
                    sliderDragging = false
                },
                valueRange = 0f..(duration.takeIf { it > 0 } ?: current?.durationMs ?: 1L).toFloat().coerceAtLeast(1f),
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp).drawBehind {
                    val y = size.height / 2f
                    drawLine(
                        brush = Brush.horizontalGradient(listOf(Color(0xFFFFF3C4), Color(0xFFD4AF37), Color(0xFFB76E79), Color(0xFFC0C5CE), Color(0xFF8E95A0))),
                        start = Offset(0f, y), end = Offset(size.width, y),
                        strokeWidth = 8.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                },
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFFC0C5CE),
                    activeTrackColor = Color.Transparent,
                    inactiveTrackColor = Color.Transparent
                )
            )
            }
            Text("شريط التمرير", color = TextMuted, fontSize = 10.sp, modifier = Modifier.align(Alignment.Start).padding(start = 6.dp))
            Spacer(Modifier.height(12.dp))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                PlayerControl("-$skip ث", Icons.Default.Replay, 56, { viewModel.seekBy(-skip) }, number = skip.toString())
                PlayerControl("السابق", Icons.Default.SkipPrevious, 56, { viewModel.previous(tracks) })
                PlayerControl(if (isPlaying) "إيقاف مؤقت" else "تشغيل", if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, 68, viewModel::togglePlayPause, emphasized = true)
                PlayerControl("التالي", Icons.Default.SkipNext, 56, { viewModel.next(tracks) })
                PlayerControl("+$skip ث", Icons.Default.Forward, 56, { viewModel.seekBy(skip) }, number = skip.toString())
            }
            }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SurfaceDark)
                    .pointerInput(current?.uri, tracks) {
                        var upwardDistance = 0f
                        detectVerticalDragGestures(
                            onDragStart = { upwardDistance = 0f },
                            onVerticalDrag = { change, amount ->
                                change.consume()
                                upwardDistance += amount
                            },
                            onDragEnd = {
                                if (upwardDistance < -55.dp.toPx()) onPlaylist()
                            },
                            onDragCancel = { upwardDistance = 0f }
                        )
                    }
                    .padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BottomPlayerAction(if (muted) Icons.Default.VolumeOff else Icons.Default.VolumeUp, "كتم الصوت", viewModel::toggleMute)
                BottomPlayerAction(Icons.Default.DeleteOutline, "حذف المقطع") { confirmDelete = true }
                BottomPlayerAction(Icons.Default.QueueMusic, "قائمة المقاطع", onPlaylist)
                BottomPlayerAction(Icons.Default.Settings, "الإعدادات", onSettings)
                BottomPlayerAction(
                    if (current?.isFavorite == true) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    if (current?.isFavorite == true) "إزالة المفضلة" else "إضافة للمفضلة"
                ) { current?.let(viewModel::toggleFavorite) }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("تأكيد حذف المقطع", color = Champagne) },
            text = { Text("سيتم نقل المقطع الصوتي الحالي إلى سلة المهملات. هل تريد المتابعة؟", color = TextMuted) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; viewModel.deleteCurrentTrack() }) {
                    Text("نقل إلى السلة", color = Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("إلغاء", color = TextMuted) }
            }
        )
    }
    if (showCoverDialog) {
        AlertDialog(
            onDismissRequest = { showCoverDialog = false },
            containerColor = SurfaceDark,
            title = { Text("محرر الغلاف الموسيقي", color = Champagne) },
            text = {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 470.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("ارتفاع الغلاف: ${coverHeight.roundToInt()} dp", color = TextMain, fontSize = 12.sp)
                    Slider(
                        value = coverHeight,
                        onValueChange = { coverHeight = it },
                        valueRange = 160f..380f,
                        steps = 21
                    )

                    Text("تكبير الصورة: ${String.format(Locale.US, "%.2f", coverZoom)}x", color = TextMain, fontSize = 12.sp)
                    Slider(
                        value = coverZoom,
                        onValueChange = { coverZoom = it },
                        valueRange = 1f..3f,
                        steps = 19
                    )

                    Text("تحريك الصورة أفقياً", color = TextMain, fontSize = 12.sp)
                    Slider(
                        value = coverPanX,
                        onValueChange = { coverPanX = it },
                        valueRange = -1f..1f,
                        steps = 19
                    )

                    Text("تحريك الصورة عمودياً", color = TextMain, fontSize = 12.sp)
                    Slider(
                        value = coverPanY,
                        onValueChange = { coverPanY = it },
                        valueRange = -1f..1f,
                        steps = 19
                    )

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        OutlinedButton(
                            onClick = { coverCrop = false },
                            modifier = Modifier.weight(1f)
                        ) { Text(if (!coverCrop) "✓ احتواء" else "احتواء") }

                        OutlinedButton(
                            onClick = { coverCrop = true },
                            modifier = Modifier.weight(1f)
                        ) { Text(if (coverCrop) "✓ ملء وقص" else "ملء وقص") }
                    }

                    OutlinedButton(
                        onClick = {
                            coverHeight = 230f
                            coverZoom = 1f
                            coverPanX = 0f
                            coverPanY = 0f
                            coverCrop = false
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("إعادة ضبط أبعاد الغلاف") }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCoverDialog = false }) {
                    Text("تم", color = Champagne)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.clearArtwork()
                    showCoverDialog = false
                }) {
                    Text("إزالة الصورة", color = Danger)
                }
            }
        )
    }
}


@Composable
private fun Waveform(playing: Boolean) {
    val transition = rememberInfiniteTransition(label = "nagham_waveform")
    val animatedScale by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 680),
            repeatMode = RepeatMode.Reverse
        ),
        label = "waveform_scale"
    )

    val scale = if (playing) animatedScale else 1f

    Canvas(Modifier.fillMaxWidth().height(42.dp)) {
        val colors = listOf(
            Color(0xFF64748B),
            Color(0xFFCBD5E1),
            Champagne,
            RoyalGold,
            Color(0xFFCBD5E1),
            Champagne,
            RoyalGold
        )

        val barWidth = size.width / 18f

        for (i in 0 until 7) {
            val base = if (playing) 0.58f else 0.32f
            val factor = (base + (i % 4) * 0.09f) *
                if (playing) scale else 1f

            val height = size.height * factor.coerceIn(0.12f, 0.95f)
            val x = size.width * (i + 1) / 8f

            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(colors[i], colors[i].copy(alpha = 0.35f))
                ),
                topLeft = Offset(
                    x - barWidth / 2f,
                    (size.height - height) / 2f
                ),
                size = Size(barWidth, height),
                cornerRadius =
                    androidx.compose.ui.geometry.CornerRadius(barWidth)
            )
        }
    }
}
@Composable
private fun PlayerControl(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, size: Int, onClick: () -> Unit, emphasized: Boolean = false, number: String? = null) {
    val glassBrush = androidx.compose.ui.graphics.Brush.verticalGradient(
        0.0f to Color(0xFF0E1A33),
        0.48f to Color(0xFFB86B35),
        1.0f to Color(0xFFF2C94C)
    )
    val rimBrush = androidx.compose.ui.graphics.Brush.verticalGradient(
        listOf(Color(0x88FFFFFF), Color(0xFFD48242), Color(0xFFF6D365))
    )
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(61.dp)) {
        Box(
            modifier = Modifier
                .size(size.dp)
                .clip(CircleShape)
                .background(glassBrush)
                .border(if (emphasized) 2.dp else 1.2.dp, rimBrush, CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.75f)
                    .height(6.dp)
                    .background(
                        androidx.compose.ui.graphics.Brush.horizontalGradient(
                            listOf(Color.Transparent, Color(0xAAFF9A52), Color.Transparent)
                        )
                    )
            )
            Icon(
                icon,
                null,
                tint = Color(0xFFFFFBEB),
                modifier = Modifier.size(if (emphasized) 32.dp else 25.dp)
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(label, color = Champagne, fontSize = 9.sp, maxLines = 1)
    }
}

@Composable
private fun BottomPlayerAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val context = LocalContext.current
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable {
        com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(context, "زر مشغل الموسيقى: $label")
        onClick()
    }.padding(horizontal = 4.dp, vertical = 3.dp)) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(Gem), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Champagne, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(3.dp))
        Text(label, color = TextMuted, fontSize = 8.sp, maxLines = 1)
    }
}

@Composable
private fun TimeJumpDrawer(currentPosition: Long, duration: Long, onJump: (Long, Long, Long) -> Unit) {
    var hours by remember { mutableStateOf("0") }
    var minutes by remember { mutableStateOf("0") }
    var seconds by remember { mutableStateOf("0") }
    val maxDuration = duration.coerceAtLeast(0L)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(Color(0xFF121A28))
            .border(1.dp, DeepGold, RoundedCornerShape(15.dp)).padding(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column { Text("التقدم الحالي", color = TextMuted, fontSize = 9.sp); Text(formatTime(currentPosition), color = Champagne, fontSize = 12.sp) }
            Column(horizontalAlignment = Alignment.End) { Text("مدة المقطع الكاملة", color = TextMuted, fontSize = 9.sp); Text(formatTime(maxDuration), color = Champagne, fontSize = 12.sp) }
        }
        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TimeField("ساعة", hours, { hours = it }, Modifier.weight(1f))
            TimeField("دقيقة", minutes, { minutes = it }, Modifier.weight(1f))
            TimeField("ثانية", seconds, { seconds = it }, Modifier.weight(1f))
            Button(
                onClick = {
                    val h = hours.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    val m = minutes.toLongOrNull()?.coerceIn(0L, 59L) ?: 0L
                    val s = seconds.toLongOrNull()?.coerceIn(0L, 59L) ?: 0L
                    val target = h * 3_600L + m * 60L + s
                    if (maxDuration <= 0L || target * 1_000L <= maxDuration) onJump(h, m, s)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF26324D), contentColor = Champagne),
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 12.dp),
                shape = RoundedCornerShape(10.dp)
            ) { Text("انتقال", fontSize = 11.sp) }
        }
    }
}

@Composable
private fun TimeField(label: String, value: String, onValue: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = TextMuted, fontSize = 9.sp)
        OutlinedTextField(
            value = value,
            onValueChange = { onValue(it.filter(Char::isDigit).take(6)) },
            modifier = Modifier.fillMaxWidth().height(54.dp),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = LocalTextStyle.current.copy(color = TextMain, fontSize = 12.sp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Champagne, unfocusedBorderColor = Color(0xFF344055), focusedContainerColor = SurfaceDark, unfocusedContainerColor = SurfaceDark),
            shape = RoundedCornerShape(9.dp)
        )
    }
}

@Composable
private fun SettingsSheet(
    viewModel: NaghamViewModel,
    current: AudioTrackEntity?,
    libraryCount: Int,
    sortMode: SortMode,
    onSort: (SortMode) -> Unit,
    onClose: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenColorPreview: () -> Unit,
    onOpenErrorReports: () -> Unit,
    displayWidthScale: Float,
    onDisplayWidthScaleChange: (Float) -> Unit
) {
    val pitch by viewModel.pitchLevel.collectAsState()
    val speed by viewModel.speed.collectAsState()
    val skip by viewModel.skipSeconds.collectAsState()
    val sleepEnd by viewModel.sleepEndsAt.collectAsState()
    val removingDuplicates by viewModel.isRemovingDuplicates.collectAsState()
    val context = LocalContext.current
    var sleepNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sleepEnd) {
        while (sleepEnd > System.currentTimeMillis()) {
            sleepNow = System.currentTimeMillis()
            delay(1_000L)
        }
        sleepNow = System.currentTimeMillis()
    }
    var skipInput by remember(skip) { mutableStateOf(skip.toString()) }
    var minutesInput by remember { mutableStateOf("30") }
    var deleteArmed by remember { mutableStateOf(false) }
    var emptyLibraryConfirm by remember { mutableStateOf(false) }
    var sortExpanded by remember { mutableStateOf(false) }
    val settingsScrollState = rememberScrollState()
    val cappedSettingsFling = rememberCappedNaghamFlingBehavior()

    LaunchedEffect(deleteArmed) {
        if (deleteArmed) {
            delay(4_000L)
            deleteArmed = false
        }
    }

    Column(
        Modifier.fillMaxWidth().fillMaxHeight(0.94f)
            .clipToBounds()
            .verticalScroll(settingsScrollState, flingBehavior = cappedSettingsFling)
            .padding(horizontal = 16.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        Text("الإعدادات", color = Champagne, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.align(Alignment.CenterHorizontally))

        SettingsSection("نسبة عرض واجهة التطبيق", Icons.Default.AspectRatio) {
            Text(
                "تحكم في عرض الواجهة وعناصرها دون تغيير ملفات الهاتف أو ملفات الوسائط.",
                color = TextMuted, fontSize = 11.sp
            )
            Text(
                "${(displayWidthScale * 100).roundToInt()}%",
                color = Champagne, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
            Slider(
                value = displayWidthScale,
                onValueChange = onDisplayWidthScaleChange,
                valueRange = 0.70f..1.30f,
                steps = 11
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("70%", color = TextMuted, fontSize = 10.sp)
                Text("100%", color = TextMuted, fontSize = 10.sp)
                Text("130%", color = TextMuted, fontSize = 10.sp)
            }
            OutlinedButton(
                onClick = { onDisplayWidthScaleChange(1.0f) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("إعادة العرض إلى الوضع الطبيعي")
            }
        }

        SettingsSection("المقطع الصوتي الحالي", Icons.Default.MusicNote) {
            Text(current?.title ?: "لا يوجد مقطع قيد الاختيار", color = TextMain, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = viewModel::shareCurrentFile,
                    enabled = current != null,
                    modifier = Modifier.weight(1f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne, disabledContentColor = TextMuted)
                ) { Icon(Icons.Default.Share, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(5.dp)); Text("مشاركة الملف الصوتي", fontSize = 11.sp) }
                Button(
                    onClick = { current?.let(viewModel::trashTrack); onClose() },
                    enabled = current != null,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF451D2A), contentColor = Color(0xFFFFC6CF), disabledContainerColor = Gem),
                    shape = RoundedCornerShape(11.dp)
                ) { Icon(Icons.Default.Delete, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(5.dp)); Text("نقل إلى السلة", fontSize = 11.sp) }
            }
            OutlinedButton(
                onClick = { current?.let(viewModel::toggleFavorite) },
                enabled = current != null, modifier = Modifier.fillMaxWidth(),
                border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne, disabledContentColor = TextMuted)
            ) {
                Icon(if (current?.isFavorite == true) Icons.Default.Favorite else Icons.Default.FavoriteBorder, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (current?.isFavorite == true) "إزالة من المفضلة" else "إضافة إلى المفضلة", fontSize = 11.sp)
            }
        }

        SettingsSection("إدارة المكتبة", Icons.Default.LibraryMusic) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("عدد الملفات في المكتبة", color = TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(libraryCount.toString(), color = Champagne, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onOpenTrash, modifier = Modifier.weight(1f), border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold), colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne)) {
                    Icon(Icons.Default.DeleteOutline, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("فتح السلة", fontSize = 11.sp)
                }
                Button(
                    onClick = { if (deleteArmed) { viewModel.trashAll(); deleteArmed = false } else deleteArmed = true },
                    modifier = Modifier.weight(1.25f),
                    colors = ButtonDefaults.buttonColors(containerColor = if (deleteArmed) Color(0xFF722B37) else Color(0xFF451D2A), contentColor = Color(0xFFFFCCD3)),
                    shape = RoundedCornerShape(10.dp)
                ) { Text(if (deleteArmed) "اضغط ثانية للتأكيد" else "حذف جميع الملفات", fontSize = 11.sp) }
            }
            if (deleteArmed) Text("سيتم نقل الملفات كلها إلى سلة المهملات خلال 4 ثوانٍ؛ لن تُحذف من الهاتف.", color = Danger, fontSize = 10.sp)
            OutlinedButton(
                onClick = viewModel::removeDuplicates,
                enabled = !removingDuplicates && libraryCount > 1,
                modifier = Modifier.fillMaxWidth(),
                border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne, disabledContentColor = TextMuted)
            ) {
                if (removingDuplicates) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(7.dp))
                    Text("جارٍ فحص تطابق الملفات…", fontSize = 11.sp)
                } else {
                    Icon(Icons.Default.FindReplace, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("فحص وإزالة الملفات المكررة", fontSize = 11.sp)
                }
            }
        }

        SettingsSection("الترتيب حسب", Icons.Default.Sort) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Gem).clickable { sortExpanded = true }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(sortMode.title, color = Champagne, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Icon(Icons.Default.ExpandMore, null, tint = RoyalGold)
                DropdownMenu(expanded = sortExpanded, onDismissRequest = { sortExpanded = false }, modifier = Modifier.background(SurfaceDark).heightIn(max = 440.dp)) {
                    SortMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.title, color = if (mode == sortMode) Champagne else TextMain, fontSize = 12.sp) },
                            leadingIcon = if (mode == sortMode) ({ Icon(Icons.Default.Check, null, tint = RoyalGold) }) else null,
                            onClick = { onSort(mode); sortExpanded = false }
                        )
                    }
                }
            }
            Text("القائمة العائمة أعلى المكتبة تستخدم خيار الترتيب نفسه فوراً.", color = TextMuted, fontSize = 10.sp)
        }

        SettingsSection("طبقات الصوت — مستقلة عن السرعة", Icons.Default.GraphicEq) {
            Text("اختر طبقة صوت مستقلة مع المحافظة على زمن المقطع وسرعة التشغيل.", color = TextMuted, fontSize = 10.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PitchChoice("خفض أوضح", -2, pitch, viewModel::setPitch, Modifier.weight(1f))
                PitchChoice("خفض خفيف", -1, pitch, viewModel::setPitch, Modifier.weight(1f))
                PitchChoice("رفع خفيف", 1, pitch, viewModel::setPitch, Modifier.weight(1f))
                PitchChoice("رفع أوضح", 2, pitch, viewModel::setPitch, Modifier.weight(1f))
            }
            OutlinedButton(onClick = { viewModel.setPitch(0) }, modifier = Modifier.fillMaxWidth(), border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold), colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne)) {
                Text("إعادة ضبط الطبقة · طبيعية", fontSize = 11.sp)
            }
        }

        SettingsSection("سرعة التشغيل — مستقلة عن الطبقة", Icons.Default.Speed) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("السرعة", color = TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(String.format(Locale.US, "%.2f×", speed), color = Champagne, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Slider(
                value = speed,
                onValueChange = viewModel::setSpeed,
                valueRange = 0.75f..1.50f,
                steps = 14,
                colors = SliderDefaults.colors(thumbColor = Champagne, activeTrackColor = RoyalGold, inactiveTrackColor = Color(0xFF344055))
            )
            OutlinedButton(onClick = { viewModel.setSpeed(1f) }, modifier = Modifier.fillMaxWidth(), border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold), colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne)) {
                Text("إعادة السرعة إلى 1.00×", fontSize = 11.sp)
            }
        }

        SettingsSection("مدة التقديم والرجوع", Icons.Default.FastForward) {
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

        SettingsSection("مؤقت النوم", Icons.Default.Bedtime) {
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
            if (sleepEnd > sleepNow) {
                Text(
                    "المؤقت نشط · المتبقي ${formatTime((sleepEnd - sleepNow).coerceAtLeast(0L))}",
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

        SettingsSection("المظهر والألوان الفاخرة", Icons.Default.Palette) {
            Text("اختر لون واجهة التطبيق؛ يتغير شكل قوائم الموسيقى والفيديو فوراً.", color = TextMuted, fontSize = 10.sp)
            NaghamThemePicker()
            Text("معاينة لوحة الألوان المعدنية الملكية وتدرجات الزجاج والشرائط المتقزحة.", color = TextMuted, fontSize = 10.sp)
            OutlinedButton(
                onClick = onOpenColorPreview,
                modifier = Modifier.fillMaxWidth(),
                border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne)
            ) {
                Icon(Icons.Default.Palette, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("معاينة الثيم والألوان الفاخرة", fontSize = 11.sp)
            }
        }

        SettingsSection("تقرير الأخطاء وسجل الأعطال", Icons.Default.BugReport) {
            Text("استعراض سجل الأخطاء والانهيارات المسجلة مع خيارات النسخ والمشاركة والتصدير.", color = TextMuted, fontSize = 10.sp)
            Spacer(Modifier.height(6.dp))
            var errorLoggingEnabled by remember { mutableStateOf(CrashHandler.isEnabled(context)) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("تسجيل الأخطاء تلقائياً", color = TextMain, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("عند الإيقاف يتوقف النظام عن تسجيل الأخطاء كلياً.", color = TextMuted, fontSize = 10.sp)
                }
                Switch(
                    checked = errorLoggingEnabled,
                    onCheckedChange = {
                        errorLoggingEnabled = it
                        CrashHandler.setEnabled(context, it)
                        if (it) {
                            com.nagham.videoplayer.CrashLogger.setEnabled(context, true)
                            com.nagham.diagnostics.AppDiagnosticsRecorder.startMainThreadJankMonitor(context)
                        } else {
                            com.nagham.diagnostics.AppDiagnosticsRecorder.stopMainThreadJankMonitor()
                            com.nagham.videoplayer.CrashLogger.setEnabled(context, false)
                        }
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = Obsidian, checkedTrackColor = Champagne)
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onOpenErrorReports,
                modifier = Modifier.fillMaxWidth(),
                border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne)
            ) {
                Icon(Icons.Default.BugReport, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("فتح سجل تقارير الأخطاء", fontSize = 11.sp)
            }
        }

        Text("نغم الأفضل HD · إصدار 1.0.0", color = TextMuted, fontSize = 10.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
    }
}

@Composable
private fun PitchChoice(label: String, value: Int, current: Int, onClick: (Int) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = { onClick(value) },
        modifier = modifier.height(58.dp),
        color = if (current == value) GemActive else Gem,
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(if (current == value) 1.4.dp else 0.7.dp, if (current == value) Champagne else Color(0xFF344055))
    ) {
        Column(Modifier.padding(horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(if (value > 0) "+$value" else value.toString(), color = Champagne, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(label, color = TextMuted, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardDark)
            .border(0.8.dp, Color(0xFF283247), RoundedCornerShape(16.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = Champagne, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text(title, color = Champagne, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Icon(
                if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                null,
                tint = Champagne,
                modifier = Modifier.size(20.dp)
            )
        }
        if (expanded) {
            content()
        }
    }
}

@Composable
private fun TrashScreen(
    items: List<AudioTrackEntity>,
    onBack: () -> Unit,
    onRestore: (AudioTrackEntity) -> Unit,
    onDelete: (AudioTrackEntity, (IntentSender) -> Unit) -> Unit,
    onCompleteDelete: (AudioTrackEntity) -> Unit,
    onCompleteBulkDelete: (List<String>) -> Unit,
    onEmpty: ((IntentSender, List<String>) -> Unit) -> Unit
) {
    var confirmEmpty by remember { mutableStateOf(false) }
    var awaitingDelete by remember { mutableStateOf<AudioTrackEntity?>(null) }
    var awaitingBulkDelete by remember { mutableStateOf<List<String>?>(null) }
    val deletePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val selected = awaitingDelete
        val bulk = awaitingBulkDelete
        awaitingDelete = null
        awaitingBulkDelete = null
        if (result.resultCode == Activity.RESULT_OK) {
            if (selected != null) onCompleteDelete(selected)
            if (bulk != null) onCompleteBulkDelete(bulk)
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowForward, "عودة", tint = Champagne) }
            Column(Modifier.weight(1f)) {
                Text("سلة المهملات", color = Champagne, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("${items.size} ملف · يمكن استعادة موضع الاستماع", color = TextMuted, fontSize = 10.sp)
            }
            TextButton(onClick = { confirmEmpty = true }, enabled = items.isNotEmpty()) { Text("إفراغ السلة", color = Danger, fontSize = 11.sp) }
        }
        if (items.isEmpty()) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Default.DeleteSweep, null, tint = DeepGold, modifier = Modifier.size(64.dp))
                Text("السلة فارغة", color = Champagne, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
                items(items, key = { it.uri }) { item ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(CardDark).border(0.7.dp, Color(0xFF283247), RoundedCornerShape(14.dp)).padding(11.dp)) {
                        Text(item.title, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("السبب: ${item.trashReason} · الموضع المحفوظ: ${formatTime(item.lastPositionMs)}", color = TextMuted, fontSize = 10.sp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onRestore(item) }, modifier = Modifier.weight(1f), border = androidx.compose.foundation.BorderStroke(1.dp, RoyalGold), colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne)) {
                                Icon(Icons.Default.Restore, null, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(4.dp)); Text("استعادة", fontSize = 11.sp)
                            }
                            OutlinedButton(onClick = {
                                onDelete(item) { sender ->
                                    awaitingDelete = item
                                    deletePermissionLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build())
                                }
                            }, modifier = Modifier.weight(1f), border = androidx.compose.foundation.BorderStroke(1.dp, Danger), colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger)) {
                                Icon(Icons.Default.DeleteForever, null, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(4.dp)); Text("حذف نهائي", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            containerColor = SurfaceDark,
            title = { Text("إفراغ سلة المهملات؟", color = Champagne) },
            text = { Text("سيحاول التطبيق حذف الملفات الأصلية نهائياً من الهاتف. قد يطلب أندرويد موافقتك على دفعات للملفات المحمية.", color = TextMuted) },
            confirmButton = {
                TextButton(onClick = {
                    confirmEmpty = false
                    onEmpty { sender, uris ->
                        awaitingBulkDelete = uris
                        deletePermissionLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build())
                    }
                }) { Text("حذف نهائي", color = Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("إلغاء", color = TextMuted) } }
        )
    }
}

@Composable
private fun ConverterScreen(tracks: List<AudioTrackEntity>, onBack: () -> Unit, onImportAudio: () -> Unit) {
    var selected by remember(tracks) { mutableStateOf(tracks.firstOrNull()) }
    var expanded by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var status by remember { mutableStateOf("اختر مقطعاً صوتياً ثم ابدأ التحويل إلى MP4") }
    var converting by remember { mutableStateOf(false) }
    var conversionJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val createVideo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { destination ->
        if (destination != null && selected != null) {
            converting = true
            progress = 0f
            status = "جارٍ إنشاء فيديو HD..."
            conversionJob = scope.launch {
                val result = runCatching {
                    com.naghambest.hd.converter.AudioVideoConverter.export(
                        context = context,
                        audioUri = Uri.parse(selected!!.uri),
                        title = selected!!.title,
                        destination = destination,
                        onProgress = { value -> progress = value }
                    )
                }
                converting = false
                status = if (result.isSuccess) "اكتمل حفظ الفيديو بنجاح" else "تعذر التحويل: ${result.exceptionOrNull()?.localizedMessage ?: "خطأ في الترميز"}"
            }
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowForward, "عودة", tint = Champagne) }
            Text("تحويل الصوت إلى فيديو", color = Champagne, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(22.dp))
        SettingsSection("اختيار المقطع الصوتي", Icons.Default.AudioFile) {
            OutlinedButton(onClick = onImportAudio, modifier = Modifier.fillMaxWidth(), border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold), colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne)) {
                Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("اختيار ملف صوتي من الجهاز", fontSize = 11.sp)
            }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Gem).clickable { expanded = true }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(selected?.title ?: "اختيار من القائمة", color = TextMain, fontSize = 13.sp)
                    Text(selected?.let { "المدة ${formatTime(it.durationMs)} · ${formatSize(it.sizeBytes)}" } ?: "لا توجد ملفات محددة", color = TextMuted, fontSize = 10.sp)
                }
                Icon(Icons.Default.ExpandMore, null, tint = Champagne)
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, modifier = Modifier.background(SurfaceDark).heightIn(max = 400.dp)) {
                    tracks.forEach { track ->
                        DropdownMenuItem(text = { Text(track.title, color = TextMain, fontSize = 12.sp) }, onClick = { selected = track; expanded = false })
                    }
                }
            }
        }
        Spacer(Modifier.height(13.dp))
        SettingsSection("إعداد الفيديو HD", Icons.Default.Movie) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.HighQuality, null, tint = Champagne)
                Spacer(Modifier.width(7.dp))
                Text("1280 × 720 · MP4 · خلفية متدرجة وعنوان المقطع", color = TextMain, fontSize = 11.sp)
            }
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape), color = RoyalGold, trackColor = Color(0xFF2A3549))
            Text(if (converting) "${(progress * 100).roundToInt()}%" else status, color = TextMuted, fontSize = 11.sp)
            GoldButton(if (converting) "جارٍ التحويل..." else "تحويل إلى فيديو HD", Icons.Default.Movie, enabled = selected != null && !converting) {
                selected?.let { createVideo.launch("${it.title}.mp4") }
            }
            if (converting) {
                OutlinedButton(
                    onClick = { conversionJob?.cancel(); converting = false; status = "تم إلغاء التحويل" },
                    modifier = Modifier.fillMaxWidth(), border = androidx.compose.foundation.BorderStroke(1.dp, Danger),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Danger)
                ) { Text("إلغاء التحويل", fontSize = 11.sp) }
            }
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth(), border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold), colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne)) { Text("العودة لقائمة الموسيقى") }
            Text("يحافظ ملف MP4 الناتج على الصوت الأصلي ويضيف خلفية ثابتة بتدرج ملكي.", color = TextMuted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun GoldButton(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1D263B), contentColor = Champagne, disabledContainerColor = Gem, disabledContentColor = TextMuted),
        border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold),
        shape = RoundedCornerShape(12.dp)
    ) {
        Icon(icon, null, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

private fun formatTime(milliseconds: Long): String {
    val total = (milliseconds.coerceAtLeast(0L) / 1_000L)
    val hours = total / 3_600L
    val minutes = (total % 3_600L) / 60L
    val seconds = total % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
private fun AudioVideoBottomNavigation(
    onSettings: () -> Unit,
    onTrash: () -> Unit,
    onPlayer: () -> Unit,
    onLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier.fillMaxWidth().background(Color(0xFF080B12))
            .border(0.7.dp, Color(0xFF263248), RoundedCornerShape(topStart = 15.dp, topEnd = 15.dp))
            .navigationBarsPadding().padding(horizontal = 5.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        BottomNavItem(Icons.Default.LibraryMusic, "المكتبة", true, Modifier.weight(1f), onLibrary)
        BottomNavItem(Icons.Default.MusicNote, "المشغل", false, Modifier.weight(1f), onPlayer)
        BottomNavItem(Icons.Default.DeleteSweep, "السلة", false, Modifier.weight(1f), onTrash)
        BottomNavItem(Icons.Default.Settings, "الإعدادات", false, Modifier.weight(1f), onSettings)
    }
}

@Composable
private fun LibraryBottomNavigation(
    currentPage: AppPage,
    showFavorites: Boolean,
    modifier: Modifier = Modifier,
    onLibrary: () -> Unit,
    onVideo: () -> Unit,
    onSummaries: () -> Unit,
    onSettings: () -> Unit,
    onFavorites: () -> Unit,
    onPlayer: () -> Unit,
    onTrash: () -> Unit,
    onDuplicates: () -> Unit,
    onConverter: () -> Unit
) {
    Row(
        modifier.fillMaxWidth()
            .background(Color(0xFF080B12))
            .border(
                0.7.dp, Color(0xFF263248),
                RoundedCornerShape(topStart = 15.dp, topEnd = 15.dp)
            )
            .navigationBarsPadding()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 5.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BottomNavItem(Icons.Default.VideoLibrary, "الفيديو", false, Modifier.width(78.dp), onVideo)
        BottomNavItem(Icons.Default.LibraryMusic, "الموسيقى", currentPage == AppPage.LIBRARY, Modifier.width(78.dp), onLibrary)
        BottomNavItem(Icons.Default.FolderOpen, "الملخصات", currentPage == AppPage.SUMMARIES, Modifier.width(78.dp), onSummaries)
        BottomNavItem(Icons.Default.Favorite, "المفضلة", currentPage == AppPage.FAVORITES, Modifier.width(78.dp), onFavorites)
        BottomNavItem(Icons.Default.MusicNote, "المشغل", false, Modifier.width(78.dp), onPlayer)
        BottomNavItem(Icons.Default.DeleteSweep, "السلة", false, Modifier.width(78.dp), onTrash)
        BottomNavItem(Icons.Default.FindReplace, "التطابق", false, Modifier.width(78.dp), onDuplicates)
        BottomNavItem(Icons.Default.Transform, "التحويل", false, Modifier.width(78.dp), onConverter)
    }
}

@Composable
private fun BottomNavItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val context = LocalContext.current

    Column(
        modifier.fillMaxWidth()
            .clickable {
                com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(
                    context,
                    "ضغط أيقونة التنقل: $label"
                )
                onClick()
            }
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(11.dp))
                .then(if (selected) Modifier.background(NaghamOrangeBrush) else Modifier.background(Color.Transparent))
                .border(if (selected) 1.dp else 0.dp, if (selected) NaghamOrangeBorder else Color.Transparent, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = if (selected) Color.White else TextMuted, modifier = Modifier.size(23.dp))
        }
        Text(
            label, color = if (selected) Champagne else TextMuted,
            fontSize = 9.sp, maxLines = 1, softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ColorPreviewScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowForward, "عودة", tint = Champagne) }
            Text("معاينة لوحة الألوان الملكية والزجاجية", color = Champagne, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingsSection("اللوحة المعدنية الملكية (Royal Metallic Palette)", Icons.Default.Palette) {
                Text("تدرجات الذهب الغني (#D4AF37)، النحاس والذهب الوردي (#B76E79)، والفولاذ المصقول/الفضة (#C0C5CE / #8E95A0).", color = TextMuted, fontSize = 11.sp)
                Box(
                    Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(12.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFFD4AF37), Color(0xFFB76E79), Color(0xFFC0C5CE))))
                ) {
                    Box(Modifier.align(Alignment.Center)) {
                        Text("تدرج الذهب والفضة والفولاذ المصقول", color = Obsidian, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ColorCard("ذهب غني", Color(0xFFD4AF37), Modifier.weight(1f))
                    ColorCard("نحاس وردي", Color(0xFFB76E79), Modifier.weight(1f))
                    ColorCard("فولاذ مصقول", Color(0xFFC0C5CE), Modifier.weight(1f))
                }
            }

            SettingsSection("شريط التمرير المتدرج المتقزح (Iridescent Seekbar)", Icons.Default.LinearScale) {
                Text("شريط عريض فاخر بتدرج قوس قزح (#7C3AED -> #A855F7 -> #EC4899 -> #3B82F6 -> #06B6D4) مع حلقة معدنية بارزة.", color = TextMuted, fontSize = 11.sp)
                Box(
                    Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF7C3AED), Color(0xFFA855F7), Color(0xFFEC4899), Color(0xFF3B82F6), Color(0xFF06B6D4)))),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape)
                            .background(Brush.radialGradient(listOf(Color.White, Color(0xFFC0C5CE), Color(0xFF8E95A0))))
                            .border(1.5.dp, Champagne, CircleShape)
                    )
                }
            }

            SettingsSection("أيقونات الموسيقى الزجاجية المتدرجة", Icons.Default.MusicNote) {
                Text("أيقونات تتوسطها تدرجات دائرية أو خطية من الذهب والفضة مع تأثير زجاجي فاخر.", color = TextMuted, fontSize = 11.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Box(
                        Modifier.size(56.dp).clip(CircleShape)
                            .background(Brush.radialGradient(listOf(Color(0xFFFFD700), Color(0xFFD4AF37), Color(0xFFB76E79))))
                            .border(1.dp, Champagne, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.MusicNote, null, tint = Obsidian, modifier = Modifier.size(28.dp))
                    }
                    Box(
                        Modifier.size(56.dp).clip(RoundedCornerShape(16.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFFC0C5CE), Color(0xFF8E95A0), Color(0xFFD4AF37))))
                            .border(1.dp, Champagne, RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.HighQuality, null, tint = Obsidian, modifier = Modifier.size(28.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ColorCard(title: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(10.dp)).background(CardDark).border(0.7.dp, Color(0xFF283247), RoundedCornerShape(10.dp)).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(color).border(1.dp, Champagne, CircleShape))
        Spacer(Modifier.height(4.dp))
        Text(title, color = TextMain, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ErrorReportsScreen(viewModel: NaghamViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val errorScope = rememberCoroutineScope()
    var errorLogs by remember { mutableStateOf(emptyList<String>()) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var clearingLogs by remember { mutableStateOf(false) }

    LaunchedEffect(context) {
        errorLogs = withContext(Dispatchers.IO) { getStoredErrorLogs(context) }
    }

    val shareAllLogs: () -> Unit = {
        val completeText = errorLogs.joinToString("\n\n---\n\n")
        errorScope.launch {
            val fileResult = withContext(Dispatchers.IO) {
                runCatching {
                    java.io.File(context.cacheDir, "nagham-error-reports.txt").apply {
                        writeText(completeText, Charsets.UTF_8)
                    }
                }
            }

            fileResult.onSuccess { file ->
                runCatching {
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "NaghamBestHD - Error Reports")
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = android.content.ClipData.newUri(
                            context.contentResolver,
                            "Nagham Error Reports",
                            uri
                        )
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(
                        Intent.createChooser(intent, "مشاركة ملف سجل الأخطاء")
                    )
                }.onFailure {
                    viewModel.showMessage(
                        "تعذرت مشاركة الملف: ${it.localizedMessage ?: "خطأ غير معروف"}"
                    )
                }
            }.onFailure {
                viewModel.showMessage(
                    "تعذر إنشاء ملف السجل: ${it.localizedMessage ?: "خطأ"}"
                )
            }
        }
    }


    val exportAllLogsAsJson: () -> Unit = {
        val logsSnapshot = errorLogs.toList()

        errorScope.launch {
            val fileResult = withContext(Dispatchers.IO) {
                runCatching {
                    val jsonLogs = org.json.JSONArray()

                    logsSnapshot.forEachIndexed { index, log ->
                        val category = when {
                            log.contains("MAIN_THREAD_JANK", ignoreCase = true) ->
                                "main_thread_jank"
                            log.contains("MEDIA3", ignoreCase = true) ||
                                log.contains("VIDEO", ignoreCase = true) ->
                                "video"
                            else -> "application"
                        }

                        jsonLogs.put(
                            org.json.JSONObject().apply {
                                put("number", index + 1)
                                put("category", category)
                                put("rawLog", log)
                            }
                        )
                    }

                    val document = org.json.JSONObject().apply {
                        put("format", "NaghamBestHD-ErrorReports")
                        put("schemaVersion", 1)
                        put("exportedAtEpochMs", System.currentTimeMillis())
                        put("total", jsonLogs.length())
                        put("logs", jsonLogs)
                    }

                    java.io.File(
                        context.cacheDir,
                        "nagham-error-reports.json"
                    ).apply {
                        writeText(document.toString(2), Charsets.UTF_8)
                    }
                }
            }

            fileResult.onSuccess { file ->
                runCatching {
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )

                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(
                            Intent.EXTRA_SUBJECT,
                            "NaghamBestHD - Error Reports JSON"
                        )
                        putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = android.content.ClipData.newUri(
                            context.contentResolver,
                            "Nagham Error Reports JSON",
                            uri
                        )
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }

                    context.startActivity(
                        Intent.createChooser(
                            intent,
                            "تصدير سجل الأخطاء بصيغة JSON"
                        )
                    )
                }.onFailure {
                    viewModel.showMessage(
                        "تعذرت مشاركة ملف JSON: ${it.localizedMessage ?: "خطأ"}"
                    )
                }
            }.onFailure {
                viewModel.showMessage(
                    "تعذر إنشاء ملف JSON: ${it.localizedMessage ?: "خطأ"}"
                )
            }
        }
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .padding(horizontal = 14.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Default.ArrowForward, "عودة", tint = Champagne)
            }

            Column(Modifier.weight(1f)) {
                Text(
                    "تقرير الأخطاء (سجل الأعطال)",
                    color = Champagne,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text("${errorLogs.size} تقرير مسجل", color = TextMuted, fontSize = 10.sp)
            }

            IconButton(onClick = {
                errorScope.launch {
                    val refreshed = withContext(Dispatchers.IO) {
                        getStoredErrorLogs(context)
                    }
                    errorLogs = refreshed
                    viewModel.showMessage("تم تحديث سجل الأخطاء")
                }
            }) {
                Icon(Icons.Default.Refresh, "تحديث السجل", tint = Champagne)
            }

            if (errorLogs.isNotEmpty()) {
                IconButton(onClick = {
                    val completeText = errorLogs.joinToString("\n\n---\n\n")
                    val clipboard = context.getSystemService(
                        android.content.Context.CLIPBOARD_SERVICE
                    ) as android.content.ClipboardManager

                    val copied = runCatching {
                        clipboard.setPrimaryClip(
                            android.content.ClipData.newPlainText(
                                "NaghamBestHD Error Reports",
                                completeText
                            )
                        )
                        clipboard.hasPrimaryClip() &&
                            clipboard.primaryClip?.getItemAt(0)?.text?.toString() == completeText
                    }.getOrDefault(false)

                    if (copied) {
                        viewModel.showMessage("تم التحقق من نسخ جميع التقارير إلى الحافظة")
                    } else {
                        viewModel.showMessage("تعذر التحقق من نسخ النص كاملاً؛ سيتم فتح مشاركة الملف")
                        shareAllLogs()
                    }
                }) {
                    Icon(Icons.Default.ContentCopy, "نسخ الكل", tint = Champagne)
                }

                IconButton(onClick = shareAllLogs) {
                    Icon(Icons.Default.Share, "مشاركة جميع السجلات", tint = Champagne)
                }

                IconButton(onClick = exportAllLogsAsJson) {
                    Text(
                        "JSON",
                        color = Champagne,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                IconButton(onClick = { showClearAllConfirm = true }) {
                    Icon(Icons.Default.DeleteSweep, "حذف جميع السجلات", tint = Danger)
                }
            }
        }

        if (errorLogs.isEmpty()) {
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Default.CheckCircle, null, tint = RoyalGold, modifier = Modifier.size(64.dp))
                Spacer(Modifier.height(10.dp))
                Text("لا توجد أخطاء مسجلة حتى الآن", color = Champagne, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("ستظهر هنا الأعطال التي يرصدها التطبيق ومشغل الفيديو.", color = TextMuted, fontSize = 11.sp)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 20.dp)
            ) {
                itemsIndexed(errorLogs) { index, log ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(CardDark)
                            .border(0.7.dp, Color(0xFF283247), RoundedCornerShape(14.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "خطأ #${errorLogs.size - index}",
                                color = Danger,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = {
                                    val clipboard = context.getSystemService(
                                        android.content.Context.CLIPBOARD_SERVICE
                                    ) as android.content.ClipboardManager
                                    val copied = runCatching {
                                        clipboard.setPrimaryClip(
                                            android.content.ClipData.newPlainText("Error Report", log)
                                        )
                                        clipboard.hasPrimaryClip() &&
                                            clipboard.primaryClip?.getItemAt(0)?.text?.toString() == log
                                    }.getOrDefault(false)
                                    viewModel.showMessage(
                                        if (copied) "تم نسخ التقرير والتحقق منه"
                                        else "تعذر التحقق من النسخ"
                                    )
                                },
                                border = androidx.compose.foundation.BorderStroke(1.dp, DeepGold),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Champagne),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("نسخ", fontSize = 10.sp)
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when {
                                    log.contains("MAIN_THREAD_JANK") -> "تهنيج الخيط الرئيسي"
                                    log.contains("MEDIA3") || log.contains("VIDEO") -> "سجل مشغل الفيديو"
                                    else -> "سجل التطبيق"
                                },
                                color = Champagne,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = {
                                errorScope.launch(Dispatchers.IO) {
                                    val removed = deleteStoredErrorLog(context, log)
                                    val refreshed = getStoredErrorLogs(context)
                                    withContext(Dispatchers.Main) {
                                        errorLogs = refreshed
                                        if (removed) viewModel.showMessage("تم حذف السجل المحدد")
                                    }
                                }
                            }) {
                                Icon(Icons.Default.DeleteOutline, "حذف السجل", tint = Danger)
                            }
                        }

                        Text(
                            log,
                            color = TextMain,
                            fontSize = 11.sp,
                            maxLines = 100,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { if (!clearingLogs) showClearAllConfirm = false },
            containerColor = SurfaceDark,
            title = { Text("حذف جميع سجلات الأخطاء؟", color = Champagne) },
            text = {
                Text(
                    "سيتم حذف جميع سجلات التطبيق والفيديو والتشخيصات والسجلات القديمة نهائياً. لا يمكن التراجع عن هذا الإجراء.",
                    color = TextMuted
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !clearingLogs,
                    onClick = {
                        clearingLogs = true
                        errorScope.launch {
                            withContext(Dispatchers.IO) {
                                clearStoredErrorLogs(context)
                            }
                            errorLogs = emptyList()
                            clearingLogs = false
                            showClearAllConfirm = false
                            viewModel.showMessage("تم حذف جميع سجلات الأخطاء")
                        }
                    }
                ) {
                    Text(if (clearingLogs) "جارٍ الحذف..." else "حذف الكل", color = Danger)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !clearingLogs,
                    onClick = { showClearAllConfirm = false }
                ) {
                    Text("إلغاء", color = TextMuted)
                }
            }
        )
    }
}


private fun clearStoredErrorLogs(context: android.content.Context) {
    context.getSharedPreferences("nagham_errors", android.content.Context.MODE_PRIVATE)
        .edit().remove("logs").apply()

    CrashHandler.clearLogs(context)
    com.nagham.videoplayer.CrashLogger.clear(context)
    com.nagham.diagnostics.AppDiagnosticsRecorder.clearLogs(context)
}

private fun deleteStoredErrorLog(context: android.content.Context, entry: String): Boolean {
    var removed = false
    val legacy = context.getSharedPreferences("nagham_errors", android.content.Context.MODE_PRIVATE)
    val legacySet = legacy.getStringSet("logs", emptySet())?.toMutableSet() ?: mutableSetOf()
    if (legacySet.remove(entry)) { legacy.edit().putStringSet("logs", legacySet).apply(); removed = true }
    if (CrashHandler.deleteLog(context, entry)) removed = true
    if (com.nagham.videoplayer.CrashLogger.deleteLogEntry(context, entry)) removed = true
    if (com.nagham.diagnostics.AppDiagnosticsRecorder.deleteLogEntry(context, entry)) removed = true
    return removed
}

private fun getStoredErrorLogs(context: android.content.Context): List<String> {
    val allLogs = mutableListOf<String>()

    // Keep legacy entries created by older app builds.
    val legacyPrefs = context.getSharedPreferences("nagham_errors", android.content.Context.MODE_PRIVATE)
    val legacySet = legacyPrefs.getStringSet("logs", emptySet()) ?: emptySet()
    allLogs.addAll(legacySet)

    // Read the crash store actually written by CrashHandler.
    allLogs.addAll(CrashHandler.getLogs(context))

    // Video playback errors are written by Media3/CrashLogger to app-private storage.
    val videoLog = runCatching {
        com.nagham.videoplayer.CrashLogger.read(context)
    }.getOrDefault("")
    if (videoLog.isNotBlank() && videoLog != "تعذر قراءة سجل الأخطاء") {
        val videoEntries = Regex("(?=\\n\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3}\\])").split(videoLog)
            .map { it.trim() }.filter { it.isNotBlank() }
        allLogs.addAll(videoEntries)
    }

    // Include main-thread stalls and diagnostics collected by AppDiagnosticsRecorder.
    val diagnostics = runCatching {
        com.nagham.diagnostics.AppDiagnosticsRecorder.readLogs(context)
    }.getOrDefault("")
    if (diagnostics.isNotBlank()) {
        val diagnosticEntries = Regex("(?=\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3}\\])").split(diagnostics)
            .map { it.trim() }.filter { it.isNotBlank() }
        allLogs.addAll(diagnosticEntries)
    }

    return allLogs.filter { it.isNotBlank() }.distinct().asReversed()
}

