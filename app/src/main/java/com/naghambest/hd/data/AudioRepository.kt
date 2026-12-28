package com.naghambest.hd.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.content.ContentResolver
import android.provider.DocumentsContract
import android.app.RecoverableSecurityException
import android.content.IntentSender
import android.os.Build
import android.provider.MediaStore
import android.media.MediaMetadataRetriever
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale

class AudioRepository(private val context: Context, private val dao: AudioDao) {
    val active: Flow<List<AudioTrackEntity>> = dao.observeActive()
    val trash: Flow<List<AudioTrackEntity>> = dao.observeTrash()

    suspend fun restore(uri: String) = withContext(Dispatchers.IO) { dao.restore(uri) }

    suspend fun clearMainTrackPositions() = withContext(Dispatchers.IO) { dao.clearMainTrackPositions() }

    suspend fun renameTrack(uri: String, newTitle: String) = withContext(Dispatchers.IO) {
        dao.updateTitle(uri, newTitle)
        // Optionally try to rename in MediaStore if it's a display name change
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val parsedUri = Uri.parse(uri)
                val oldDisplayName = context.contentResolver.query(parsedUri, arrayOf(MediaStore.Audio.Media.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
                val extension = oldDisplayName?.substringAfterLast('.', "")?.takeIf { it.isNotBlank() && it.length <= 8 }
                val displayName = if (extension != null && !newTitle.endsWith(".$extension", ignoreCase = true)) "$newTitle.$extension" else newTitle
                val values = android.content.ContentValues().apply { put(MediaStore.Audio.Media.DISPLAY_NAME, displayName) }
                context.contentResolver.update(Uri.parse(uri), values, null, null)
            } catch (e: Exception) {
                // If it fails (e.g. RecoverableSecurityException), we still updated the DB title for app display.
            }
        }
    }

    suspend fun deleteTrack(uriString: String) = withContext(Dispatchers.IO) {
        val uri = Uri.parse(uriString)
        try {
            context.contentResolver.delete(uri, null, null)
        } catch (e: Exception) {
            // If failed via content resolver, delete from DB anyway if we want "immediate" removal from UI
        }
        dao.deletePermanently(uriString)
    }

