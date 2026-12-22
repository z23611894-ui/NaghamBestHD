@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.naghambest.hd.video.ui


import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import com.naghambest.hd.video.VideoViewModel
import com.naghambest.hd.video.data.VideoTrackEntity
import com.naghambest.hd.video.data.VideoGrouping

private val VBg = Color(0xFF05070C)
private val VCard = Color(0xFF0D1320)
private val VCard2 = Color(0xFF141D2C)
private val VGold = Color(0xFFE3C27A)
private val VGold2 = Color(0xFF98783A)
private val VText = Color(0xFFF3F5F8)
private val VMuted = Color(0xFF9BA7B8)
private val VRed = Color(0xFFFF7787)

private val thumbnailCache = object : LruCache<String, Bitmap>(4 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
}

@Composable
fun VideoLibraryApp(viewModel: VideoViewModel, onBackToMusic: () -> Unit) {
    val videos by viewModel.videos.collectAsState()
    val folders by viewModel.folders.collectAsState()
    val trash by viewModel.trash.collectAsState()
    val lastVideoUri by viewModel.lastVideoUri.collectAsState()
    val message by viewModel.message.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableStateOf("files") }
    var selectedFolderKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showTrash by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showPlayer by rememberSaveable { mutableStateOf(false) }
    var pendingActions by remember { mutableStateOf<List<VideoTrackEntity>?>(null) }
    var pendingSdCopy by remember { mutableStateOf<List<VideoTrackEntity>>(emptyList()) }

    val context = LocalContext.current
    val cappedVideoFling = rememberCappedVideoFlingBehavior()
    val sdFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && pendingSdCopy.isNotEmpty()) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            viewModel.copyToTree(pendingSdCopy, uri)
        }
        pendingSdCopy = emptyList()
    }

    LaunchedEffect(message, showPlayer) {
        if (!showPlayer && !message.isNullOrBlank()) {
            snackbar.showSnackbar(message!!)
            viewModel.clearMessage()
        }
    }

    val selectedFolder = folders.firstOrNull { it.key == selectedFolderKey }
    val sortedVideos = videos
    val lastVideo = remember(videos, lastVideoUri) { videos.firstOrNull { it.uri == lastVideoUri } }

    BackHandler(enabled = showPlayer || showTrash || selectedFolderKey != null) {
        when {
            showPlayer -> { viewModel.onPlayerScreenClosed(); showPlayer = false }
            showTrash -> showTrash = false
            else -> selectedFolderKey = null
        }
    }

    if (showPlayer) {
        VideoPlayerScreen(
            viewModel = viewModel,
            onBack = { viewModel.onPlayerScreenClosed(); showPlayer = false },
            onSettings = { showSettings = true }
        )
    } else {
        Box(Modifier.fillMaxSize().background(VBg)) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = if (showTrash) ({ showTrash = false }) else onBackToMusic) {
                        Icon(Icons.Default.ArrowForward, "العودة إلى الموسيقى", tint = VGold)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(if (showTrash) "سلة الفيديو" else "مكتبة الفيديو", color = VGold, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                        Text("${videos.size} فيديو · التعديل الأحدث أولاً", color = VMuted, fontSize = 10.sp)
                    }
                    IconButton(onClick = { showTrash = !showTrash; selectedFolderKey = null }) {
                        Icon(Icons.Default.DeleteSweep, "سلة الفيديو", tint = if (showTrash) VGold else VMuted)
                    }
                    IconButton(onClick = { viewModel.scanLibrary(force = true) }, enabled = !busy) {
                        Icon(Icons.Default.Refresh, "تحديث الفيديوهات", tint = VGold)
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(Icons.Default.Tune, "إعدادات الفيديو", tint = VGold)
                    }
                }

                if (!showTrash && selectedFolderKey == null) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp)
                            .clip(RoundedCornerShape(14.dp)).background(VCard).padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        VideoTab("المجلدات", tab == "folders", Modifier.weight(1f)) { tab = "folders" }
                        VideoTab("الملفات الكاملة", tab == "files", Modifier.weight(1f)) { tab = "files" }
                    }
                }

                when {
                    showTrash -> {
                        if (trash.isEmpty()) EmptyVideoState("سلة الفيديو فارغة", "الفيديوهات التي تحذفها من المكتبة تظهر هنا")
                        else LazyColumn(
                            flingBehavior = cappedVideoFling,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 95.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(trash, key = { it.uri }) { item ->
                                VideoFileRow(item, onClick = {}, onLongPress = { pendingActions = listOf(item); Unit },
                                    trailing = {
                                        TextButton(onClick = { viewModel.restore(item) }) { Text("استعادة", color = VGold, fontSize = 11.sp) }
                                    })
                            }
                        }
                    }
                    selectedFolder != null -> {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { selectedFolderKey = null }) { Icon(Icons.Default.ArrowForward, "رجوع للمجلدات", tint = VGold) }
                            Column(Modifier.weight(1f)) {
                                Text(selectedFolder.title, color = VGold, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text("${selectedFolder.items.size} حلقة أو فيديو", color = VMuted, fontSize = 10.sp)
                            }
                            IconButton(onClick = { pendingActions = selectedFolder.items }) { Icon(Icons.Default.MoreVert, "خيارات المجلد", tint = VGold) }
                        }
                        if (selectedFolder.items.isEmpty()) EmptyVideoState("لا توجد فيديوهات", "")
                        else LazyColumn(
                            flingBehavior = cappedVideoFling,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 98.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(selectedFolder.items, key = { it.uri }) { item ->
                                VideoFileRow(item, onClick = { viewModel.playVideo(item, selectedFolder.items); showPlayer = true }, onLongPress = { pendingActions = listOf(item); Unit })
                            }
                        }
                    }
                    tab == "folders" -> {
                        if (folders.isEmpty()) EmptyVideoState("لم نعثر على فيديوهات", "سيتم عرض فيديوهات الهاتف بعد اكتمال فحص المكتبة")
                        else LazyColumn(
                            flingBehavior = cappedVideoFling,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 7.dp, bottom = 100.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(folders, key = { it.key }) { folder ->
                                VideoFolderRow(folder, onClick = { selectedFolderKey = folder.key }, onLongPress = { pendingActions = folder.items; Unit })
                            }
                        }
                    }
                    else -> {
                        if (videos.isEmpty()) EmptyVideoState("لم نعثر على فيديوهات", "سيتم عرض فيديوهات الهاتف بعد اكتمال فحص المكتبة")
                        else LazyColumn(
                            flingBehavior = cappedVideoFling,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 7.dp, bottom = 100.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(sortedVideos, key = { it.uri }) { item ->
                                VideoFileRow(item, onClick = { viewModel.playVideo(item, sortedVideos); showPlayer = true }, onLongPress = { pendingActions = listOf(item); Unit })
                            }
                        }
                    }
                }

                VideoBottomNavigation(onMusic = onBackToMusic, onVideo = { showTrash = false; selectedFolderKey = null; tab = "files" }, onLastVideo = {
                    if (lastVideo != null) { viewModel.playVideo(lastVideo); showPlayer = true }
                }, hasLastVideo = lastVideo != null)
            }

            SnackbarHost(hostState = snackbar, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 68.dp)) { data ->
                Snackbar(containerColor = VCard2, contentColor = VGold, snackbarData = data)
            }
            if (busy) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter).height(2.dp),
                    color = VGold, trackColor = VBg
                )
            }
        }
    }

    if (showSettings) {
        VideoSettingsSheet(viewModel, onClose = { showSettings = false })
    }

    pendingActions?.let { selected ->
        VideoActionsSheet(
            items = selected,
            onDismiss = { pendingActions = null },
            onShare = { viewModel.shareCurrentOrSelected(selected); pendingActions = null },
            onCopyPhone = { viewModel.copyToInternal(selected); pendingActions = null },
            onCopySd = { pendingSdCopy = selected; pendingActions = null; sdFolderLauncher.launch(null) },
            onDelete = { viewModel.moveToTrash(selected); pendingActions = null }
        )
    }
}

