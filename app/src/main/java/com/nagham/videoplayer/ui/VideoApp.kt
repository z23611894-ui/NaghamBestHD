@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.media3.common.util.UnstableApi::class
)

package com.nagham.videoplayer.ui

import android.app.Activity
import android.content.res.Configuration
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nagham.videoplayer.CrashLogger
import com.nagham.videoplayer.VideoViewModel
import com.nagham.videoplayer.data.VideoGrouping
import com.nagham.videoplayer.data.VideoTrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.collect
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.draw.alpha
import kotlinx.coroutines.launch
import com.nagham.theme.NaghamPalette
import com.nagham.theme.NaghamThemePicker

private val PageBg: Color get() = NaghamPalette.background
private val CardBg: Color get() = NaghamPalette.surface
private val CardRaised: Color get() = NaghamPalette.card
private val Accent: Color get() = NaghamPalette.accent
private val AccentPink: Color get() = NaghamPalette.accentAlt
private val SoftText: Color get() = NaghamPalette.text
private val MutedText: Color get() = NaghamPalette.muted
private val Warning: Color get() = NaghamPalette.danger

private val videoThumbCache = object : LruCache<String, Bitmap>(6 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
}

@Composable
fun VideoApp(viewModel: VideoViewModel) {
    val videos by viewModel.videos.collectAsState()
    val folders by viewModel.folders.collectAsState()
    val trash by viewModel.trash.collectAsState()
    val lastUri by viewModel.lastVideoUri.collectAsState()
    val currentVideo by viewModel.currentVideo.collectAsState()
    val openPlayerRequest by viewModel.openPlayerRequest.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val message by viewModel.message.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    var page by rememberSaveable { mutableStateOf("videos") }
    var selectedFolderKey by rememberSaveable { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var sortMode by rememberSaveable { mutableStateOf("modified") }
    var gridView by rememberSaveable { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<VideoTrackEntity?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var sortMenu by remember { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var logsReturnToSettings by rememberSaveable { mutableStateOf(false) }
    var mediaListOpen by rememberSaveable { mutableStateOf(false) }
    val mainVideoListState = rememberLazyListState()
    val folderVideoListState = rememberLazyListState()
    val folderRootListState = rememberLazyListState()
    val mainVideoGridState = rememberLazyGridState()
    val folderVideoGridState = rememberLazyGridState()

    var playerReturnPage by rememberSaveable { mutableStateOf("videos") }
    var playerReturnFolderKey by rememberSaveable { mutableStateOf<String?>(null) }
    var playerReturnGridView by rememberSaveable { mutableStateOf(false) }

    fun savePlayerOrigin() {
        playerReturnPage = page
        playerReturnFolderKey = selectedFolderKey
        playerReturnGridView = gridView
    }

    fun closePlayerAndRestoreOrigin() {
        viewModel.onPlayerScreenClosed()
        page = playerReturnPage
        selectedFolderKey = playerReturnFolderKey
        gridView = playerReturnGridView
    }

    var pendingActions by remember { mutableStateOf<List<VideoTrackEntity>?>(null) }
    var pendingSdItems by remember { mutableStateOf<List<VideoTrackEntity>>(emptyList()) }

    val sdLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && pendingSdItems.isNotEmpty()) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            viewModel.copyToTree(pendingSdItems, uri)
        }
        pendingSdItems = emptyList()
    }

    LaunchedEffect(openPlayerRequest) {
        if (openPlayerRequest) {
            if (page != "player") {
                savePlayerOrigin()
                page = "player"
            }
            viewModel.consumeOpenPlayerRequest()
        }
    }

    LaunchedEffect(message) {
        if (!message.isNullOrBlank()) {
            snackbar.showSnackbar(message!!)
            viewModel.clearMessage()
        }
    }

    val lastVideo = remember(videos, lastUri) { videos.firstOrNull { it.uri == lastUri } }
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
    }

    BackHandler(enabled = mediaListOpen || page == "player" || page == "logs" || selectedFolderKey != null) {
        when {
            mediaListOpen -> mediaListOpen = false
            page == "player" -> closePlayerAndRestoreOrigin()
            page == "logs" -> {
                page = "videos"
                if (logsReturnToSettings) {
                    logsReturnToSettings = false
                    settingsOpen = true
                }
            }
            selectedFolderKey != null -> selectedFolderKey = null
        }
    }

    Scaffold(
        containerColor = PageBg,
        topBar = {
            if (page != "player" && page != "logs") {
                Column(
                    Modifier.fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color(0xFF1A1230), PageBg)))
                        .statusBarsPadding()
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(43.dp).clip(RoundedCornerShape(15.dp))
                                .background(Brush.linearGradient(listOf(Accent, AccentPink))),
                            contentAlignment = Alignment.Center
                        ) { Icon(Icons.Default.PlayCircleFilled, null, tint = Color(0xFF170E2A), modifier = Modifier.size(28.dp)) }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text("نغم فيديو", color = SoftText, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                            Text("مشغّل الفيديو المستقل", color = MutedText, fontSize = 10.sp)
                        }
                        IconButton(onClick = { viewModel.scanLibrary(force = true) }, enabled = !busy) {
                            Icon(Icons.Default.Refresh, "تحديث المكتبة", tint = Accent)
                        }
                        IconButton(onClick = { settingsOpen = true }) {
                            Icon(Icons.Default.Tune, "إعدادات الفيديو", tint = SoftText)
                        }
                    }
                    if (page == "videos" || page == "folders") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = search,
                                onValueChange = { search = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = { Text("ابحث عن فيديو أو مجلد", fontSize = 12.sp) },
                                leadingIcon = { Icon(Icons.Default.Search, null, tint = MutedText) },
                                trailingIcon = { if (search.isNotEmpty()) IconButton(onClick = { search = "" }) { Icon(Icons.Default.Close, null) } },
                                shape = RoundedCornerShape(15.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Accent,
                                    unfocusedBorderColor = Color(0xFF3A3153),
                                    focusedTextColor = SoftText,
                                    unfocusedTextColor = SoftText,
                                    cursorColor = Accent
                                )
                            )
                            if (page == "videos") {
                                Box {
                                    IconButton(onClick = { sortMenu = true }) { Icon(Icons.Default.Sort, "ترتيب الفيديوهات", tint = Accent) }
                                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                        listOf(
                                            "modified" to "آخر تعديل",
                                            "added" to "الأحدث إضافة",
                                            "oldest" to "الأقدم إضافة",
                                            "name_asc" to "الاسم تصاعدياً",
                                            "name_desc" to "الاسم تنازلياً",
                                            "longest" to "الأطول مدة",
                                            "shortest" to "الأقصر مدة",
                                            "largest" to "الأكبر حجماً"
                                        ).forEach { (key, label) ->
                                            DropdownMenuItem(text = { Text(label) }, onClick = { sortMode = key; sortMenu = false })
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (page == "videos" || page == "folders") {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                onClick = { page = "videos"; selectedFolderKey = null },
                                modifier = Modifier.weight(1f),
                                color = if (page == "videos") CardRaised else Color.Transparent,
                                shape = RoundedCornerShape(11.dp)
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.VideoLibrary, null, tint = Accent, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("كل الفيديوهات", color = SoftText, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                            Surface(
                                onClick = { page = "folders"; selectedFolderKey = null },
                                modifier = Modifier.weight(1f),
                                color = if (page == "folders") CardRaised else Color.Transparent,
                                shape = RoundedCornerShape(11.dp)
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.FolderOpen, null, tint = Accent, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("المجلدات", color = SoftText, fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                    AnimatedVisibility(visible = busy) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = AccentPink, trackColor = Color.Transparent)
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (page != "player" && page != "logs") {
                NavigationBar(containerColor = Color(0xFF100D1E), contentColor = SoftText) {
                    NavigationBarItem(
                        selected = false, onClick = {
                            if (lastVideo != null) {
                                savePlayerOrigin()
                                viewModel.playVideo(lastVideo)
                                page = "player"
                            } else {
                                page = "videos"
                            }
                        },
                        icon = { Icon(Icons.Default.History, null) }, label = { Text("تابع المشاهدة", fontSize = 9.sp) },
                        enabled = lastVideo != null,
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = Accent, selectedTextColor = Accent, indicatorColor = CardRaised, disabledIconColor = MutedText.copy(alpha = .35f), disabledTextColor = MutedText.copy(alpha = .35f))
                    )
                    NavigationBarItem(
                        selected = page == "videos", onClick = { page = "videos"; selectedFolderKey = null },
                        icon = { Icon(Icons.Default.VideoLibrary, null) }, label = { Text("الفيديوهات", fontSize = 9.sp) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = Accent, selectedTextColor = Accent, indicatorColor = CardRaised)
                    )
                    NavigationBarItem(
                        selected = page == "folders", onClick = { page = "folders"; selectedFolderKey = null },
                        icon = { Icon(Icons.Default.FolderOpen, null) }, label = { Text("المجلدات", fontSize = 9.sp) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = Accent, selectedTextColor = Accent, indicatorColor = CardRaised)
                    )
                    NavigationBarItem(
                        selected = page == "trash", onClick = { page = "trash"; selectedFolderKey = null },
                        icon = { Icon(Icons.Default.DeleteSweep, null) }, label = { Text("السلة", fontSize = 9.sp) },
                        colors = NavigationBarItemDefaults.colors(selectedIconColor = Accent, selectedTextColor = Accent, indicatorColor = CardRaised)
                    )
                    NavigationBarItem(
                        selected = false,
                        onClick = {
                            val host = context.findActivity()
                            val musicIntent = Intent(
                                context,
                                com.naghambest.hd.MainActivity::class.java
                            ).addFlags(
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            )
                            if (host != null) {
                                host.startActivity(musicIntent)
                                host.finish()
                            } else {
                                musicIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(musicIntent)
                            }
                        },
                        icon = { Icon(Icons.Default.MusicNote, null) },
                        label = { Text("الموسيقى", fontSize = 9.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Accent,
                            selectedTextColor = Accent,
                            indicatorColor = CardRaised
                        )
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).background(PageBg)) {
            when (page) {
                "player" -> VideoPlayerScreen(
                    viewModel = viewModel,
                    onBack = { closePlayerAndRestoreOrigin() },
                    onSettings = { settingsOpen = true },
                    playlistOpen = mediaListOpen,
                    onOpenPlaylist = { mediaListOpen = true }
                )
                "logs" -> ErrorLogsScreen(onBack = {
                    page = "videos"
                    if (logsReturnToSettings) {
                        logsReturnToSettings = false
                        settingsOpen = true
                    }
                })
                "trash" -> TrashScreen(trash, onRestore = viewModel::restore)
                "folders" -> {
                    if (selectedFolder != null) {
                        Column(Modifier.fillMaxSize()) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { selectedFolderKey = null }) { Icon(Icons.Default.ArrowForward, "رجوع", tint = Accent) }
                                Column(Modifier.weight(1f)) {
                                    Text(selectedFolder.title, color = SoftText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                    Text("${selectedFolder.items.size} ملف · ${selectedFolder.episodeCount} حلقة معروفة", color = MutedText, fontSize = 10.sp)
                                }
                                IconButton(onClick = { pendingActions = selectedFolder.items }) { Icon(Icons.Default.MoreVert, "خيارات المجلد", tint = Accent) }
                            }
                            VideoList(
                                list = selectedFolder.items.filter { query.isBlank() || it.title.lowercase(Locale.ROOT).contains(query) },
                                state = folderVideoListState,
                                onOpen = {
                                    savePlayerOrigin()
                                    viewModel.playVideo(it, selectedFolder.items)
                                    page = "player"
                                },
                                onActions = { pendingActions = listOf(it) },
                                gridView = gridView,
                                gridState = folderVideoGridState
                            )
                        }
                    } else {
                        val shownFolders = folders.filter { query.isBlank() || it.title.lowercase(Locale.ROOT).contains(query) }
                        if (shownFolders.isEmpty()) EmptyState("لا توجد مجلدات فيديو", "عند العثور على فيديوهات الهاتف ستظهر هنا المجلدات والسلاسل والحلقات.")
                        else LazyColumn(
                            state = folderRootListState,
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            items(shownFolders, key = { it.key }) { folder ->
                                FolderCard(folder, onClick = { selectedFolderKey = folder.key }, onLongPress = { pendingActions = folder.items })
                            }
                        }
                    }
                }
                "videos" -> {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("مكتبتك", color = SoftText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.weight(1f))
                            Text("${filteredVideos.size} فيديو", color = MutedText, fontSize = 11.sp)
                            IconButton(onClick = { gridView = !gridView }) {
                                Icon(if (gridView) Icons.Default.ViewList else Icons.Default.GridView, if (gridView) "عرض القائمة" else "عرض شبكي", tint = Accent)
                            }
                        }
                        if (filteredVideos.isEmpty()) EmptyState(
                            if (videos.isEmpty()) "مكتبة الفيديو فارغة" else "لا توجد نتائج",
                            if (videos.isEmpty()) "امنح التطبيق إذن الوصول إلى الفيديوهات، ثم اضغط تحديث المكتبة لإعادة الفحص." else "جرّب كلمة بحث أخرى."
                        ) else VideoList(
                            list = filteredVideos,
                            state = mainVideoListState,
                            onOpen = {
                                savePlayerOrigin()
                                viewModel.playVideo(it, filteredVideos)
                                page = "player"
                            },
                            onActions = { pendingActions = listOf(it) },
                            gridView = gridView,
                            gridState = mainVideoGridState
                        )
                    }
                }
                else -> EmptyState("مكتبة الفيديو", "")
            }
        }
    }

    if (settingsOpen) VideoSettingsSheet(
        viewModel = viewModel,
        onClose = { settingsOpen = false },
        onLogs = {
            logsReturnToSettings = true
            settingsOpen = false
            if (page == "player") viewModel.onPlayerScreenClosed()
            page = "logs"
        }
    )
    if (mediaListOpen) {
        VideoPlaylistSheet(
            videos = videos,
            currentUri = currentVideo?.uri,
            onDismiss = { mediaListOpen = false },
            onSelect = { selected -> viewModel.playVideo(selected, videos) },
            onActions = { selected -> pendingActions = listOf(selected); mediaListOpen = false }
        )
    }
    pendingActions?.let { selected ->
        VideoActionsSheet(
            count = selected.size,
            onClose = { pendingActions = null },
            onShare = { viewModel.share(selected); pendingActions = null },
            onCopyPhone = { viewModel.copyToPhone(selected); pendingActions = null },
            onCopySd = { pendingSdItems = selected; pendingActions = null; sdLauncher.launch(null) },
            onTrash = { viewModel.moveToTrash(selected); pendingActions = null },
            onFavorite = { selected.singleOrNull()?.let(viewModel::toggleFavorite); pendingActions = null },
            onRename = { selected.singleOrNull()?.let { renameTarget = it; renameDraft = it.title }; pendingActions = null }
        )
    }
    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("تعديل اسم الفيديو", color = Accent) },
            text = { OutlinedTextField(value = renameDraft, onValueChange = { renameDraft = it }, singleLine = true, label = { Text("الاسم الجديد") }) },
            confirmButton = { TextButton(onClick = { val value = renameDraft.trim(); if (value.isNotBlank()) viewModel.renameVideo(target, value); renameTarget = null }) { Text("حفظ", color = Accent) } },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("إلغاء", color = MutedText) } }
        )
    }
}

