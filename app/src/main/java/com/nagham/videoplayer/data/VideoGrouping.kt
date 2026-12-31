package com.nagham.videoplayer.data

import java.text.Normalizer
import java.util.Locale

object VideoGrouping {

    data class Folder(
        val key: String,
        val title: String,
        val items: List<VideoTrackEntity>,
        val latestModifiedSec: Long,
        val episodeCount: Int
    )

    private data class Candidate(
        val item: VideoTrackEntity,
        val cleanName: String,
        val normalizedName: String,
        val weakName: Boolean,
        val season: Int,
        val episode: Int
    )

    private val qualityPattern = Regex(
        "(?i)\\b(2160p|1080p|720p|480p|360p|4k|8k|" +
        "x264|x265|hevc|h264|h265|webdl|webrip|bluray|" +
        "hdrip|proper|repack)\\b"
    )

    fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { c ->
            append(
                when (c) {
                    in '٠'..'٩' -> '0' + (c - '٠')
                    in '۰'..'۹' -> '0' + (c - '۰')
                    else -> c
                }
            )
        }
    }

    fun buildFolders(source: List<VideoTrackEntity>): List<Folder> {
        val candidates = source
            .filterNot { it.isTrashed }
            .map { makeCandidate(it) }

        val result = mutableListOf<Folder>()
        val assigned = hashSetOf<String>()

        val named = candidates
            .filterNot { it.weakName }
            .sortedWith(
                compareByDescending<Candidate> { it.normalizedName.length }
                    .thenBy { it.normalizedName }
                    .thenBy { it.item.uri }
            )

        for (seed in named) {
            if (seed.item.uri in assigned) continue

            val cluster = named.filter { other ->
                other.item.uri !in assigned &&
                    nameSimilarity(seed.normalizedName, other.normalizedName) >= 0.70
            }

            if (cluster.size >= 2) {
                cluster.forEach { assigned.add(it.item.uri) }
                result.add(makeSeriesFolder(cluster))
            }
        }

        // الملفات ذات الأسماء الرقمية أو العامة:
        // نفس المجلد، مدة متقاربة، وتاريخ تعديل متقارب.
        val weakGroups = candidates
            .filter { it.weakName && it.item.uri !in assigned }
            .groupBy { pathKey(it.item.relativePath) }

        for ((path, files) in weakGroups) {
            val remaining = files.sortedBy { it.item.dateModifiedSec }.toMutableList()

            while (remaining.isNotEmpty()) {
                val seed = remaining.removeAt(0)
                val cluster = mutableListOf(seed)
                val iterator = remaining.iterator()

                while (iterator.hasNext()) {
                    val other = iterator.next()
                    val durationScore = ratioSimilarity(
                        seed.item.durationMs,
                        other.item.durationMs
                    )
                    val dateNear = kotlin.math.abs(
                        seed.item.dateModifiedSec - other.item.dateModifiedSec
                    ) <= 45L * 24L * 60L * 60L

                    if (durationScore >= 0.70 && dateNear &&
                        seed.item.durationMs > 0L && other.item.durationMs > 0L
                    ) {
                        cluster.add(other)
                        iterator.remove()
                    }
                }

                if (cluster.size >= 3) {
                    cluster.forEach { assigned.add(it.item.uri) }
                    val title = cluster.first().item.relativePath
                        .trim('/')
                        .substringAfterLast('/')
                        .ifBlank { "مسلسل غير محدد" }

                    result.add(makeSeriesFolder(cluster, title, path))
                }
            }
        }

        // أي ملف لم يطابق شروط التجميع يبقى ظاهراً في مجلده الأصلي.
        val remaining = candidates.filter { it.item.uri !in assigned }
        for ((path, files) in remaining.groupBy {
            pathKey(it.item.relativePath)
        }) {
            val title = files.firstOrNull()?.item?.relativePath
                .orEmpty().trim('/').substringAfterLast('/')
                .ifBlank { "مقاطع أخرى" }

            result.add(
                makeFolder(
                    "folder:$path",
                    title,
                    files.map { it.item }
                )
            )
        }

        return result.sortedWith(
            compareByDescending<Folder> { it.latestModifiedSec }
                .thenBy { it.title.lowercase(Locale.ROOT) }
        )
    }

    private fun makeCandidate(item: VideoTrackEntity): Candidate {
        val raw = normalizeDigits(
            item.title.substringBeforeLast('.', item.title)
        ).trim()

        val se = Regex(
            "(?i)S(\\d{1,2})[ ._-]*E(\\d{1,4})"
        ).find(raw)

        val nx = Regex(
            "(?i)(\\d{1,2})x(\\d{1,4})"
        ).find(raw)

        val written = Regex(
            "(?i)(?:الحلقة|حلقة|episode|ep)[ ._-]*(\\d{1,4})"
        ).find(raw)

        val trailing = Regex("[ ._-]+(\\d{1,4})$").find(raw)

        val season = se?.groupValues?.get(1)?.toIntOrNull()
            ?: nx?.groupValues?.get(1)?.toIntOrNull()
            ?: 0

        val episode = se?.groupValues?.get(2)?.toIntOrNull()
            ?: nx?.groupValues?.get(2)?.toIntOrNull()
            ?: written?.groupValues?.get(1)?.toIntOrNull()
            ?: trailing?.groupValues?.get(1)?.toIntOrNull()
            ?: -1

        val base = raw
            .replace(Regex("\\[[^]]*]"), " ")
            .replace(Regex("\\([^)]*\\)"), " ")
            .replace(Regex("(?i)S\\d{1,2}[ ._-]*E\\d{1,4}.*$"), " ")
            .replace(Regex("(?i)\\d{1,2}x\\d{1,4}.*$"), " ")
            .replace(
                Regex("(?i)(?:الحلقة|حلقة|episode|ep|season|part)" +
                    "[ ._-]*\\d{1,4}.*$"),
                " "
            )
            .replace(Regex("[ ._-]+\\d{1,4}$"), " ")
            .replace(qualityPattern, " ")
            .replace(Regex("[._-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .replace(Regex("^(?i:مسلسل|series)\\s+"), "")
            .trim()

        val normalized = normalizeKey(base)
        val hasLetters = base.any { it.isLetter() }
        val weak = normalized.length < 2 || !hasLetters

        return Candidate(
            item = item,
            cleanName = base,
            normalizedName = normalized,
            weakName = weak,
            season = season,
            episode = episode
        )
    }

    private fun normalizeKey(value: String): String {
        val decomposed = Normalizer.normalize(
            value,
            Normalizer.Form.NFKD
        ).lowercase(Locale.ROOT)

        val arabicNormalized = buildString {
            decomposed.forEach { c ->
                append(
                    when (c) {
                        'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                        'ى' -> 'ي'
                        'ؤ' -> 'و'
                        'ئ' -> 'ي'
                        'ة' -> 'ه'
                        'ـ' -> ' '
                        else -> c
                    }
                )
            }
        }

        return arabicNormalized
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
    }

    private fun nameSimilarity(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        if (a == b) return 1.0

        val first = a.split(" ").filter { it.isNotBlank() }.toSet()
        val second = b.split(" ").filter { it.isNotBlank() }.toSet()
        val union = first union second
        val intersection = first intersect second

        val wordScore = if (union.isEmpty()) 0.0
            else intersection.size.toDouble() / union.size

        val x = bigrams(a)
        val y = bigrams(b)
        val pairUnion = x union y
        val pairIntersection = x intersect y

        val characterScore = if (pairUnion.isEmpty()) 0.0
            else (2.0 * pairIntersection.size) / (x.size + y.size)

        return maxOf(wordScore, characterScore)
    }

    private fun bigrams(value: String): Set<String> {
        val compact = value.replace(" ", "")
        if (compact.length < 2) return setOf(compact)
        return (0 until compact.length - 1)
            .map { compact.substring(it, it + 2) }
            .toSet()
    }

    private fun ratioSimilarity(a: Long, b: Long): Double {
        if (a <= 0L || b <= 0L) return 0.0
        return minOf(a, b).toDouble() / maxOf(a, b).toDouble()
    }

    private fun makeSeriesFolder(
        cluster: List<Candidate>,
        fallbackTitle: String? = null,
        fallbackKey: String? = null
    ): Folder {
        val title = cluster
            .filterNot { it.weakName }
            .groupBy { it.normalizedName }
            .values
            .maxByOrNull { it.size }
            ?.maxByOrNull { it.cleanName.length }
            ?.cleanName
            ?: fallbackTitle
            ?: "مسلسل غير محدد"

        val keyBase = normalizeKey(title).replace(" ", "")
            .ifBlank { fallbackKey ?: "unknown" }

        val items = cluster.map {
            it.item.copy(
                seriesKey = "series:$keyBase",
                seriesTitle = title,
                seasonNumber = it.season,
                episodeNumber = it.episode
            )
        }

        return makeFolder("series:$keyBase", title, items)
    }

    private fun makeFolder(
        key: String,
        title: String,
        files: List<VideoTrackEntity>
    ): Folder {
        val sorted = files.sortedWith(
            compareBy<VideoTrackEntity> {
                if (it.episodeNumber >= 0) 0 else 1
            }
                .thenBy { it.seasonNumber }
                .thenBy {
                    if (it.episodeNumber >= 0) it.episodeNumber
                    else Int.MAX_VALUE
                }
                .thenByDescending { it.dateModifiedSec }
        )

        return Folder(
            key = key,
            title = title,
            items = sorted,
            latestModifiedSec = files.maxOfOrNull {
                it.dateModifiedSec
            } ?: 0L,
            episodeCount = files.count { it.episodeNumber >= 0 }
        )
    }

    private fun pathKey(path: String): String {
        val parent = path.trim('/').substringBeforeLast('/', path.trim('/'))
        return normalizeKey(parent).replace(" ", "").ifBlank { "unknown" }
    }
}
