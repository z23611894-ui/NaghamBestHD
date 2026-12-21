package com.naghambest.hd.video.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

class VideoRepository(private val context: Context, private val dao: VideoDao) {
    val active = dao.observeActive()
    val trash = dao.observeTrash()

    suspend fun scanDevice(): Int = withContext(Dispatchers.IO) {
        val previous = dao.allOnce().associateBy { it.uri }
        val projection = mutableListOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DATE_MODIFIED
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaStore.Video.Media.RELATIVE_PATH)
            else add(MediaStore.Video.Media.DATA)
        }.toTypedArray()
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val batch = ArrayList<VideoTrackEntity>(160)
        var count = 0
        context.contentResolver.query(
            collection,
            projection,
            null,
            null,
            "${MediaStore.Video.Media.DATE_MODIFIED} DESC, ${MediaStore.Video.Media._ID} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val addedCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            val modifiedCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
            val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
            } else cursor.getColumnIndex(MediaStore.Video.Media.DATA)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val uri = ContentUris.withAppendedId(collection, id).toString()
                val name = cursor.getString(nameCol) ?: "فيديو"
                val old = previous[uri]
                val parsed = VideoGrouping.parse(name)
                batch += VideoTrackEntity(
                    uri = uri,
                    title = name.substringBeforeLast('.', name).ifBlank { name },
                    mimeType = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty().ifBlank { "video/*" } else "video/*",
                    durationMs = cursor.getLong(durationCol).coerceAtLeast(0L),
                    sizeBytes = cursor.getLong(sizeCol).coerceAtLeast(0L),
                    dateAddedSec = cursor.getLong(addedCol).coerceAtLeast(0L),
                    dateModifiedSec = cursor.getLong(modifiedCol).coerceAtLeast(0L),
                    relativePath = if (pathCol >= 0) {
                        val rawPath = cursor.getString(pathCol).orEmpty()
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) rawPath else rawPath.substringBeforeLast('/', "")
                    } else "",
                    seriesKey = parsed.seriesKey,
                    seriesTitle = parsed.seriesTitle,
                    seasonNumber = parsed.season,
                    episodeNumber = parsed.episode,
                    lastPositionMs = old?.lastPositionMs ?: 0L,
                    lastPlayedAtMs = old?.lastPlayedAtMs ?: 0L,
                    isTrashed = old?.isTrashed ?: false,
                    trashedAtMs = old?.trashedAtMs ?: 0L,
                    fileExtension = name.substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { it.matches(Regex("[a-z0-9]{2,6}")) }.orEmpty()
                )
                if (batch.size >= 160) {
                    dao.upsertAll(batch.toList())
                    count += batch.size
                    batch.clear()
                    kotlinx.coroutines.yield()
                }
            }
        }
        if (batch.isNotEmpty()) {
            dao.upsertAll(batch)
            count += batch.size
        }
        count
    }

    suspend fun importUri(uri: Uri): VideoTrackEntity = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val existing = dao.byUri(uri.toString())
        val meta = context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null
        )?.use { cursor ->
            if (!cursor.moveToFirst()) null else {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIndex >= 0) cursor.getString(nameIndex) else null
                val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else 0L
                name to size
            }
        }
        val titleWithExt = meta?.first?.takeIf { it.isNotBlank() } ?: "فيديو مستورد ${System.currentTimeMillis()}"
        val retriever = android.media.MediaMetadataRetriever()
        val duration = try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
        val parsed = VideoGrouping.parse(titleWithExt)
        val now = System.currentTimeMillis() / 1000L
        VideoTrackEntity(
            uri = uri.toString(),
            title = titleWithExt.substringBeforeLast('.', titleWithExt),
            mimeType = context.contentResolver.getType(uri) ?: "video/*",
            durationMs = duration,
            sizeBytes = meta?.second ?: 0L,
            dateAddedSec = existing?.dateAddedSec ?: now,
            dateModifiedSec = now,
            relativePath = existing?.relativePath ?: "مستورد",
            seriesKey = parsed.seriesKey,
            seriesTitle = parsed.seriesTitle,
            seasonNumber = parsed.season,
            episodeNumber = parsed.episode,
            lastPositionMs = existing?.lastPositionMs ?: 0L,
            lastPlayedAtMs = existing?.lastPlayedAtMs ?: 0L,
            isTrashed = false,
            trashedAtMs = 0L,
            fileExtension = titleWithExt.substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { it.matches(Regex("[a-z0-9]{2,6}")) }.orEmpty()
        ).also { dao.upsert(it) }
    }

    suspend fun updatePosition(uri: String, positionMs: Long) = withContext(Dispatchers.IO) {
        dao.updatePosition(uri, positionMs.coerceAtLeast(0L), System.currentTimeMillis())
    }

    suspend fun moveToTrash(uri: String) = withContext(Dispatchers.IO) {
        dao.moveToTrash(uri, System.currentTimeMillis())
    }

    suspend fun moveManyToTrash(items: List<VideoTrackEntity>) = withContext(Dispatchers.IO) {
        val uris = items.map { it.uri }.distinct()
        uris.chunked(400).forEach { dao.moveManyToTrash(it, System.currentTimeMillis()) }
    }

    suspend fun restore(uri: String) = withContext(Dispatchers.IO) { dao.restore(uri) }

    suspend fun copyToInternal(item: VideoTrackEntity): Uri = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val directory = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?: throw IOException("تعذر الوصول إلى مجلد الفيديوهات")
            val safeName = uniqueFileName(directory, safeFileName(item.title), extensionFor(item))
            val target = java.io.File(directory, safeName)
            try {
                context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
                    target.outputStream().use { output -> input.copyTo(output, 128 * 1024) }
                } ?: throw IOException("تعذر قراءة الفيديو الأصلي")
                return@withContext Uri.fromFile(target)
            } catch (error: Exception) {
                runCatching { target.delete() }
                throw error
            }
        }

        val relativeDirectory = Environment.DIRECTORY_MOVIES + "/Nagham"
        val name = uniqueMediaStoreName(safeFileName(item.title), extensionFor(item), relativeDirectory)
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, mimeTypeFor(item))
            put(MediaStore.Video.Media.RELATIVE_PATH, relativeDirectory)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val destination = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("تعذر إنشاء نسخة في Movies/Nagham")
        try {
            context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
                context.contentResolver.openOutputStream(destination, "w")?.use { output ->
                    input.copyTo(output, 128 * 1024)
                } ?: throw IOException("تعذر فتح ملف النسخ")
            } ?: throw IOException("تعذر قراءة الفيديو الأصلي")
            val ready = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            context.contentResolver.update(destination, ready, null, null)
            destination
        } catch (error: Exception) {
            runCatching { context.contentResolver.delete(destination, null, null) }
            throw error
        }
    }

    suspend fun copyToTree(item: VideoTrackEntity, treeUri: Uri): Uri = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: throw IOException("مجلد بطاقة الذاكرة غير صالح")
        if (!root.canWrite()) throw IOException("لا توجد صلاحية للكتابة في المجلد المختار")
        val base = safeFileName(item.title)
        val extension = extensionFor(item)
        val name = uniqueTreeName(root, base, extension)
        val destination = root.createFile(mimeTypeFor(item), name)
            ?: throw IOException("تعذر إنشاء الملف على بطاقة الذاكرة")
        try {
            context.contentResolver.openInputStream(Uri.parse(item.uri))?.use { input ->
                context.contentResolver.openOutputStream(destination.uri, "w")?.use { output ->
                    input.copyTo(output, 128 * 1024)
                } ?: throw IOException("تعذر فتح وجهة النسخ")
            } ?: throw IOException("تعذر قراءة الفيديو الأصلي")
            destination.uri
        } catch (error: Exception) {
            runCatching { destination.delete() }
            throw error
        }
    }

    suspend fun removeExactDuplicates(): Int = withContext(Dispatchers.IO) {
        val contextJob = currentCoroutineContext()
        val candidates = dao.allOnce().filter { !it.isTrashed && it.sizeBytes > 0L }
            .groupBy { it.sizeBytes }.values.filter { it.size > 1 }
        val duplicateUris = LinkedHashSet<String>()
        var checked = 0
        for (group in candidates) {
            val seen = HashSet<String>()
            for (item in group) {
                contextJob.ensureActive()
                val hash = sha256(item.uri, contextJob)
                if (hash != null && !seen.add(hash)) duplicateUris.add(item.uri)
                checked++
                if (checked % 2 == 0) kotlinx.coroutines.yield()
            }
        }
        duplicateUris.chunked(400).forEach { dao.moveManyToTrash(it, System.currentTimeMillis()) }
        duplicateUris.size
    }

    private fun sha256(uri: String, job: kotlin.coroutines.CoroutineContext): String? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = context.contentResolver.openInputStream(Uri.parse(uri)) ?: return null
            input.use {
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    job.ensureActive()
                    val read = it.read(buffer)
                    if (read < 0) break
                    if (read > 0) digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun safeFileName(value: String): String = value
        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        .trim().take(120).ifBlank { "Nagham video" }

    private fun mimeTypeFor(item: VideoTrackEntity): String {
        val given = item.mimeType.trim().lowercase(Locale.ROOT)
        if (given.startsWith("video/") && given != "video/*") return given
        return when (extensionFor(item)) {
            ".mkv" -> "video/x-matroska"
            ".webm" -> "video/webm"
            ".3gp" -> "video/3gpp"
            ".mov" -> "video/quicktime"
            ".avi" -> "video/x-msvideo"
            ".ts" -> "video/mp2t"
            ".mpeg" -> "video/mpeg"
            else -> "video/mp4"
        }
    }

    private fun extensionFor(item: VideoTrackEntity): String {
        val saved = item.fileExtension.trim().trimStart('.').lowercase(Locale.ROOT)
        if (saved.matches(Regex("[a-z0-9]{2,6}"))) return ".$saved"
        return when (item.mimeType.lowercase(Locale.ROOT)) {
            "video/x-matroska" -> ".mkv"
            "video/webm" -> ".webm"
            "video/3gpp" -> ".3gp"
            "video/quicktime" -> ".mov"
            "video/x-msvideo" -> ".avi"
            "video/mp2t" -> ".ts"
            "video/mpeg" -> ".mpeg"
            "video/mp4" -> ".mp4"
            else -> ".mp4"
        }
    }

    private fun uniqueMediaStoreName(base: String, extension: String, relativeDirectory: String): String {
        val existing = hashSetOf<String>()
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Video.Media.DISPLAY_NAME),
            "${MediaStore.Video.Media.RELATIVE_PATH} = ?",
            arrayOf(relativeDirectory + "/"),
            null
        )?.use { cursor ->
            val nameColumn = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
            if (nameColumn >= 0) while (cursor.moveToNext()) cursor.getString(nameColumn)?.let(existing::add)
        }
        return uniqueName(base, extension, existing)
    }

    private fun uniqueFileName(directory: java.io.File, base: String, extension: String): String {
        val existing = directory.listFiles()?.mapNotNull { it.name }?.toHashSet().orEmpty()
        return uniqueName(base, extension, existing)
    }

    private fun uniqueName(base: String, extension: String, existing: Set<String>): String {
        val normalized = existing.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
        val first = base + extension
        if (first.lowercase(Locale.ROOT) !in normalized) return first
        var index = 2
        while (index < 100_000) {
            val candidate = "$base ($index)$extension"
            if (candidate.lowercase(Locale.ROOT) !in normalized) return candidate
            index++
        }
        throw IOException("تعذر إنشاء اسم فريد لنسخة الفيديو")
    }

    private fun uniqueTreeName(root: DocumentFile, base: String, extension: String): String {
        val first = base + extension
        if (root.findFile(first) == null) return first
        var index = 2
        while (index < 100_000) {
            val candidate = "$base ($index)$extension"
            if (root.findFile(candidate) == null) return candidate
            index++
        }
        throw IOException("تعذر إنشاء اسم فريد لنسخة الفيديو")
    }
}