@Composable
private fun VideoList(
    list: List<VideoTrackEntity>,
    state: LazyListState,
    onOpen: (VideoTrackEntity) -> Unit,
    onActions: (VideoTrackEntity) -> Unit,
    gridView: Boolean = false,
    gridState: LazyGridState
) {
    val diagnosticContext = LocalContext.current
    LaunchedEffect(state, list, gridView, gridState) {
        var previousIndex = state.firstVisibleItemIndex
        snapshotFlow { if (gridView) gridState.firstVisibleItemIndex else state.firstVisibleItemIndex }.collect { index ->
            if (index != previousIndex) {
                previousIndex = index
                val item = list.getOrNull(index)
                com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(diagnosticContext, item?.let { "تمرير الفيديو إلى ${it.title}" } ?: "تمرير قائمة الفيديو")
            }
        }
    }
    if (gridView) {
        Box(Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(1),
                modifier = Modifier.fillMaxSize().padding(end = 14.dp),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 5.dp, bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                gridItems(list, key = { it.uri }) { item ->
                    VideoGridCard(item, onClick = { com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(diagnosticContext, "اختيار فيديو: ${item.title}"); onOpen(item) }, onActions = { onActions(item) })
                }
            }
            VideoGridFastScroller(gridState, list.size, Modifier.align(Alignment.CenterEnd))
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize().padding(end = 14.dp),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 5.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            items(list, key = { it.uri }) { item -> VideoFileCard(item, onClick = { com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(diagnosticContext, "اختيار فيديو: ${item.title}"); onOpen(item) }, onActions = { onActions(item) }) }
        }
        VideoFastScroller(state, list.size, Modifier.align(Alignment.CenterEnd))
    }
}