@Composable
private fun VideoTab(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        color = if (selected) VCard2 else Color.Transparent,
        shape = RoundedCornerShape(10.dp),
        border = if (selected) androidx.compose.foundation.BorderStroke(1.dp, VGold2) else null
    ) {
        Text(label, modifier = Modifier.padding(vertical = 10.dp), color = if (selected) VGold else VMuted,
            fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoFolderRow(folder: VideoGrouping.Folder, onClick: () -> Unit, onLongPress: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(VCard)
            .border(0.7.dp, Color(0xFF28364C), RoundedCornerShape(15.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(60.dp).clip(RoundedCornerShape(12.dp)).background(VCard2), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Folder, null, tint = VGold, modifier = Modifier.size(31.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(folder.title, color = VText, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${folder.items.size} ملف · أحدث تعديل ${formatVideoDate(folder.latestModifiedSec)}", color = VMuted, fontSize = 10.sp, maxLines = 1)
            val episodes = folder.items.count { it.episodeNumber >= 0 }
            if (episodes > 0) Text("تم التعرف على $episodes رقم حلقة", color = VGold2, fontSize = 9.sp)
        }
        Icon(Icons.Default.ChevronLeft, null, tint = VGold2)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoFileRow(
    item: VideoTrackEntity,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(VCard)
            .border(0.7.dp, Color(0xFF263248), RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        VideoThumbnail(item.uri)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, color = VText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${formatVideoTime(item.durationMs)} · ${formatVideoSize(item.sizeBytes)}", color = VMuted, fontSize = 9.sp)
            Text("تعديل ${formatVideoDate(item.dateModifiedSec)}", color = VGold2, fontSize = 9.sp)
            if (item.lastPositionMs > 0L) Text("متابعة من ${formatVideoTime(item.lastPositionMs)}", color = VGold, fontSize = 9.sp)
        }
        if (trailing != null) trailing() else IconButton(onClick = onLongPress, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.MoreVert, "خيارات الملف", tint = VGold, modifier = Modifier.size(19.dp))
        }
    }
}

@Composable
private fun VideoThumbnail(uriString: String) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = thumbnailCache.get(uriString), key1 = uriString) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                thumbnailCache.get(uriString) ?: runCatching {
                    val uri = android.net.Uri.parse(uriString)
                    val loaded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        context.contentResolver.loadThumbnail(uri, Size(192, 108), null)
                    } else {
                        val retriever = android.media.MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(context, uri)
                            retriever.getFrameAtTime(1_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        } finally { runCatching { retriever.release() } }
                    }
                    loaded?.let { thumbnailCache.put(uriString, it) }
                    loaded
                }.getOrNull()
            }
        }
    }
    Box(Modifier.size(width = 96.dp, height = 60.dp).clip(RoundedCornerShape(9.dp)).background(VCard2), contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            androidx.compose.foundation.Image(bitmap!!.asImageBitmap(), null, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Default.PlayCircleOutline, null, tint = VGold, modifier = Modifier.size(29.dp))
        }
    }
}