    suspend fun scanDevice(): Int = withContext(Dispatchers.IO) {
        val previous = dao.allOnce().associateBy { it.uri }
        var nextTrackNumber = (previous.values.maxOfOrNull { it.trackNumber } ?: 0) + 1
        val projection = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DATE_MODIFIED
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection += MediaStore.Audio.Media.RELATIVE_PATH
        } else {
            @Suppress("DEPRECATION")
            projection += MediaStore.Audio.Media.DATA
        }
        val found = mutableListOf<AudioTrackEntity>()
        var scannedCount = 0
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        context.contentResolver.query(
            collection,
            projection.toTypedArray(),
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} > 0",
            null,
            "${MediaStore.Audio.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val addedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val modifiedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
            val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
            else cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
            while (cursor.moveToNext()) {
                scannedCount++
                val id = cursor.getLong(idCol)
                val uri = ContentUris.withAppendedId(collection, id).toString()
                val old = previous[uri]
                val name = cursor.getString(nameCol) ?: "مقطع صوتي"
                val duration = cursor.getLong(durationCol).coerceAtLeast(0L)
                val size = cursor.getLong(sizeCol).coerceAtLeast(0L)
                val rawPath = if (pathCol >= 0) cursor.getString(pathCol).orEmpty() else ""
                val relPath = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) rawPath else rawPath.substringBeforeLast('/', "")
                val added = cursor.getLong(addedCol)
                val modified = cursor.getLong(modifiedCol)
                val item = AudioTrackEntity(
                    uri = uri,
                    title = name.substringBeforeLast('.', name).ifBlank { name },
                    durationMs = duration,
                    sizeBytes = size,
                    dateAddedSec = added,
                    dateModifiedSec = modified,
                    metadataDateMs = old?.metadataDateMs,
                    metadataChecked = old?.metadataChecked ?: (old?.metadataDateMs != null),
                    relativePath = relPath,
                    lastPositionMs = old?.lastPositionMs ?: 0L,
                    isTrashed = old?.isTrashed ?: false,
                    trashReason = old?.trashReason.orEmpty(),
                    deletedAtMs = old?.deletedAtMs ?: 0L,
                    isFavorite = old?.isFavorite ?: false,
                    trackNumber = old?.trackNumber?.takeIf { it > 0 } ?: nextTrackNumber++
                )
                if (item != old) found += item
            }
        }
        if (found.isNotEmpty()) dao.upsertAll(found)
        scannedCount
    }

    suspend fun importUri(uri: Uri): AudioTrackEntity = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val nameAndSize = context.contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE),
            null, null, null
        )?.use { c ->
            if (c.moveToFirst()) {
                val name = c.getString(c.getColumnIndexOrThrow(android.provider.OpenableColumns.DISPLAY_NAME))
                val sizeIndex = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                name to if (sizeIndex >= 0 && !c.isNull(sizeIndex)) c.getLong(sizeIndex) else 0L
            } else null
        }
        val retriever = MediaMetadataRetriever()
        val duration: Long
        val metadataDate: Long?
        try {
            retriever.setDataSource(context, uri)
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            metadataDate = parseMetadataDate(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
        } finally {
            runCatching { retriever.release() }
        }
        val titleWithExt = nameAndSize?.first ?: "${System.currentTimeMillis()}.audio"
        val existing = dao.byUri(uri.toString())
        val entity = AudioTrackEntity(
            uri = uri.toString(),
            title = titleWithExt.substringBeforeLast('.', titleWithExt),
            durationMs = duration,
            sizeBytes = nameAndSize?.second ?: 0L,
            dateAddedSec = System.currentTimeMillis() / 1000L,
            dateModifiedSec = System.currentTimeMillis() / 1000L,
            metadataDateMs = metadataDate,
            metadataChecked = true,
            relativePath = "مستورد",
            lastPositionMs = existing?.lastPositionMs ?: 0L,
            isFavorite = existing?.isFavorite ?: false,
            trackNumber = existing?.trackNumber?.takeIf { it > 0 } ?: dao.nextTrackNumber()
        )
        dao.upsert(entity)
        entity
    }

    suspend fun readMetadataDate(track: AudioTrackEntity): Long? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(track.uri))
            parseMetadataDate(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun setFavorite(uri: String, favorite: Boolean) = withContext(Dispatchers.IO) {
        dao.setFavorite(uri, favorite)
    }

    suspend fun updatePosition(uri: String, positionMs: Long) = withContext(Dispatchers.IO) {
        dao.updatePosition(uri, positionMs.coerceAtLeast(0L))
    }

    suspend fun fillMissingMetadataDates(): Int = withContext(Dispatchers.IO) {
        val pending = dao.allOnce().filter { !it.isTrashed && !it.metadataChecked }
        var checked = 0
        for (track in pending) {
            val date = readMetadataDate(track)
            dao.updateMetadataDate(track.uri, date)
            checked++
            if (checked % 8 == 0) kotlinx.coroutines.yield()
        }
        checked
    }

    suspend fun trash(track: AudioTrackEntity, reason: String = "محذوف من القائمة") {
        dao.moveToTrash(track.uri, reason, System.currentTimeMillis())
    }

    suspend fun trashAll() = dao.moveAllToTrash("محذوف من الإعدادات", System.currentTimeMillis())
    sealed interface DeleteResult {
        data object Deleted : DeleteResult
        data class NeedsConsent(val sender: IntentSender) : DeleteResult
        data class Failed(val reason: String) : DeleteResult
    }

    sealed interface EmptyTrashResult {
        data class NeedsConsent(val sender: IntentSender, val uris: List<String>) : EmptyTrashResult
        data class Finished(val deletedCount: Int, val retainedCount: Int) : EmptyTrashResult
    }

    suspend fun deleteForever(uri: String): DeleteResult = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        try {
            // Android 11+ requires an explicit system delete request for shared MediaStore items.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && parsed.authority == MediaStore.AUTHORITY) {
                val request = MediaStore.createDeleteRequest(context.contentResolver, listOf(parsed))
                return@withContext DeleteResult.NeedsConsent(request.intentSender)
            }
            val deleted = if (DocumentsContract.isDocumentUri(context, parsed)) {
                DocumentsContract.deleteDocument(context.contentResolver, parsed)
            } else {
                context.contentResolver.delete(parsed, null, null) > 0
            }
            if (deleted) {
                dao.deletePermanently(uri)
                DeleteResult.Deleted
            } else {
                DeleteResult.Failed("لم يسمح مزود الملفات بحذف الملف الأصلي")
            }
        } catch (recoverable: RecoverableSecurityException) {
            DeleteResult.NeedsConsent(recoverable.userAction.actionIntent.intentSender)
        } catch (security: SecurityException) {
            DeleteResult.Failed("يلزم منح إذن حذف الملف من النظام")
        } catch (error: Exception) {
            DeleteResult.Failed(error.localizedMessage ?: "تعذر الحذف النهائي")
        }
    }

    suspend fun completePermanentDelete(uri: String) = dao.deletePermanently(uri)

    suspend fun completePermanentDeleteMany(uris: List<String>) {
        uris.forEach { dao.deletePermanently(it) }
    }

    suspend fun emptyTrash(): EmptyTrashResult = withContext(Dispatchers.IO) {
        val items = dao.allOnce().filter { it.isTrashed }
        if (items.isEmpty()) return@withContext EmptyTrashResult.Finished(0, 0)

        var deletedCount = 0
        var retainedCount = 0
        val mediaItems = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            items.filter { Uri.parse(it.uri).authority == MediaStore.AUTHORITY }
        } else emptyList()
        val mediaUriSet = mediaItems.mapTo(hashSetOf()) { it.uri }

        // Delete SAF/imported documents individually. If the provider asks for permission,
        // stop and let the UI request it; the remaining rows stay in Trash for another pass.
        for (item in items.filterNot { it.uri in mediaUriSet }) {
            when (val result = deleteForever(item.uri)) {
                DeleteResult.Deleted -> deletedCount++
                is DeleteResult.NeedsConsent -> return@withContext EmptyTrashResult.NeedsConsent(result.sender, listOf(item.uri))
                is DeleteResult.Failed -> retainedCount++
            }
        }

        if (mediaItems.isNotEmpty()) {
            val batch = mediaItems.take(2_000).map { Uri.parse(it.uri) }
            val request = runCatching { MediaStore.createDeleteRequest(context.contentResolver, batch) }.getOrNull()
                ?: return@withContext EmptyTrashResult.Finished(deletedCount, retainedCount + mediaItems.size)
            return@withContext EmptyTrashResult.NeedsConsent(request.intentSender, batch.map { it.toString() })
        }
        EmptyTrashResult.Finished(deletedCount, retainedCount)
    }

    suspend fun removeDuplicates(): Int = withContext(Dispatchers.IO) {
        val contextJob = currentCoroutineContext()
        val all = dao.allOnce().filter { !it.isTrashed && it.sizeBytes > 0L }
        val duplicateReasons = LinkedHashMap<String, String>()
        val sameSizeGroups = all.groupBy { it.sizeBytes }.values.filter { it.size > 1 }
        var processed = 0

        for (group in sameSizeGroups) {
            val seenHashes = HashSet<String>()
            for (track in group.sortedBy { it.dateAddedSec }) {
                contextJob.ensureActive()
                val hash = contentSha256(track.uri, contextJob)
                if (hash != null && !seenHashes.add(hash)) {
                    duplicateReasons[track.uri] = "تطابق كامل ببصمة SHA-256"
                }
                processed++
                if (processed % 2 == 0) kotlinx.coroutines.yield()
            }
        }

        // Catch likely copies with altered container tags but nearly identical duration and size.
        val metadataGroups = all.asSequence()
            .filter { it.uri !in duplicateReasons && it.durationMs >= 1_000L && it.title.isNotBlank() }
            .groupBy { duplicateTitleKey(it.title) }
            .values
            .filter { it.size > 1 }

        for (group in metadataGroups) {
            val keepers = mutableListOf<AudioTrackEntity>()
            for (track in group.sortedBy { it.dateAddedSec }) {
                contextJob.ensureActive()
                val keeper = keepers.firstOrNull { first ->
                    val durationClose = kotlin.math.abs(first.durationMs - track.durationMs) <= 1_500L
                    val smaller = minOf(first.sizeBytes, track.sizeBytes).toDouble()
                    val larger = maxOf(first.sizeBytes, track.sizeBytes).toDouble().coerceAtLeast(1.0)
                    durationClose && smaller / larger >= 0.80
                }
                if (keeper == null) keepers += track
                else duplicateReasons[track.uri] =
                    "اسم ومدة متقاربان وحجم ضمن هامش 20%؛ نُقل إلى السلة للمراجعة"
                processed++
                if (processed % 4 == 0) kotlinx.coroutines.yield()
            }
        }

        val deletedAt = System.currentTimeMillis()
        for ((uri, reason) in duplicateReasons) {
            contextJob.ensureActive()
            dao.moveToTrash(uri, "ملف مكرر - $reason", deletedAt)
        }
        duplicateReasons.size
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
    suspend fun saveArtwork(source: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val orientation = runCatching {
                context.contentResolver.openInputStream(source)?.use { stream ->
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = context.contentResolver.openInputStream(source) ?: return@withContext null
            boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            var sample = 1
            while (bounds.outWidth / sample > 1800 || bounds.outHeight / sample > 1800) sample *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bitmap = context.contentResolver.openInputStream(source)?.use {
                BitmapFactory.decodeStream(it, null, options)
            } ?: return@withContext null

            try {
                val matrix = Matrix()
                when (orientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                        matrix.setRotate(180f)
                        matrix.postScale(-1f, 1f)
                    }
                    ExifInterface.ORIENTATION_TRANSPOSE -> {
                        matrix.setRotate(90f)
                        matrix.postScale(-1f, 1f)
                    }
                    ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
                    ExifInterface.ORIENTATION_TRANSVERSE -> {
                        matrix.setRotate(270f)
                        matrix.postScale(-1f, 1f)
                    }
                    ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
                }

                val orientedBitmap = if (matrix.isIdentity) bitmap else Bitmap.createBitmap(
                    bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
                )
                try {
                    val target = File(context.filesDir, "player-artwork.jpg")
                    target.outputStream().use { output ->
                        check(orientedBitmap.compress(Bitmap.CompressFormat.JPEG, 90, output)) {
                            "تعذر ضغط صورة الغلاف"
                        }
                    }
                    target.absolutePath
                } finally {
                    if (orientedBitmap !== bitmap) orientedBitmap.recycle()
                }
            } finally {
                bitmap.recycle()
            }
        }.getOrNull()
    }

    private fun duplicateTitleKey(value: String): String = normalizeTitle(
        value.substringBeforeLast('.', value).replace(
            Regex("(?i)\\s*(?:\\(\\s*\\d+\\s*\\)|\\[\\s*\\d+\\s*\\]|[-_ ]?(?:copy|نسخة)\\s*\\d*)$"),
            ""
        )
    ).replace(Regex("[^\\p{L}\\p{N}]+"), "")

    private fun normalizeTitle(value: String): String = value.trim().lowercase(Locale.ROOT)
        .map { ch ->
            when (ch) {
                '٠' -> '0'; '١' -> '1'; '٢' -> '2'; '٣' -> '3'; '٤' -> '4'
                '٥' -> '5'; '٦' -> '6'; '٧' -> '7'; '٨' -> '8'; '٩' -> '9'
                '۰' -> '0'; '۱' -> '1'; '۲' -> '2'; '۳' -> '3'; '۴' -> '4'
                '۵' -> '5'; '۶' -> '6'; '۷' -> '7'; '۸' -> '8'; '۹' -> '9'
                else -> ch
            }
        }.joinToString("")

    private fun parseMetadataDate(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val formats = listOf("yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd", "yyyyMMdd'T'HHmmss", "yyyy")
        for (pattern in formats) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(raw.take(pattern.length))?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }
}