@Composable
private fun VideoFastScroller(state: LazyListState, itemCount: Int, modifier: Modifier = Modifier) {
    if (itemCount < 2) return
    var requestedIndex by remember(state, itemCount) {
        mutableIntStateOf(-1)
    }
    LaunchedEffect(requestedIndex, itemCount) {
        if (requestedIndex in 0 until itemCount) {
            state.scrollToItem(requestedIndex)
        }
    }
    val progress by remember(state, itemCount) {
        derivedStateOf {
            val visible = state.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
            val lastStart = (itemCount - visible).coerceAtLeast(1)
            (state.firstVisibleItemIndex.toFloat() / lastStart.toFloat()).coerceIn(0f, 1f)
        }
    }
    val visibleFraction by remember(state, itemCount) {
        derivedStateOf {
            (state.layoutInfo.visibleItemsInfo.size.toFloat() / itemCount.toFloat()).coerceIn(0.08f, 0.40f)
        }
    }
    BoxWithConstraints(modifier.fillMaxHeight().width(18.dp)) {
        val minimumThumb = minOf(28.dp, maxHeight)
        val thumbHeight = (maxHeight * visibleFraction).coerceIn(minimumThumb, maxHeight)
        Box(Modifier.fillMaxSize().pointerInput(state, itemCount) {
            detectVerticalDragGestures(onVerticalDrag = { change, _ ->
                change.consume()
                val fraction = (change.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                requestedIndex = ((itemCount - 1) * fraction)
                    .toInt().coerceIn(0, itemCount - 1)
            })
        })
        Box(Modifier.align(Alignment.Center).fillMaxHeight().width(2.dp).clip(CircleShape).background(Color(0x665C5474)))
        Box(Modifier.align(Alignment.TopCenter).offset(y = (maxHeight - thumbHeight) * progress)
            .width(5.dp).height(thumbHeight).clip(CircleShape).background(AccentPink))
    }
}

@Composable
private fun VideoGridFastScroller(
    state: androidx.compose.foundation.lazy.grid.LazyGridState,
    itemCount: Int,
    modifier: Modifier = Modifier
) {
    if (itemCount < 2) return
    var dragFraction by remember(state, itemCount) { mutableFloatStateOf(0f) }
    var dragging by remember(state, itemCount) { mutableStateOf(false) }
    var requestedIndex by remember(state, itemCount) { mutableIntStateOf(-1) }
    val progress by remember(state, itemCount) {
        derivedStateOf {
            val visible = state.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
            val lastStart = (itemCount - visible).coerceAtLeast(1)
            (state.firstVisibleItemIndex.toFloat() / lastStart.toFloat()).coerceIn(0f, 1f)
        }
    }
    val visibleFraction by remember(state, itemCount) {
        derivedStateOf {
            (state.layoutInfo.visibleItemsInfo.size.toFloat() / itemCount.toFloat()).coerceIn(0.08f, 0.40f)
        }
    }
    LaunchedEffect(requestedIndex, itemCount) {
        if (requestedIndex in 0 until itemCount) state.scrollToItem(requestedIndex)
    }
    BoxWithConstraints(modifier.fillMaxHeight().width(18.dp)) {
        val thumbHeight = (maxHeight * visibleFraction).coerceIn(minOf(28.dp, maxHeight), maxHeight)
        Box(Modifier.fillMaxSize().pointerInput(state, itemCount) {
            detectVerticalDragGestures(
                onDragStart = { point ->
                    dragging = true
                    dragFraction = (point.y / size.height.toFloat()).coerceIn(0f, 1f)
                    requestedIndex = ((itemCount - 1) * dragFraction).toInt().coerceIn(0, itemCount - 1)
                },
                onVerticalDrag = { change, dragAmount ->
                    change.consume()
                    dragFraction = (dragFraction + dragAmount / size.height.toFloat()).coerceIn(0f, 1f)
                    requestedIndex = ((itemCount - 1) * dragFraction).toInt().coerceIn(0, itemCount - 1)
                },
                onDragEnd = { dragging = false },
                onDragCancel = { dragging = false }
            )
        })
        Box(Modifier.align(Alignment.Center).fillMaxHeight().width(2.dp).clip(CircleShape).background(Color(0x665C5474)))
        val thumbProgress = if (dragging) dragFraction else progress
        Box(Modifier.align(Alignment.TopCenter).offset(y = (maxHeight - thumbHeight) * thumbProgress)
            .width(5.dp).height(thumbHeight).clip(CircleShape).background(AccentPink))
    }
}

@Composable
private fun VideoGridCard(item: VideoTrackEntity, onClick: () -> Unit, onActions: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardBg)
        .border(1.dp, Color(0xFF30264B), RoundedCornerShape(16.dp)).combinedClickable(onClick = onClick, onLongClick = onActions).padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box {
            VideoThumbnail(item.uri, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)))
            IconButton(onClick = onActions, modifier = Modifier.align(Alignment.TopEnd).size(32.dp).background(Color(0xAA100D1D), CircleShape)) {
                Icon(Icons.Default.MoreVert, "خيارات الفيديو", tint = Accent)
            }
        }
        Text(item.title, color = SoftText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("${formatTime(item.durationMs)} · ${formatDate(item.dateModifiedSec)}", color = MutedText, fontSize = 8.sp, maxLines = 1)
    }
}