@Composable
private fun VideoBottomNavigation(onMusic: () -> Unit, onVideo: () -> Unit, onLastVideo: () -> Unit, hasLastVideo: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF090E17)).border(0.6.dp, Color(0xFF263248), RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .navigationBarsPadding().padding(horizontal = 13.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically
    ) {
        BottomVideoNavItem("الموسيقى", Icons.Default.MusicNote, false, onMusic)
        BottomVideoNavItem("الفيديو", Icons.Default.VideoLibrary, true, onVideo)
        BottomVideoNavItem("آخر فيديو", Icons.Default.History, false, onLastVideo, enabled = hasLastVideo)
    }
}

@Composable
private fun BottomVideoNavItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, active: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = if (active) VGold else VMuted, modifier = Modifier.size(19.dp))
            Text(label, color = if (active) VGold else VMuted, fontSize = 9.sp)
        }
    }
}

@Composable
private fun EmptyVideoState(title: String, message: String) {
    Column(Modifier.fillMaxWidth().padding(35.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Default.VideoLibrary, null, tint = VGold2, modifier = Modifier.size(58.dp))
        Spacer(Modifier.height(12.dp))
        Text(title, color = VGold, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        if (message.isNotBlank()) Text(message, color = VMuted, fontSize = 11.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun VideoActionsSheet(
    items: List<VideoTrackEntity>, onDismiss: () -> Unit, onShare: () -> Unit,
    onCopyPhone: () -> Unit, onCopySd: () -> Unit, onDelete: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = VCard, contentColor = VText,
        dragHandle = { BottomSheetDefaults.DragHandle(color = VGold2) }) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (items.size == 1) items.first().title else "${items.size} فيديو داخل المجلد", color = VGold, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            VideoActionRow(Icons.Default.ContentCopy, "نسخ إلى ذاكرة الهاتف", "Movies/Nagham", onCopyPhone)
            VideoActionRow(Icons.Default.SdStorage, "نسخ إلى بطاقة الذاكرة SD", "اختر مجلد الوجهة", onCopySd)
            VideoActionRow(Icons.Default.Share, "مشاركة", "مشاركة ${items.size} ملف", onShare)
            VideoActionRow(Icons.Default.DeleteOutline, "نقل إلى سلة الفيديو", "يمكنك الاستعادة لاحقاً", onDelete, danger = true)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit, danger: Boolean = false) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(VCard2).combinedClickable(onClick = onClick).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (danger) VRed else VGold, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (danger) VRed else VText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = VMuted, fontSize = 9.sp)
        }
        Icon(Icons.Default.ChevronLeft, null, tint = VMuted)
    }
}

