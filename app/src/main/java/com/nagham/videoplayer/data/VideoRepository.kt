package com.nagham.videoplayer.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.nagham.videoplayer.CrashLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

class VideoRepository(private val context: Context, private val dao: VideoDao) {
    val active = dao.observeActive()
    val trash = dao.observeTrash()

    suspend fun scanDevice(): Int = withContext(Dispatchers.IO) {
        val previous = dao.allOnce().associateBy { it.uri }
        val columns = mutableListOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DATE_MODIFIED
        ).apply {
            if (Build.VERSION.SDK_INT >= 29) add(MediaStore.Video.Media.RELATIVE_PATH)
            else add(MediaStore.Video.Media.DATA)
        }.toTypedArray()
        val batch = ArrayList<VideoTrackEntity>(400)
        var count = 0
        val cursor = context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, columns, null, null,
            "${MediaStore.Video.Media.DATE_MODIFIED} DESC, ${MediaStore.Video.Media._ID} DESC"
        ) ?: throw IOException("تعذرت قراءة مكتبة الفيديو من أندرويد")
        cursor.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val mimeCol = c.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
            val durationCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            val sizeCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val addedCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            val modifiedCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
            val pathCol = if (Build.VERSION.SDK_INT >= 29) c.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
                else c.getColumnIndex(MediaStore.Video.Media.DATA)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id).toString()
                val name = c.getString(nameCol)?.ifBlank { null } ?: "فيديو"
                val old = previous[uri]
                val parsed = parseEpisode(name)
                val path = if (pathCol >= 0) c.getString(pathCol).orEmpty() else ""
                val item = VideoTrackEntity(
                    uri = uri,
                    title = name.substringBeforeLast('.', name).ifBlank { name },
                    mimeType = if (mimeCol >= 0) c.getString(mimeCol).orEmpty().ifBlank { "video/*" } else "video/*",
                    durationMs = c.getLong(durationCol).coerceAtLeast(0L),
                    sizeBytes = c.getLong(sizeCol).coerceAtLeast(0L),
                    dateAddedSec = c.getLong(addedCol).coerceAtLeast(0L),
                    dateModifiedSec = c.getLong(modifiedCol).coerceAtLeast(0L),
                    relativePath = if (Build.VERSION.SDK_INT >= 29) path else path.substringBeforeLast('/', ""),
                    seriesKey = parsed?.let { "series:${normalize(it.first)}" }.orEmpty(),
                    seriesTitle = parsed?.first.orEmpty(),
                    seasonNumber = parsed?.second ?: 0,
                    episodeNumber = parsed?.third ?: -1,
                    lastPositionMs = old?.lastPositionMs ?: 0L,
                    lastPlayedAtMs = old?.lastPlayedAtMs ?: 0L,
                    isTrashed = old?.isTrashed ?: false,
                    trashedAtMs = old?.trashedAtMs ?: 0L,
                    fileExtension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                        .takeIf { it.matches(Regex("[a-z0-9]{2,6}")) }.orEmpty(),
                    isFavorite = old?.isFavorite ?: false
                )
                if (item != old) batch += item
                count++
                if (batch.size >= 400) {
                    dao.upsertAll(batch.toList())
                    batch.clear()
                    kotlinx.coroutines.yield()
                }
            }
        }
        if (batch.isNotEmpty()) dao.upsertAll(batch)
        count
    }

    suspend fun importUris(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        var imported = 0
        uris.forEach { uri ->
            runCatching {
                val old = dao.byUri(uri.toString())
                if (old != null) return@runCatching
                val name = displayName(uri) ?: "video-${System.currentTimeMillis()}"
                val meta = readMetadata(uri)
                val parsed = parseEpisode(name)
                dao.upsert(VideoTrackEntity(
                    uri = uri.toString(),
                    title = name.substringBeforeLast('.', name),
                    mimeType = context.contentResolver.getType(uri) ?: mimeForName(name),
                    durationMs = meta.first,
                    sizeBytes = meta.second,
                    dateAddedSec = System.currentTimeMillis() / 1000,
                    dateModifiedSec = System.currentTimeMillis() / 1000,
                    relativePath = "مضاف يدوياً",
                    seriesKey = parsed?.let { "series:${normalize(it.first)}" }.orEmpty(),
                    seriesTitle = parsed?.first.orEmpty(),
                    seasonNumber = parsed?.second ?: 0,
                    episodeNumber = parsed?.third ?: -1,
                    fileExtension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                ))
                imported++
            }.onFailure { CrashLogger.record(context, "IMPORT_VIDEO", it) }
        }
        imported
    }

    suspend fun setFavorite(uri: String, favorite: Boolean) = withContext(Dispatchers.IO) {
        dao.setFavorite(uri, favorite)
    }

    suspend fun renameVideo(item: VideoTrackEntity, requestedTitle: String) = withContext(Dispatchers.IO) {
        val safeTitle = cleanName(requestedTitle)
        require(safeTitle.isNotBlank()) { "اسم الفيديو فارغ" }
        val displayName = safeTitle + extension(item)
        val uri = Uri.parse(item.uri)
        val changed = runCatching {
            context.contentResolver.update(uri, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            }, null, null)
        }.getOrDefault(0)
        val renamed = changed > 0 || (DocumentFile.fromSingleUri(context, uri)?.renameTo(displayName) == true)
        if (!renamed) throw IOException("لم يسمح مزود الملفات بتعديل اسم الفيديو")
        dao.updateTitle(item.uri, safeTitle)
    }

    suspend fun updatePosition(uri: String, positionMs: Long) = withContext(Dispatchers.IO) {
        dao.updatePosition(uri, positionMs.coerceAtLeast(0L), System.currentTimeMillis())
    }

    suspend fun moveToTrash(items: List<VideoTrackEntity>) = withContext(Dispatchers.IO) {
        items.map { it.uri }.distinct().chunked(400).forEach { dao.moveManyToTrash(it, System.currentTimeMillis()) }
    }

    suspend fun restore(uri: String) = withContext(Dispatchers.IO) { dao.restore(uri) }

    suspend fun copyToPhone(item: VideoTrackEntity): Uri = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 29) {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?: throw IOException("تعذر الوصول إلى مجلد الفيديو")
            val name = uniqueName(item.title, extension(item), dir.list()?.toSet().orEmpty())
            val target = File(dir, name)
            try {
                context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
                    target.outputStream().use { output -> input.copyTo(output, 128 * 1024) }
                } ?: throw IOException("تعذر قراءة الفيديو الأصلي")
                Uri.fromFile(target)
            } catch (e: Exception) { target.delete(); throw e }
        } else {
            val directory = "${Environment.DIRECTORY_MOVIES}/NaghamVideo"
            val name = uniqueMediaStoreName(item.title, extension(item), directory)
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, mimeFor(item))
                put(MediaStore.Video.Media.RELATIVE_PATH, directory)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val destination = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("تعذر إنشاء نسخة في Movies/NaghamVideo")
            try {
                context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
                    context.contentResolver.openOutputStream(destination, "w")?.use { output ->
                        input.copyTo(output, 128 * 1024)
                    } ?: throw IOException("تعذر فتح ملف النسخ")
                } ?: throw IOException("تعذر قراءة الفيديو الأصلي")
                context.contentResolver.update(destination, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                destination
            } catch (e: Exception) { context.contentResolver.delete(destination, null, null); throw e }
        }
    }

    suspend fun copyToTree(item: VideoTrackEntity, treeUri: Uri): Uri = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: throw IOException("مجلد بطاقة الذاكرة غير صالح")
        if (!root.canWrite()) throw IOException("لا توجد صلاحية كتابة في المجلد")
        val name = uniqueTreeName(root, item.title, extension(item))
        val target = root.createFile(mimeFor(item), name) ?: throw IOException("تعذر إنشاء الملف في المجلد")
        try {
            context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
                context.contentResolver.openOutputStream(target.uri, "w")?.use { output -> input.copyTo(output, 128 * 1024) }
                    ?: throw IOException("تعذر فتح ملف الوجهة")
            } ?: throw IOException("تعذر قراءة الفيديو الأصلي")
            target.uri
        } catch (e: Exception) { target.delete(); throw e }
    }

    suspend fun moveExactDuplicatesToTrash(): Int = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        val groups = dao.allOnce().filter { !it.isTrashed && it.sizeBytes > 0L }.groupBy { it.sizeBytes }.values.filter { it.size > 1 }
        val duplicateUris = linkedSetOf<String>()
        var processed = 0
        groups.forEach { group ->
            val seen = hashSetOf<String>()
            group.forEach { item ->
                job.ensureActive()
                val hash = sha256(item.uri, job)
                if (hash != null && !seen.add(hash)) duplicateUris += item.uri
                processed++
                if (processed % 2 == 0) kotlinx.coroutines.yield()
            }
        }
        duplicateUris.toList().chunked(400).forEach { dao.moveManyToTrash(it, System.currentTimeMillis()) }
        duplicateUris.size
    }

    private fun sha256(uriText: String, job: kotlin.coroutines.CoroutineContext): String? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = context.contentResolver.openInputStream(Uri.parse(uriText)) ?: return null
            input.use {
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    job.ensureActive()
                    val count = it.read(buffer)
                    if (count < 0) break
                    if (count > 0) digest.update(buffer, 0, count)
                }
            }
            digest.digest().joinToString("") { b -> "%02x".format(Locale.US, b) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
          catch (e: Exception) { CrashLogger.record(context, "DUPLICATE_HASH", e); null }
    }

    private fun readMetadata(uri: Uri): Pair<Long, Long> {
        var duration = 0L
        val size = context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0).coerceAtLeast(0L) else 0L
        } ?: 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) { CrashLogger.record(context, "VIDEO_METADATA", e) }
        finally { runCatching { retriever.release() } }
        return duration to size
    }

    private fun displayName(uri: Uri): String? = context.contentResolver.query(
        uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
    )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }

    private fun uniqueMediaStoreName(title: String, ext: String, directory: String): String {
        val names = hashSetOf<String>()
        context.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Video.Media.DISPLAY_NAME), "${MediaStore.Video.Media.RELATIVE_PATH} = ?",
            arrayOf("$directory/"), null)?.use { c -> while (c.moveToNext()) c.getString(0)?.let(names::add) }
        return uniqueName(title, ext, names)
    }

    private fun uniqueTreeName(root: DocumentFile, title: String, ext: String): String {
        val first = cleanName(title) + ext
        if (root.findFile(first) == null) return first
        var n = 2
        while (n < 100_000) { val candidate = "${cleanName(title)} ($n)$ext"; if (root.findFile(candidate) == null) return candidate; n++ }
        throw IOException("تعذر إنشاء اسم فريد")
    }

    private fun uniqueName(title: String, ext: String, existing: Set<String>): String {
        val normalized = existing.mapTo(hashSetOf()) { it.lowercase(Locale.ROOT) }
        val base = cleanName(title)
        if ((base + ext).lowercase(Locale.ROOT) !in normalized) return base + ext
        var n = 2
        while (n < 100_000) { val candidate = "$base ($n)$ext"; if (candidate.lowercase(Locale.ROOT) !in normalized) return candidate; n++ }
        throw IOException("تعذر إنشاء اسم فريد")
    }

    private fun cleanName(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(120).ifBlank { "Nagham video" }
    private fun extension(v: VideoTrackEntity): String = v.fileExtension.takeIf { it.matches(Regex("[a-zA-Z0-9]{2,6}")) }?.let { ".$it" }
        ?: when (v.mimeType.lowercase(Locale.ROOT)) { "video/webm" -> ".webm"; "video/x-matroska" -> ".mkv"; "video/quicktime" -> ".mov"; "video/3gpp" -> ".3gp"; else -> ".mp4" }
    private fun mimeFor(v: VideoTrackEntity): String = v.mimeType.takeIf { it.startsWith("video/") && it != "video/*" }
        ?: when (extension(v)) { ".webm" -> "video/webm"; ".mkv" -> "video/x-matroska"; ".mov" -> "video/quicktime"; ".3gp" -> "video/3gpp"; else -> "video/mp4" }
    private fun mimeForName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mkv" -> "video/x-matroska"; "webm" -> "video/webm"; "mov" -> "video/quicktime"; "3gp" -> "video/3gpp"; else -> "video/mp4"
    }

    private fun parseEpisode(raw: String): Triple<String, Int, Int>? {
        val name = normalizeDigits(raw.substringBeforeLast('.', raw)).trim()
        val patterns = listOf(
            Regex("(?i)^(.*?)[ ._-]+S(\\d{1,2})[ ._-]*E(\\d{1,3}).*$"),
            Regex("(?i)^(.*?)[ ._-]+(\\d{1,2})x(\\d{1,3}).*$"),
            Regex("(?i)^(.*?)\\bSeason[ ._-]*(\\d{1,2})[ ._-]*Episode[ ._-]*(\\d{1,3}).*$")
        )
        patterns.forEach { r ->
            val m = r.matchEntire(name) ?: return@forEach
            val title = m.groupValues[1].replace(Regex("[._-]+"), " ").trim()
            val season = m.groupValues[2].toIntOrNull() ?: return@forEach
            val episode = m.groupValues[3].toIntOrNull() ?: return@forEach
            if (title.length >= 2) return Triple(title, season, episode)
        }
        return null
    }
    private fun normalize(s: String): String = normalizeDigits(s).lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]"), "")
    private fun normalizeDigits(s: String): String = buildString { s.forEach { c -> append(when(c) { in '٠'..'٩' -> '0' + (c-'٠'); in '۰'..'۹' -> '0' + (c-'۰'); else -> c }) } }
}