@Composable
private fun VideoFileCard(item: VideoTrackEntity, onClick: () -> Unit, onActions: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Brush.horizontalGradient(listOf(CardBg, Color(0xFF19152E))))
            .border(1.dp, Color(0xFF30264B), RoundedCornerShape(18.dp))
            .combinedClickable(onClick = onClick, onLongClick = onActions)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        VideoThumbnail(item.uri, Modifier.width(112.dp).height(69.dp))
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, color = SoftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${formatTime(item.durationMs)}  •  ${formatSize(item.sizeBytes)}", color = MutedText, fontSize = 9.sp)
            Text(formatDate(item.dateModifiedSec), color = Color(0xFF9B85C8), fontSize = 9.sp)
            if (item.lastPositionMs > 1_000L) {
                Text("متابعة من ${formatTime(item.lastPositionMs)}", color = AccentPink, fontSize = 9.sp, fontWeight = FontWeight.Medium)
                val fraction = if (item.durationMs > 0) (item.lastPositionMs.toFloat() / item.durationMs).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Color(0xFF37304A))) {
                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(CircleShape).background(Brush.horizontalGradient(listOf(Accent, AccentPink))))
                }
            }
        }
        IconButton(onClick = onActions, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.MoreVert, "خيارات الفيديو", tint = Accent, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun FolderCard(folder: VideoGrouping.Folder, onClick: () -> Unit, onLongPress: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(CardBg)
            .border(1.dp, Color(0xFF30264B), RoundedCornerShape(17.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress).padding(13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(56.dp).clip(RoundedCornerShape(15.dp)).background(Brush.linearGradient(listOf(Color(0xFF5B438D), Color(0xFF211A3C)))), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.FolderSpecial, null, tint = Color(0xFFE0D1FF), modifier = Modifier.size(29.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(folder.title, color = SoftText, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${folder.items.size} ملف · ${folder.episodeCount} حلقة", color = MutedText, fontSize = 10.sp)
            Text("آخر تعديل ${formatDate(folder.latestModifiedSec)}", color = Color(0xFF9B85C8), fontSize = 9.sp)
        }
        Icon(Icons.Default.ChevronLeft, null, tint = Accent)
    }
}

@Composable
private fun VideoThumbnail(uriText: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = videoThumbCache.get(uriText), key1 = uriText) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                videoThumbCache.get(uriText) ?: runCatching {
                    val uri = Uri.parse(uriText)
                    val image = if (Build.VERSION.SDK_INT >= 29) {
                        context.contentResolver.loadThumbnail(uri, Size(240, 144), null)
                    } else {
                        val retriever = android.media.MediaMetadataRetriever()
                        try { retriever.setDataSource(context, uri); retriever.getFrameAtTime(1_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC) }
                        finally { runCatching { retriever.release() } }
                    }
                    image?.let { videoThumbCache.put(uriText, it) }
                    image
                }.getOrNull()
            }
        }
    }
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(CardRaised), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap!!.asImageBitmap(), null, modifier = Modifier.fillMaxSize())
        else Icon(Icons.Default.PlayCircleOutline, null, tint = Accent, modifier = Modifier.size(30.dp))
        Box(Modifier.align(Alignment.BottomEnd).padding(4.dp).clip(RoundedCornerShape(5.dp)).background(Color(0xAA080611)).padding(horizontal = 5.dp, vertical = 2.dp)) {
            Icon(Icons.Default.PlayArrow, null, tint = SoftText, modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun TrashScreen(items: List<VideoTrackEntity>, onRestore: (VideoTrackEntity) -> Unit) {
    if (items.isEmpty()) EmptyState("سلة الفيديو فارغة", "الفيديوهات التي تنقلها إلى السلة ستبقى هنا ويمكن استعادتها.")
    else LazyColumn(
                            state = folderRootListState,
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
        items(items, key = { it.uri }) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardBg).padding(9.dp), verticalAlignment = Alignment.CenterVertically) {
                VideoThumbnail(it.uri, Modifier.width(86.dp).height(56.dp))
                Spacer(Modifier.width(9.dp))
                Column(Modifier.weight(1f)) {
                    Text(it.title, color = SoftText, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${formatTime(it.durationMs)} · ${formatSize(it.sizeBytes)}", color = MutedText, fontSize = 9.sp)
                }
                TextButton(onClick = { onRestore(it) }) { Text("استعادة", color = Accent, fontSize = 11.sp) }
            }
        }
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String) {
    Column(Modifier.fillMaxSize().padding(30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(92.dp).clip(RoundedCornerShape(28.dp)).background(Brush.linearGradient(listOf(Color(0xFF46336C), Color(0xFF1A142A)))), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.MovieFilter, null, tint = Accent, modifier = Modifier.size(47.dp))
        }
        Spacer(Modifier.height(17.dp))
        Text(title, color = SoftText, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (subtitle.isNotBlank()) {
            Spacer(Modifier.height(7.dp))
            Text(subtitle, color = MutedText, fontSize = 11.sp, textAlign = TextAlign.Center, lineHeight = 17.sp)
        }
    }
}

@Composable
private fun VideoActionsSheet(
    count: Int,
    onClose: () -> Unit,
    onShare: () -> Unit,
    onCopyPhone: () -> Unit,
    onCopySd: () -> Unit,
    onTrash: () -> Unit,
    onFavorite: () -> Unit,
    onRename: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onClose, containerColor = CardBg, contentColor = SoftText) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("إجراءات الفيديو", color = Accent, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text("العناصر المحددة: $count", color = MutedText, fontSize = 10.sp)
            ActionRow(Icons.Default.Share, "مشاركة", "إرسال الفيديو عبر التطبيقات", onShare)
            if (count == 1) {
                ActionRow(Icons.Default.Edit, "تعديل الاسم", "تغيير اسم ملف الفيديو", onRename)
                ActionRow(Icons.Default.Favorite, "إضافة أو إزالة من المفضلة", "حفظ حالة المفضلة داخل قاعدة البيانات", onFavorite)
            } else {
                ActionRow(Icons.Default.SaveAlt, "نسخ إلى الهاتف", "حفظ نسخة في مجلد الفيديو", onCopyPhone)
                ActionRow(Icons.Default.SdStorage, "نسخ إلى بطاقة الذاكرة", "اختيار مجلد الوجهة", onCopySd)
            }
            ActionRow(Icons.Default.DeleteOutline, "حذف إلى سلة الفيديو", "يمكن استعادته لاحقاً", onTrash, danger = true)
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun ActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit, danger: Boolean = false) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(CardRaised).combinedClickable(onClick = onClick).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (danger) Warning else Accent, modifier = Modifier.size(23.dp))
        Spacer(Modifier.width(11.dp))
        Column {
            Text(title, color = if (danger) Warning else SoftText, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            Text(subtitle, color = MutedText, fontSize = 9.sp)
        }
    }
}