@Composable
private fun VideoSettingsSheet(viewModel: VideoViewModel, onClose: () -> Unit) {
    val speed by viewModel.speed.collectAsState()
    val pitch by viewModel.pitch.collectAsState()
    val skip by viewModel.skipSeconds.collectAsState()
    val volume by viewModel.volume.collectAsState()
    val audioOnly by viewModel.audioOnly.collectAsState()
    val repeat by viewModel.repeat.collectAsState()
    val sleepEnd by viewModel.sleepEndAt.collectAsState()
    var skipText by remember(skip) { mutableStateOf(skip.toString()) }
    var sleepText by remember { mutableStateOf("30") }
    ModalBottomSheet(onDismissRequest = onClose, containerColor = VCard, contentColor = VText,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = { BottomSheetDefaults.DragHandle(color = VGold2) }) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 680.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 30.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp)
        ) {
            Text("إعدادات الفيديو", color = VGold, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.align(Alignment.CenterHorizontally))
            var speedDraft by remember(speed) { mutableFloatStateOf(speed) }
            VideoSettingGroup("سرعة التشغيل", Icons.Default.Speed) {
                Text("${String.format(Locale.US, "%.2f", speedDraft)}×", color = VGold, fontSize = 13.sp)
                Slider(value = speedDraft, onValueChange = { speedDraft = it }, onValueChangeFinished = { viewModel.setSpeed(speedDraft) }, valueRange = 0.5f..2f,
                    colors = SliderDefaults.colors(thumbColor = VGold, activeTrackColor = VGold, inactiveTrackColor = VCard2))
                Text("تغيير السرعة دون ربطه بإعداد طبقة الصوت.", color = VMuted, fontSize = 10.sp)
            }
            var pitchDraft by remember(pitch) { mutableFloatStateOf(pitch.toFloat()) }
            VideoSettingGroup("طبقة الصوت للفيديو", Icons.Default.Equalizer) {
                Text("${pitchDraft.toInt()} نصف درجة", color = VGold, fontSize = 13.sp)
                Slider(value = pitchDraft, onValueChange = { pitchDraft = it }, onValueChangeFinished = { viewModel.setPitch(pitchDraft.toInt()) }, valueRange = -6f..6f, steps = 11,
                    colors = SliderDefaults.colors(thumbColor = VGold, activeTrackColor = VGold, inactiveTrackColor = VCard2))
                Text("تغيير طبقة صوت الفيديو بشكل مستقل عن سرعة التشغيل.", color = VMuted, fontSize = 10.sp)
            }
            VideoSettingGroup("مدة التقديم والرجوع", Icons.Default.FastForward) {
                OutlinedTextField(value = skipText, onValueChange = { skipText = it.filter(Char::isDigit).take(3) },
                    label = { Text("الثواني لكل نقرتين") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = VGold, unfocusedBorderColor = VGold2, focusedTextColor = VText, unfocusedTextColor = VText))
                Button(onClick = { viewModel.setSkipSeconds(skipText.toIntOrNull()?.coerceIn(1, 600) ?: skip) },
                    colors = ButtonDefaults.buttonColors(containerColor = VCard2, contentColor = VGold)) { Text("حفظ مدة التقديم والرجوع") }
            }
            var volumeDraft by remember(volume) { mutableFloatStateOf(volume) }
            VideoSettingGroup("مستوى الصوت", Icons.Default.VolumeUp) {
                Text("${(volumeDraft * 100).toInt()}%", color = VGold, fontSize = 12.sp)
                Slider(value = volumeDraft, onValueChange = { volumeDraft = it }, onValueChangeFinished = { viewModel.setVolume(volumeDraft) }, valueRange = 0f..1f,
                    colors = SliderDefaults.colors(thumbColor = VGold, activeTrackColor = VGold, inactiveTrackColor = VCard2))
            }
            VideoSettingGroup("تشغيل الصوت في الخلفية", Icons.Default.Headphones) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("وضع السماعات", color = VText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text("إيقاف عرض الصورة مع استمرار صوت الفيديو عند إطفاء الشاشة أو مغادرة التطبيق.", color = VMuted, fontSize = 10.sp)
                    }
                    Switch(checked = audioOnly, onCheckedChange = viewModel::setAudioOnly,
                        colors = SwitchDefaults.colors(checkedThumbColor = VGold, checkedTrackColor = VGold2))
                }
            }
            VideoSettingGroup("تكرار الفيديو", Icons.Default.Repeat) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("تكرار المقطع الحالي تلقائياً", color = VText, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Switch(checked = repeat, onCheckedChange = { viewModel.toggleRepeat() },
                        colors = SwitchDefaults.colors(checkedThumbColor = VGold, checkedTrackColor = VGold2))
                }
            }
            VideoSettingGroup("مؤقت النوم", Icons.Default.Bedtime) {
                OutlinedTextField(value = sleepText, onValueChange = { sleepText = it.filter(Char::isDigit).take(4) },
                    label = { Text("المدة بالدقائق") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = VGold, unfocusedBorderColor = VGold2, focusedTextColor = VText, unfocusedTextColor = VText))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.setSleepTimer(sleepText.toIntOrNull()?.coerceIn(1, 1_440) ?: 30) }, colors = ButtonDefaults.buttonColors(containerColor = VCard2, contentColor = VGold)) { Text("تشغيل المؤقت") }
                    OutlinedButton(onClick = viewModel::cancelSleepTimer, colors = ButtonDefaults.outlinedButtonColors(contentColor = VMuted)) { Text("إلغاء") }
                }
                Text(if (sleepEnd > System.currentTimeMillis()) "المؤقت نشط حتى ${java.text.SimpleDateFormat("HH:mm", Locale.getDefault()).format(java.util.Date(sleepEnd))}" else "المؤقت غير نشط", color = VMuted, fontSize = 10.sp)
            }
            VideoSettingGroup("صيانة مكتبة الفيديو", Icons.Default.SettingsSuggest) {
                Text("يفحص التطابق الكامل لبصمة محتوى الفيديو فقط، ولا يحذف ملفات متشابهة في الاسم أو رقم الحلقة.", color = VMuted, fontSize = 10.sp)
                OutlinedButton(onClick = viewModel::removeDuplicates, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = VGold), border = androidx.compose.foundation.BorderStroke(1.dp, VGold2)) {
                    Icon(Icons.Default.FindReplace, null); Spacer(Modifier.width(6.dp)); Text("فحص النسخ المطابقة تماماً")
                }
                Text("فحص المكررات عملية يدوية قد تستغرق وقتاً مع الفيديوهات الكبيرة، وتعمل في الخلفية.", color = VMuted, fontSize = 9.sp)
            }
        }
    }
}

