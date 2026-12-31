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

    private val genericWords = setOf(
        "video", "videos", "clip", "movie", "episode", "ep", "part",
        "فيديو", "مقطع", "مقاطع", "حلقة", "الحلقة"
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

        // أولاً: تجميع المسلسلات ذات الأسماء المتشابهة.
        val named = candidates
            .filterNot { it.weakName }
            .sortedByDescending { it.normalizedName.length }

        for (seed in named) {
            if (seed.item.uri in assigned) continue

            val cluster = mutableListOf(seed)

            for (other in named) {
                if (other.item.uri == seed.item.uri ||
                    other.item.uri in assigned
                ) continue

                val nameScore = nameSimilarity(
                    seed.normalizedName,
                    other.normalizedName
                )

                if (nameScore < 0.48) continue

                if (pairScore(seed, other) >= 0.70) {
                    cluster.add(other)
                }
            }

            if (cluster.size >= 2) {
                cluster.forEach { assigned.add(it.item.uri) }
                result.add(makeSeriesFolder(cluster))
            }
        }

        // ثانياً: التعامل مع الملفات التي لا تحمل اسماً واضحاً.
        // لا نعتمد على الحجم وحده: يجب أن يكون المسار واحداً
        // وأن تتقارب المدة والحجم، مع ثلاثة ملفات على الأقل.
        val weakGroups = candidates
            .filter { it.weakName && it.item.uri !in assigned }
            .groupBy { pathKey(it.item.relativePath) }

        for ((path, files) in weakGroups) {
            val remaining = files.toMutableList()

            while (remaining.isNotEmpty()) {
                val seed = remaining.removeAt(0)
                val cluster = mutableListOf(seed)
                val iterator = remaining.iterator()

                while (iterator.hasNext()) {
                    val other = iterator.next()
                    if (metadataSimilarity(seed, other) >= 0.70) {
                        cluster.add(other)
                        iterator.remove()
                    }
                }

                if (cluster.size >= 3) {
                    cluster.forEach { assigned.add(it.item.uri) }
                    val pathTitle = cluster.firstOrNull()
                        ?.item?.relativePath.orEmpty()
                        .trim('/')
                        .substringAfterLast('/')
                        .ifBlank { "مسلسل غير محدد" }

                    result.add(makeSeriesFolder(cluster, pathTitle, path))
                }
            }
        }

        // ثالثاً: إبقاء الملفات غير المطابقة ضمن مجلداتها الأصلية
        // كما كان يحدث سابقاً، دون إسقاط أي ملف من المكتبة.
        val remaining = candidates.filter { it.item.uri !in assigned }
        val physicalGroups = remaining.groupBy {
            pathKey(it.item.relativePath)
        }

        for ((path, files) in physicalGroups) {
            val title = files.firstOrNull()?.item?.relativePath
                .orEmpty()
                .trim('/')
                .substringAfterLast('/')
                .ifBlank { "مقاطع أخرى" }

            result.add(makeFolder("folder:$path", title, files.map { it.item }))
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

        val seasonEpisode = Regex(
            "(?i)S(\\d{1,2})[ ._-]*E(\\d{1,4})"
        ).find(raw)

        val xEpisode = Regex(
            "(?i)(\\d{1,2})x(\\d{1,4})"
        ).find(raw)

        val writtenEpisode = Regex(
            "(?i)(?:الحلقة|حلقة|episode|ep)[ ._-]*(\\d{1,4})"
        ).find(raw)

        val trailingEpisode = Regex(
            "[ ._-]+(\\d{1,4})$"
        ).find(raw)

        val season = seasonEpisode?.groupValues?.get(1)
            ?.toIntOrNull()
            ?: xEpisode?.groupValues?.get(1)?.toIntOrNull()
            ?: 0

        val episode = seasonEpisode?.groupValues?.get(2)
            ?.toIntOrNull()
            ?: xEpisode?.groupValues?.get(2)?.toIntOrNull()
            ?: writtenEpisode?.groupValues?.get(1)?.toIntOrNull()
            ?: trailingEpisode?.groupValues?.get(1)?.toIntOrNull()
            ?: -1

        var base = raw
            .replace(Regex("\\[[^]]*]"), " ")
            .replace(
                Regex("(?i)[ ._-]+S\\d{1,2}[ ._-]*E\\d{1,4}.*$"),
                " "
            )
            .replace(
                Regex("(?i)[ ._-]+\\d{1,2}x\\d{1,4}.*$"),
                " "
            )
            .replace(
                Regex(
                    "(?i)[ ._-]*(?:season|episode|الحلقة|حلقة)" +
                        "[ ._-]*\\d{1,4}.*$"
                ),
                " "
            )
            .replace(
                Regex(
                    "(?i)(?:[ ._-]+(?:episode|ep|part|الحلقة|حلقة)?" +
                        "[ ._-]*\\d{1,4})+$"
                ),
                " "
            )
            .replace(
                Regex(
                    "(?i)\\b(2160p|1080p|720p|480p|4k|8k|" +
                        "x264|x265|hevc|h264|h265|webdl|webrip|bluray)\\b"
                ),
                " "
            )
            .replace(Regex("[._-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .replace(
                Regex("^(?i:مسلسل|series)\\s+"),
                ""
            )
            .trim()

        val normalized = normalizeKey(base)
        val words = base.lowercase(Locale.ROOT)
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        val meaningfulWords = words.filterNot {
            it in genericWords
        }

        val weak = normalized.length < 2 ||
            meaningfulWords.isEmpty()

        return Candidate(
            item = item,
            cleanName = base,
            normalizedName = normalized,
            weakName = weak,
            season = season,
            episode = episode
        )
    }

    private fun pairScore(a: Candidate, b: Candidate): Double {
        val name = nameSimilarity(
            a.normalizedName,
            b.normalizedName
        )

        val duration = ratioSimilarity(
            a.item.durationMs,
            b.item.durationMs
        )

        val size = ratioSimilarity(
            a.item.sizeBytes,
            b.item.sizeBytes
        )

        val samePath = if (
            pathKey(a.item.relativePath) ==
            pathKey(b.item.relativePath)
        ) 1.0 else 0.0

        return name * 0.55 +
            duration * 0.20 +
            size * 0.20 +
            samePath * 0.05
    }

    private fun metadataSimilarity(
        a: Candidate,
        b: Candidate
    ): Double {
        val duration = ratioSimilarity(
            a.item.durationMs,
            b.item.durationMs
        )

        val size = ratioSimilarity(
            a.item.sizeBytes,
            b.item.sizeBytes
        )

        return duration * 0.55 + size * 0.45
    }

    private fun ratioSimilarity(a: Long, b: Long): Double {
        if (a <= 0L || b <= 0L) return 0.5
        val max = maxOf(a, b).toDouble()
        val min = minOf(a, b).toDouble()
        return (min / max).coerceIn(0.0, 1.0)
    }

    private fun nameSimilarity(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        if (a == b) return 1.0

        val first = a.split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()
        val second = b.split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()

        val union = first union second
        val intersection = first intersect second

        val wordScore = if (union.isEmpty()) 0.0
            else intersection.size.toDouble() / union.size

        val firstPairs = bigrams(a)
        val secondPairs = bigrams(b)
        val pairUnion = firstPairs union secondPairs
        val pairIntersection = firstPairs intersect secondPairs

        val characterScore = if (pairUnion.isEmpty()) 0.0
            else pairIntersection.size.toDouble() / pairUnion.size

        return maxOf(wordScore, characterScore)
    }

    private fun bigrams(value: String): Set<String> {
        val compact = value.replace(" ", "")
        if (compact.length < 2) return setOf(compact)

        return (0 until compact.length - 1)
            .map { compact.substring(it, it + 2) }
            .toSet()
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

        val keyBase = normalizeKey(title).ifBlank {
            fallbackKey ?: "unknown"
        }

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
        return normalizeKey(
            path.trim('/').substringBeforeLast('/', path.trim('/'))
        ).ifBlank { "unknown" }
    }

    private fun normalizeKey(value: String): String {
        return Normalizer.normalize(value, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^\\p{L}\\p{N}]+"), "")
    }
}