@Composable
private fun VideoSettingsSheet(viewModel: VideoViewModel, onClose: () -> Unit, onLogs: () -> Unit) {
    val speed by viewModel.speed.collectAsState()
    val pitch by viewModel.pitch.collectAsState()
    val skip by viewModel.skipSeconds.collectAsState()
    val volume by viewModel.volume.collectAsState()
    val audioOnly by viewModel.audioOnly.collectAsState()
    val repeat by viewModel.repeat.collectAsState()
    val sleepEnd by viewModel.sleepEndAt.collectAsState()
    val controlsTimeoutSeconds by viewModel.controlsTimeoutSeconds.collectAsState()
    var sleepNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sleepEnd) {
        while (sleepEnd > System.currentTimeMillis()) {
            sleepNow = System.currentTimeMillis()
            delay(1_000L)
        }
        sleepNow = System.currentTimeMillis()
    }
    var skipText by remember(skip) { mutableStateOf(skip.toString()) }
    var sleepText by remember { mutableStateOf("30") }

    val settingsScrollState = rememberScrollState()

    ModalBottomSheet(onDismissRequest = onClose, containerColor = CardBg, contentColor = SoftText,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = { BottomSheetDefaults.DragHandle(color = Accent) }) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 720.dp)
                .clipToBounds()
                .verticalScroll(settingsScrollState)
                .padding(horizontal = 16.dp).padding(bottom = 30.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            Text("إعدادات الفيديو", color = Accent, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
            var speedDraft by remember(speed) { mutableFloatStateOf(speed) }
            SettingGroup("سرعة التشغيل", Icons.Default.Speed) {
                Text("${String.format(Locale.US, "%.2f", speedDraft)}×", color = Accent, fontSize = 13.sp)
                Slider(value = speedDraft, onValueChange = { speedDraft = it }, onValueChangeFinished = { viewModel.setSpeed(speedDraft) }, valueRange = 0.5f..4f,
                    colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Color(0xFF423858)))
                OutlinedButton(onClick = viewModel::resetSpeed, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Accent)) {
                    Text("إعادة السرعة إلى الافتراضي (1.0×)", fontSize = 10.sp)
                }
                Text("تغيير سرعة الفيديو مع إمكانية ضبط طبقة الصوت بشكل مستقل.", color = MutedText, fontSize = 10.sp)
            }
            var pitchDraft by remember(pitch) { mutableFloatStateOf(pitch.toFloat()) }
            SettingGroup("طبقة الصوت", Icons.Default.Equalizer) {
                Text("${pitchDraft.toInt()} نصف درجة", color = Accent, fontSize = 12.sp)
                Slider(value = pitchDraft, onValueChange = { pitchDraft = it }, onValueChangeFinished = { viewModel.setPitch(pitchDraft.toInt()) }, valueRange = -6f..6f, steps = 11,
                    colors = SliderDefaults.colors(thumbColor = AccentPink, activeTrackColor = AccentPink, inactiveTrackColor = Color(0xFF423858)))
                OutlinedButton(onClick = viewModel::resetPitch, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentPink)) {
                    Text("إعادة طبقة الصوت إلى الطبيعي (0)", fontSize = 10.sp)
                }
                Text("الطبقة مستقلة عن إعداد سرعة التشغيل.", color = MutedText, fontSize = 10.sp)
            }
            SettingGroup("مدة التقديم والرجوع", Icons.Default.FastForward) {
                OutlinedTextField(value = skipText, onValueChange = { skipText = it.filter(Char::isDigit).take(3) },
                    label = { Text("الثواني") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Accent, unfocusedBorderColor = Color(0xFF51436F), focusedTextColor = SoftText, unfocusedTextColor = SoftText))
                Button(onClick = { viewModel.setSkipSeconds(skipText.toIntOrNull()?.coerceIn(1, 600) ?: skip) }, colors = ButtonDefaults.buttonColors(containerColor = CardRaised, contentColor = Accent)) { Text("حفظ مدة التقديم والرجوع") }
            }
            var volumeDraft by remember(volume) { mutableFloatStateOf(volume) }
            SettingGroup("مستوى الصوت", Icons.Default.VolumeUp) {
                Text("${(volumeDraft * 100).toInt()}%", color = Accent, fontSize = 12.sp)
                Slider(value = volumeDraft, onValueChange = { volumeDraft = it }, onValueChangeFinished = { viewModel.setVolume(volumeDraft) }, valueRange = 0f..1f,
                    colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = Color(0xFF423858)))
            }
            SettingGroup("مدة ظهور أدوات التحكم", Icons.Default.Timer) {
                Text("اختر مدة بقاء الأزرار بعد لمس الشاشة.", color = MutedText, fontSize = 10.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf(30, 60, 120).forEach { seconds ->
                        OutlinedButton(
                            onClick = { viewModel.setControlsTimeoutSeconds(seconds) },
                            modifier = Modifier.weight(1f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, if (controlsTimeoutSeconds == seconds) Accent else Color(0xFF51436F)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = if (controlsTimeoutSeconds == seconds) Accent else SoftText),
                            contentPadding = PaddingValues(horizontal = 5.dp, vertical = 5.dp)
                        ) {
                            Text(when (seconds) { 30 -> "30 ثانية"; 60 -> "دقيقة"; else -> "دقيقتان" }, fontSize = 9.sp, maxLines = 1)
                        }
                    }
                }
            }
            SettingGroup("وضع السماعات", Icons.Default.Headphones) {
                SettingSwitch("تشغيل الصوت في الخلفية", "إيقاف الصورة مع استمرار صوت الفيديو عند مغادرة الشاشة.", audioOnly, viewModel::setAudioOnly)
            }
            SettingGroup("تكرار الفيديو", Icons.Default.Repeat) {
                SettingSwitch("تكرار المقطع الحالي", "إعادة الفيديو تلقائياً عند نهايته.", repeat, viewModel::setRepeat)
            }
            SettingGroup("مؤقت النوم", Icons.Default.Bedtime) {
                OutlinedTextField(value = sleepText, onValueChange = { sleepText = it.filter(Char::isDigit).take(4) },
                    label = { Text("المدة بالدقائق") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Accent, unfocusedBorderColor = Color(0xFF51436F), focusedTextColor = SoftText, unfocusedTextColor = SoftText))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.setSleepTimer(sleepText.toIntOrNull()?.coerceIn(1, 1_440) ?: 30) }, colors = ButtonDefaults.buttonColors(containerColor = CardRaised, contentColor = Accent)) { Text("تشغيل المؤقت") }
                    OutlinedButton(onClick = viewModel::cancelSleepTimer, colors = ButtonDefaults.outlinedButtonColors(contentColor = MutedText)) { Text("إلغاء") }
                }
                Text(if (sleepEnd > sleepNow) "مؤقت النوم مفعل · المتبقي ${formatTime((sleepEnd - sleepNow).coerceAtLeast(0L))}" else "المؤقت غير نشط", color = MutedText, fontSize = 10.sp)
                Text("يُخفّض الصوت تدريجياً في الثواني الخمس الأخيرة ثم يوقف التشغيل.", color = MutedText, fontSize = 9.sp)
            }
            SettingGroup("المظهر والألوان", Icons.Default.Palette) {
                Text("اختر اللون الذي يطبق فوراً على قوائم ومشغلات الموسيقى والفيديو.", color = MutedText, fontSize = 10.sp)
                NaghamThemePicker()
            }
            SettingGroup("صيانة المكتبة", Icons.Default.SettingsSuggest) {
                Text("مطابقة بصمة محتوى الفيديو SHA‑256؛ لا يتم حذف الأصل، بل تنقل النسخ المتطابقة إلى السلة.", color = MutedText, fontSize = 10.sp)
                OutlinedButton(onClick = viewModel::removeDuplicates, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = Accent)) {
                    Icon(Icons.Default.FindReplace, null); Spacer(Modifier.width(6.dp)); Text("فحص الفيديوهات المكررة")
                }
            }
            SettingGroup("التشخيص وسجل الأخطاء", Icons.Default.BugReport) {
                Text("يُسجل التطبيق أخطاء التشغيل والفهرسة والأعطال المفاجئة محلياً.", color = MutedText, fontSize = 10.sp)
                OutlinedButton(onClick = onLogs, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = Accent)) {
                    Icon(Icons.Default.ReceiptLong, null); Spacer(Modifier.width(6.dp)); Text("فتح سجل الأخطاء")
                }
            }
        }
    }
}

@Composable
private fun SettingGroup(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardRaised)
        .border(1.dp, Color(0xFF3A3152), RoundedCornerShape(16.dp)).padding(13.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .clickable { expanded = !expanded }.padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = Accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(title, color = Accent, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                if (expanded) "طي المجموعة" else "فتح المجموعة", tint = Accent, modifier = Modifier.size(22.dp))
        }
        if (expanded) content()
    }
}