@Composable
private fun VideoSettingGroup(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(VCard2).border(0.7.dp, Color(0xFF354258), RoundedCornerShape(14.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = VGold, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text(title, color = VGold, fontWeight = FontWeight.Bold, fontSize = 12.sp)
        }
        content()
    }
}

@OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun rememberCappedVideoFlingBehavior(): FlingBehavior {
    val platformFling = ScrollableDefaults.flingBehavior()
    return remember(platformFling) {
        object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                val limitedVelocity = initialVelocity.coerceIn(-2_400f, 2_400f)
                return with(platformFling) { performFling(limitedVelocity) }
            }
        }
    }
}

@Composable
private fun VideoPlayerScreen(viewModel: VideoViewModel, onBack: () -> Unit, onSettings: () -> Unit) {
    val controller by viewModel.controller.collectAsState()
    val item by viewModel.currentVideo.collectAsState()
    val position by viewModel.position.collectAsState()
    val duration by viewModel.duration.collectAsState()
    val playing by viewModel.isPlaying.collectAsState()
    val repeat by viewModel.repeat.collectAsState()
    val audioOnly by viewModel.audioOnly.collectAsState()
    val skip by viewModel.skipSeconds.collectAsState()
    val playerMessage by viewModel.message.collectAsState()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var locked by rememberSaveable { mutableStateOf(false) }
    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var landscape by rememberSaveable { mutableIntStateOf(0) }
    var seeking by remember { mutableStateOf(false) }
    var sliderValue by remember { mutableFloatStateOf(position.toFloat()) }
    LaunchedEffect(position, seeking) { if (!seeking) sliderValue = position.toFloat() }
    LaunchedEffect(controlsVisible, locked) {
        if (controlsVisible && !locked) { delay(4_500L); controlsVisible = false }
    }
    LaunchedEffect(playerMessage) {
        if (!playerMessage.isNullOrBlank()) {
            delay(6_000L)
            viewModel.clearMessage()
        }
    }
    BackHandler { if (locked) locked = false else onBack() }

    DisposableEffect(activity) {
        val oldOrientation = activity?.requestedOrientation
        val decor = activity?.window?.decorView
        val oldUi = decor?.systemUiVisibility ?: 0
        if (decor != null) decor.systemUiVisibility = (
            android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
            android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        )
        onDispose {
            decor?.systemUiVisibility = oldUi
            if (oldOrientation != null) activity?.requestedOrientation = oldOrientation
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!audioOnly) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx -> PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    keepScreenOn = true
                    player = controller
                } },
                update = { view -> if (view.player !== controller) view.player = controller }
            )
        } else {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Icon(Icons.Default.Headphones, null, tint = VGold, modifier = Modifier.size(62.dp))
                Text("وضع الاستماع الصوتي", color = VGold, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("الصورة متوقفة والصوت مستمر في الخلفية", color = VMuted, fontSize = 11.sp)
            }
        }

        // Double-tap seeking remains available while locked. Single taps do nothing when locked.
        Box(Modifier.fillMaxSize().pointerInput(locked, skip) {
            detectTapGestures(
                onTap = { if (!locked) controlsVisible = !controlsVisible },
                onDoubleTap = { offset ->
                    if (offset.x < size.width * 0.45f) viewModel.seekBy(-skip)
                    else if (offset.x > size.width * 0.55f) viewModel.seekBy(skip)
                    if (!locked) controlsVisible = true
                }
            )
        })

        if (locked) {
            Box(
                Modifier.align(Alignment.CenterEnd).width(31.dp).height(148.dp)
                    .clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp))
                    .background(Color(0xAA111827))
                    .pointerInput(Unit) {
                        var distance = 0f
                        detectVerticalDragGestures(
                            onDragStart = { distance = 0f },
                            onVerticalDrag = { change, amount -> change.consume(); distance += amount },
                            onDragEnd = { if (kotlin.math.abs(distance) > 65.dp.toPx()) { locked = false; controlsVisible = true } }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("اسحب\nللفتح", color = VGold, fontSize = 9.sp, textAlign = TextAlign.Center, lineHeight = 13.sp)
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 18.dp), contentAlignment = Alignment.Center) {
                Text("مقفل · النقر المزدوج للتقديم أو الرجوع · اسحب المقبض لفتح التحكم", color = VGold, fontSize = 10.sp,
                    modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(Color(0xAA111827)).padding(horizontal = 12.dp, vertical = 7.dp))
            }
        } else if (controlsVisible) {
            Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x9903070D), Color.Transparent, Color.Transparent, Color(0xCC03070D))))) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "عودة", tint = VText) }
                    Column(Modifier.weight(1f)) {
                        Text(item?.title ?: "مشغل الفيديو", color = VText, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("نغم الأفضل · فيديو", color = VMuted, fontSize = 9.sp)
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Tune, "إعدادات الفيديو", tint = VGold) }
                    IconButton(onClick = { locked = true; controlsVisible = false }) { Icon(Icons.Default.LockOpen, "قفل الشاشة", tint = VGold) }
                }
                Spacer(Modifier.weight(1f))
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatVideoTime(position), color = VText, fontSize = 10.sp)
                        Text(formatVideoTime(duration), color = VText, fontSize = 10.sp)
                    }
                    Slider(
                        value = sliderValue.coerceIn(0f, (duration.coerceAtLeast(1L)).toFloat()),
                        onValueChange = { seeking = true; sliderValue = it },
                        onValueChangeFinished = { viewModel.seekTo(sliderValue.toLong()); seeking = false },
                        valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                        modifier = Modifier.fillMaxWidth().drawBehind {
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
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                        PlayerControl(Icons.Default.SkipPrevious, "السابق", modifier = Modifier.weight(0.9f)) { viewModel.previousVideo() }
                        PlayerControl(Icons.Default.Replay10, "رجوع", modifier = Modifier.weight(0.9f)) { viewModel.seekBy(-skip) }
                        PlayerControl(if (playing) Icons.Default.PauseCircleFilled else Icons.Default.PlayCircleFilled, if (playing) "إيقاف" else "تشغيل", large = true, modifier = Modifier.weight(1.15f)) { viewModel.togglePlayPause() }
                        PlayerControl(Icons.Default.Forward10, "تقديم", modifier = Modifier.weight(0.9f)) { viewModel.seekBy(skip) }
                        PlayerControl(Icons.Default.SkipNext, "التالي", modifier = Modifier.weight(0.9f)) { viewModel.nextVideo() }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        PlayerControl(if (repeat) Icons.Default.RepeatOne else Icons.Default.Repeat, "تكرار", active = repeat, modifier = Modifier.weight(1f)) { viewModel.toggleRepeat() }
                        PlayerControl(Icons.Default.ScreenRotation, "تدوير", modifier = Modifier.weight(1f)) {
                            landscape = (landscape + 1) % 3
                            activity?.requestedOrientation = when (landscape) {
                                1 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                                2 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }
                        }
                        PlayerControl(if (audioOnly) Icons.Default.Headphones else Icons.Default.Headset, "السماعات", active = audioOnly, modifier = Modifier.weight(1f)) { viewModel.setAudioOnly(!audioOnly) }
                        PlayerControl(Icons.Default.Lock, "قفل", modifier = Modifier.weight(1f)) { locked = true; controlsVisible = false }
                    }
                }
            }
        }
        if (!playerMessage.isNullOrBlank()) {
            Text(
                playerMessage!!,
                color = VText,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 58.dp, start = 18.dp, end = 18.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Color(0xDD7F1D1D)).padding(horizontal = 14.dp, vertical = 9.dp)
            )
        }
    }
}

@Composable
private fun PlayerControl(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean = false, large: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = modifier, contentPadding = PaddingValues(horizontal = 1.dp, vertical = 2.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = if (active) VGold else VText, modifier = Modifier.size(if (large) 34.dp else 22.dp))
            Text(label, color = if (active) VGold else VMuted, fontSize = 8.sp)
        }
    }
}

private fun formatVideoTime(ms: Long): String {
    val seconds = (ms.coerceAtLeast(0L) / 1_000L)
    val hours = seconds / 3_600L
    val minutes = (seconds % 3_600L) / 60L
    val remainder = seconds % 60L
    return if (hours > 0) String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, remainder)
    else String.format(Locale.US, "%02d:%02d", minutes, remainder)
}

private fun formatVideoSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatVideoDate(seconds: Long): String = if (seconds <= 0L) "غير معروف" else
    java.text.SimpleDateFormat("yyyy/MM/dd", Locale.getDefault()).format(java.util.Date(seconds * 1_000L))

private fun android.content.Context.findActivity(): Activity? {
    var context = this
    while (context is android.content.ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return context as? Activity
}