@Composable
private fun VideoPlaylistSheet(
    videos: List<VideoTrackEntity>,
    currentUri: String?,
    onDismiss: () -> Unit,
    onSelect: (VideoTrackEntity) -> Unit,
    onActions: (VideoTrackEntity) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = CardBg,
        contentColor = SoftText,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = { BottomSheetDefaults.DragHandle(color = Accent) }
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 15.dp).padding(bottom = 22.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("قائمة الفيديوهات", color = Accent, fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("إغلاق القائمة", color = SoftText, fontSize = 10.sp) }
            }
            Text("${videos.size} مقطع · اختر للتشغيل دون مغادرة المشغل", color = MutedText, fontSize = 10.sp,
                modifier = Modifier.padding(top = 3.dp, bottom = 10.dp))
            if (videos.isEmpty()) {
                Text("لا توجد فيديوهات في المكتبة.", color = MutedText, modifier = Modifier.padding(vertical = 22.dp))
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
                    contentPadding = PaddingValues(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    items(videos, key = { it.uri }) { video ->
                        val active = video.uri == currentUri
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                                .background(if (active) CardRaised else Color(0xFF171329))
                                .border(1.dp, if (active) Accent else Color(0xFF30264B), RoundedCornerShape(13.dp))
                                .clickable { onSelect(video) }.padding(11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(if (active) Icons.Default.Equalizer else Icons.Default.PlayCircleOutline, null,
                                tint = if (active) AccentPink else Accent, modifier = Modifier.size(23.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(video.title, color = SoftText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(formatTime(video.durationMs), color = MutedText, fontSize = 9.sp)
                            }
                            if (active) Text("قيد التشغيل", color = AccentPink, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            IconButton(onClick = { onActions(video) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.MoreVert, "خيارات الملف", tint = Accent)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = SoftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = MutedText, fontSize = 9.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = AccentPink))
    }
}

@Composable
private fun ErrorLogsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val logScope = rememberCoroutineScope()
    var log by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf(emptyList<String>()) }
    var enabled by remember { mutableStateOf(CrashLogger.enabled(context)) }
    LaunchedEffect(context) {
        val loaded = withContext(Dispatchers.IO) { CrashLogger.read(context) }
        log = loaded
        entries = videoDiagnosticEntries(loaded)
    }
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowForward, "رجوع", tint = Accent) }
            Text("سجل الأخطاء", color = SoftText, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { val cb = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager; cb.setPrimaryClip(android.content.ClipData.newPlainText("Video logs", entries.joinToString("\n\n---\n\n"))) }) { Icon(Icons.Default.ContentCopy, "نسخ جميع السجلات", tint = Accent) }
            IconButton(onClick = {
                logScope.launch(Dispatchers.IO) {
                    val loaded = CrashLogger.read(context)
                    withContext(Dispatchers.Main) {
                        log = loaded
                        entries = videoDiagnosticEntries(loaded)
                    }
                }
            }) { Icon(Icons.Default.Refresh, "تحديث", tint = Accent) }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CardBg).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("التسجيل التلقائي", color = SoftText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text("يشمل الأعطال وأخطاء مشغل الفيديو", color = MutedText, fontSize = 9.sp)
            }
            Switch(checked = enabled, onCheckedChange = { enabled = it; CrashLogger.setEnabled(context, it) })
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, entries.joinToString("\n\n---\n\n")) }
                context.startActivity(Intent.createChooser(send, "مشاركة سجل الأخطاء"))
            }, modifier = Modifier.weight(1f), colors = ButtonDefaults.outlinedButtonColors(contentColor = Accent)) { Icon(Icons.Default.Share, null); Text("مشاركة") }
            OutlinedButton(onClick = {
                logScope.launch(Dispatchers.IO) {
                    CrashLogger.clear(context)
                    withContext(Dispatchers.Main) { log = ""; entries = emptyList() }
                }
            }, modifier = Modifier.weight(1f), colors = ButtonDefaults.outlinedButtonColors(contentColor = Warning)) { Icon(Icons.Default.DeleteOutline, null); Text("مسح السجل") }
        }
        Spacer(Modifier.height(9.dp))
        Text("آخر السجل المحفوظ محلياً", color = MutedText, fontSize = 10.sp)
        if (entries.isEmpty()) { Text("لا توجد أخطاء محفوظة.", color = SoftText) } else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(entries) { entry ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0xFF0C0A16)).padding(10.dp)) {
                    Text(entry.lineSequence().firstOrNull().orEmpty(), color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Text(entry, color = SoftText, fontSize = 9.sp, lineHeight = 13.sp, maxLines = 100, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        IconButton(onClick = { val cb = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager; cb.setPrimaryClip(android.content.ClipData.newPlainText("Video log", entry)) }) { Icon(Icons.Default.ContentCopy, "نسخ السجل", tint = Accent) }
                        IconButton(onClick = {
                            logScope.launch(Dispatchers.IO) {
                                val removed = CrashLogger.deleteLogEntry(context, entry)
                                withContext(Dispatchers.Main) {
                                    if (removed) entries = entries.filterNot { it == entry }
                                }
                            }
                        }) { Icon(Icons.Default.DeleteOutline, "حذف السجل", tint = Warning) }
                    }
                }
            }
        }
    }
}

private fun videoDiagnosticEntries(raw: String): List<String> {
    val result = mutableListOf<String>()
    val current = StringBuilder()
    raw.lineSequence().forEach { line ->
        if (line.startsWith("[") && line.contains("] [")) {
            if (current.isNotEmpty()) result.add(current.toString().trim())
            current.setLength(0)
        }
        if (current.isNotEmpty()) current.append('\n')
        current.append(line)
    }
    if (current.isNotEmpty()) result.add(current.toString().trim())
    return result.filter { it.isNotBlank() }
}

@Composable
private fun VideoPlayerScreen(
    viewModel: VideoViewModel,
    onBack: () -> Unit,
    onSettings: () -> Unit,
    playlistOpen: Boolean,
    onOpenPlaylist: () -> Unit
) {
    val controller by viewModel.controller.collectAsState()
    val item by viewModel.currentVideo.collectAsState()
    val position by viewModel.position.collectAsState()
    val duration by viewModel.duration.collectAsState()
    val playing by viewModel.isPlaying.collectAsState()
    val repeat by viewModel.repeat.collectAsState()
    val audioOnly by viewModel.audioOnly.collectAsState()
    val skip by viewModel.skipSeconds.collectAsState()
    val message by viewModel.message.collectAsState()
    val context = LocalContext.current
    val activity: Activity? = remember(context) { context.findActivity() }
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    var locked by rememberSaveable { mutableStateOf(false) }
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var controlsInteraction by remember { mutableIntStateOf(0) }
    val controlsTimeoutSeconds by viewModel.controlsTimeoutSeconds.collectAsState()
    var seekInProgress by remember { mutableStateOf(false) }
    var slider by remember { mutableFloatStateOf(position.toFloat()) }
    var rotation by rememberSaveable { mutableIntStateOf(0) }
    var resizeMode by rememberSaveable { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var resizeMenuOpen by remember { mutableStateOf(false) }
    var gestureInfo by remember { mutableStateOf<String?>(null) }
    var gestureActive by remember { mutableStateOf(false) }
    var gestureProgress by remember { mutableFloatStateOf(0f) }
    val speed by viewModel.speed.collectAsState()
    val latestSpeed = rememberUpdatedState(speed)
    LaunchedEffect(position, seekInProgress) { if (!seekInProgress) slider = position.toFloat() }
    LaunchedEffect(controlsVisible, locked, controlsInteraction, controlsTimeoutSeconds) {
        if (controlsVisible && !locked) {
            delay(controlsTimeoutSeconds * 1_000L)
            controlsVisible = false
        }
    }
    LaunchedEffect(message) {
        if (!message.isNullOrBlank()) { delay(5_500L); viewModel.clearMessage() }
    }
    LaunchedEffect(gestureInfo, gestureActive) {
        if (gestureInfo != null && !gestureActive) { delay(900L); gestureInfo = null }
    }
    BackHandler(enabled = !playlistOpen) { if (locked) { locked = false; controlsVisible = true } else onBack() }

    DisposableEffect(activity) {
        val oldOrientation = activity?.requestedOrientation
        val oldBrightness = activity?.window?.attributes?.screenBrightness
        val window = activity?.window
        val insetsController = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        insetsController?.systemBarsBehavior =
            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            insetsController?.show(WindowInsetsCompat.Type.systemBars())
            if (oldOrientation != null) activity?.requestedOrientation = oldOrientation
            if (oldBrightness != null) activity?.window?.let { w -> val attrs = w.attributes; attrs.screenBrightness = oldBrightness; w.attributes = attrs }
        }
    }

    LaunchedEffect(activity, controlsVisible) {
        val window = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (controlsVisible) {
            controller.systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            controller.show(WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.navigationBars())
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
                modifier = Modifier.fillMaxSize().alpha(if (audioOnly) 0f else 1f),
                factory = { ctx -> android.view.LayoutInflater.from(ctx).inflate(com.naghambest.hd.R.layout.nagham_video_player_view, null, false) as PlayerView },
                update = { view -> if (view.player !== controller) view.player = controller; view.keepScreenOn = true; view.resizeMode = resizeMode },
                onRelease = { view -> view.keepScreenOn = false; view.post { runCatching { view.player = null } } }
        ) // NAGHAM_PLAYER_VIEW_ALWAYS_MOUNTED
        if (gestureInfo != null) {
            Column(Modifier.align(Alignment.Center).width(156.dp)
                .clip(RoundedCornerShape(14.dp)).background(Color(0xDD171326))
                .border(1.dp, Accent.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(gestureInfo!!, color = SoftText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color(0xFF453B5C))) {
                    Box(Modifier.fillMaxWidth(gestureProgress.coerceIn(0f, 1f)).fillMaxHeight()
                        .clip(CircleShape).background(Brush.horizontalGradient(listOf(Accent, AccentPink))))
                }
            }
        }
        if (audioOnly) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Icon(Icons.Default.Headphones, null, tint = Accent, modifier = Modifier.size(60.dp))
                Text("وضع الاستماع الصوتي", color = Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("الصورة متوقفة والصوت مستمر", color = MutedText, fontSize = 11.sp)
            }
        }

        Box(Modifier.fillMaxSize()

            .pointerInput(locked, skip) {
                detectTapGestures(
                    onTap = {
                        if (!locked) {
                            controlsVisible = !controlsVisible
                            if (controlsVisible) controlsInteraction++
                        }
                    },
                    onDoubleTap = { offset ->
                        if (!locked) {
                            if (offset.x < size.width * 0.5f) {
                                viewModel.seekBy(-skip)
                            } else {
                                viewModel.seekBy(skip)
                            }
                            controlsVisible = true
                            controlsInteraction++
                        }
                    }
                )
            }
            .pointerInput(locked, activity) {
                if (!locked) {
                    var mode = "none"
                    var initialVolumeLevel = 0
                    var maxVolumeLevel = 1
                    var totalVolumeDrag = 0f
                    var brightness = activity?.window?.attributes?.screenBrightness
                        ?.takeIf { it >= 0f } ?: 0.5f
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            mode = if (offset.x < size.width * 0.5f) "volume" else "brightness"
                            gestureActive = true
                            if (mode == "volume") {
                                initialVolumeLevel = viewModel.getDeviceMusicVolume()
                                maxVolumeLevel = viewModel.getDeviceMusicVolumeMax()
                                totalVolumeDrag = 0f

                                gestureProgress =
                                    initialVolumeLevel.toFloat() / maxVolumeLevel.toFloat()

                                val percent =
                                    (initialVolumeLevel * 100 / maxVolumeLevel)

                                gestureInfo = "صوت الهاتف $percent%"
                            } else {
                                gestureProgress = brightness
                                gestureInfo = "السطوع ${(brightness * 100).toInt()}%"
                            }
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            when (mode) {
                                "volume" -> {
                                    totalVolumeDrag += dragAmount

                                    val levelChange = (
                                        totalVolumeDrag /
                                            size.height.toFloat() *
                                            maxVolumeLevel
                                    ).toInt()

                                    val requestedLevel = (
                                        initialVolumeLevel - levelChange
                                    ).coerceIn(0, maxVolumeLevel)

                                    // استخدم القيمة التي طبقها Android فعلياً.
                                    val actualLevel =
                                        viewModel.setDeviceMusicVolume(requestedLevel)

                                    gestureProgress =
                                        actualLevel.toFloat() / maxVolumeLevel.toFloat()

                                    val actualPercent =
                                        actualLevel * 100 / maxVolumeLevel

                                    gestureInfo = "صوت الهاتف $actualPercent%"
                                }
                                "brightness" -> {
                                    brightness = (brightness - dragAmount / size.height.toFloat()).coerceIn(0.03f, 1f)
                                    activity?.window?.let { window ->
                                        val attrs = window.attributes
                                        attrs.screenBrightness = brightness
                                        window.attributes = attrs
                                    }
                                    gestureProgress = brightness
                                    gestureInfo = "السطوع ${(brightness * 100).toInt()}%"
                                }
                            }
                        },
                        onDragEnd = { gestureActive = false; gestureInfo = null },
                        onDragCancel = { gestureActive = false; gestureInfo = null }
                    )
                }
            }
            .pointerInput(locked) {
                if (!locked) {
                    var originalSpeed = latestSpeed.value
                    var activeSpeed = latestSpeed.value
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            originalSpeed = latestSpeed.value
                            activeSpeed = originalSpeed.coerceAtLeast(2f)
                            viewModel.setSpeed(activeSpeed)
                            gestureActive = true
                            gestureProgress = ((activeSpeed - 0.5f) / 3.5f).coerceIn(0f, 1f)
                            gestureInfo = "سرعة مؤقتة ×${String.format(Locale.US, "%.2f", activeSpeed)}"
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            activeSpeed = (activeSpeed + dragAmount.x / size.width.toFloat() * 2.5f).coerceIn(0.5f, 4f)
                            viewModel.setSpeed(activeSpeed)
                            gestureProgress = ((activeSpeed - 0.5f) / 3.5f).coerceIn(0f, 1f)
                            gestureInfo = "السرعة ×${String.format(Locale.US, "%.2f", activeSpeed)}"
                        },
                        onDragEnd = {
                            viewModel.setSpeed(originalSpeed)
                            gestureActive = false
                            gestureInfo = null
                        },
                        onDragCancel = {
                            viewModel.setSpeed(originalSpeed)
                            gestureActive = false
                            gestureInfo = null
                        }
                    )
                }
            })

        if (locked) {
            Box(Modifier.align(Alignment.CenterEnd).width(34.dp).height(150.dp)
                .clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)).background(Color(0xBB151126))
                .pointerInput(Unit) {
                    var distance = 0f
                    detectVerticalDragGestures(onDragStart = { distance = 0f },
                        onVerticalDrag = { change, amount -> change.consume(); distance += amount },
                        onDragEnd = { if (kotlin.math.abs(distance) > 55.dp.toPx()) { locked = false; controlsVisible = true } })
                }, contentAlignment = Alignment.Center) {
                Text("اسحب\nللفتح", color = Accent, textAlign = TextAlign.Center, fontSize = 9.sp)
            }
            Text("الشاشة مقفلة · النقر المزدوج للتقديم أو الرجوع", color = Accent, fontSize = 9.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 17.dp).clip(RoundedCornerShape(9.dp))
                    .background(Color(0xAA151126)).padding(horizontal = 12.dp, vertical = 7.dp))
        } else if (controlsVisible) {
            Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xCC080611), Color.Transparent, Color.Transparent, Color(0xDD080611))))) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 0.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.size(if (isLandscape) 40.dp else 44.dp)) {
                        Icon(Icons.Default.ArrowForward, "رجوع", tint = SoftText, modifier = Modifier.size(if (isLandscape) 27.dp else 30.dp))
                    }
                    IconButton(onClick = viewModel::toggleRepeat, modifier = Modifier.size(if (isLandscape) 40.dp else 44.dp)) {
                        Icon(if (repeat) Icons.Default.RepeatOne else Icons.Default.Repeat, "تكرار المقطع", tint = if (repeat) AccentPink else SoftText, modifier = Modifier.size(if (isLandscape) 27.dp else 30.dp))
                    }
                    IconButton(onClick = { viewModel.setAudioOnly(!audioOnly) }, modifier = Modifier.size(if (isLandscape) 40.dp else 44.dp)) {
                        Icon(if (audioOnly) Icons.Default.Headphones else Icons.Default.Headset, "تشغيل الصوت فقط", tint = if (audioOnly) AccentPink else SoftText, modifier = Modifier.size(if (isLandscape) 27.dp else 30.dp))
                    }
                    Box {
                        IconButton(onClick = { resizeMenuOpen = true }, modifier = Modifier.size(if (isLandscape) 40.dp else 44.dp)) {
                            Icon(Icons.Default.AspectRatio, "نمط حجم الفيديو", tint = Accent, modifier = Modifier.size(if (isLandscape) 27.dp else 30.dp))
                        }
                        DropdownMenu(expanded = resizeMenuOpen, onDismissRequest = { resizeMenuOpen = false }) {
                            DropdownMenuItem(text = { Text("ملاءمة الفيديو") }, onClick = { resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT; resizeMenuOpen = false })
                            DropdownMenuItem(text = { Text("ملء الشاشة مع القص") }, onClick = { resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM; resizeMenuOpen = false })
                            DropdownMenuItem(text = { Text("تمديد لملء الإطار") }, onClick = { resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL; resizeMenuOpen = false })
                            DropdownMenuItem(text = { Text("تثبيت الارتفاع") }, onClick = { resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIXED_HEIGHT; resizeMenuOpen = false })
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onOpenPlaylist, modifier = Modifier.size(if (isLandscape) 40.dp else 44.dp)) {
                        Icon(Icons.Default.PlaylistPlay, "قائمة الفيديوهات", tint = AccentPink, modifier = Modifier.size(if (isLandscape) 27.dp else 30.dp))
                    }
                    IconButton(onClick = onSettings, modifier = Modifier.size(if (isLandscape) 40.dp else 44.dp)) {
                        Icon(Icons.Default.Tune, "الإعدادات", tint = Accent, modifier = Modifier.size(if (isLandscape) 27.dp else 30.dp))
                    }
                    IconButton(onClick = { locked = true; controlsVisible = false }, modifier = Modifier.size(if (isLandscape) 40.dp else 44.dp)) {
                        Icon(Icons.Default.LockOpen, "قفل الشاشة", tint = AccentPink, modifier = Modifier.size(if (isLandscape) 27.dp else 30.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
            Column(
                Modifier.fillMaxWidth()
                    .navigationBarsPadding()
                    .background(if (isLandscape) Color(0x70090712) else Color(0xC8090712))
                    .padding(horizontal = 0.dp, vertical = if (isLandscape) 5.dp else 10.dp),
                verticalArrangement = Arrangement.spacedBy(if (isLandscape) 0.dp else 6.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(formatTime(position), color = SoftText, fontSize = 10.sp)
                    Slider(
                        value = slider.coerceIn(0f, duration.coerceAtLeast(1L).toFloat()),
                        onValueChange = { seekInProgress = true; slider = it },
                        onValueChangeFinished = { viewModel.seekTo(slider.toLong()); seekInProgress = false },
                        valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                        modifier = Modifier.weight(1f).drawBehind {
                            val y = size.height / 2f
                            val fraction = if (duration > 0L) (slider / duration.toFloat()).coerceIn(0f, 1f) else 0f
                            drawLine(Color(0xFF9981B0), Offset(0f, y), Offset(size.width, y),
                                strokeWidth = 5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                            if (fraction > 0f) {
                                drawLine(Brush.horizontalGradient(listOf(Color(0xFF7D68FF), Accent, AccentPink, Color(0xFFFFB7D6))),
                                    Offset(0f, y), Offset(size.width * fraction, y),
                                    strokeWidth = 5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                            }
                        },
                        colors = SliderDefaults.colors(thumbColor = Color(0xFFFDE5FF), activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent)
                    )
                    Text(formatTime(duration), color = SoftText, fontSize = 10.sp)
                    IconButton(
                        onClick = {
                            rotation = (rotation + 1) % 3
                            activity?.requestedOrientation = when (rotation) {
                                1 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                                2 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }
                        },
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(Icons.Default.ScreenRotation, "تدوير", tint = Accent, modifier = Modifier.size(27.dp))
                    }
                }
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalLayoutDirection provides
                    androidx.compose.ui.unit.LayoutDirection.Ltr
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PlayerControl(if (audioOnly) Icons.Default.Headphones else Icons.Default.Headset, "الصوت فقط") {
                            viewModel.setAudioOnly(!audioOnly)
                        }
                        PlayerControl(Icons.Default.SkipPrevious, "السابق") { viewModel.previousVideo() }
                        PlayerControl(if (playing) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled, if (playing) "إيقاف" else "تشغيل",
                            large = true) { viewModel.togglePlayPause() }
                        PlayerControl(Icons.Default.SkipNext, "التالي") { viewModel.nextVideo() }
                        PlayerControl(Icons.Default.Lock, "قفل") { locked = true; controlsVisible = false }
                    }
                }
            }
        if (!message.isNullOrBlank()) {
            Text(message!!, color = SoftText, fontSize = 10.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 50.dp, start = 18.dp, end = 18.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Color(0xDD77284D)).padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
}
}
}

@Composable
private fun PlayerControl(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean = false,
    large: Boolean = false,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    TextButton(onClick = {
        com.nagham.diagnostics.AppDiagnosticsRecorder.recordUserAction(context, "زر مشغل الفيديو: $label")
        onClick()
    }, contentPadding = PaddingValues(0.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = if (active) AccentPink else SoftText, modifier = Modifier.size(if (large) 46.dp else 30.dp))
            Text(label, color = if (active) AccentPink else MutedText, fontSize = 9.sp)
        }
    }
}

private fun android.content.Context.findActivity(): Activity? {
    var current = this
    while (current is android.content.ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

private fun formatTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1_000L
    val h = seconds / 3_600L
    val m = (seconds % 3_600L) / 60L
    val s = seconds % 60L
    return if (h > 0) String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private val videoDateFormatter = ThreadLocal.withInitial {
    SimpleDateFormat("yyyy/MM/dd", Locale.getDefault())
}

private fun formatDate(seconds: Long): String = if (seconds <= 0L) "تاريخ غير معروف"
    else videoDateFormatter.get().format(Date(seconds * 1_000L))


