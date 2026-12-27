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

    private data class SeriesGroup(
        val key: String,
        val title: String,
        val items: MutableList<VideoTrackEntity>
    )

    private val seasonPatterns = listOf(
        Regex("(?i)^(.*?)[ ._\\-]*(?:s|season|الموسم|موسم)[ ._\\-]*(\\d{1,3})[ ._\\-]*(?:e|episode|ep|الحلقة|حلقة)[ ._\\-]*(\\d{1,4}).*$"),
        Regex("(?i)^(.*?)[ ._\\-]*(\\d{1,2})[ ._\\-]*[x×][ ._\\-]*(\\d{1,4}).*$")
    )

    fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { c ->
            val digit = Character.digit(c, 10)
            append(if (digit in 0..9) ('0'.code + digit).toChar() else c)
        }
    }

    fun parseEpisode(raw: String, relativePath: String = ""): Triple<String, Int, Int>? {
        val name = normalizeDigits(raw.substringBeforeLast('.', raw)).trim()
        if (name.isBlank()) return null

        seasonPatterns.forEach { regex ->
            val match = regex.matchEntire(name) ?: return@forEach
            val title = cleanTitle(match.groupValues[1])
            val season = match.groupValues[2].toIntOrNull() ?: return@forEach
            val episode = match.groupValues[3].toIntOrNull() ?: return@forEach
            if (title.length >= 2) return Triple(title, season, episode)
        }

        val labeledEpisode = Regex(
            "(?i)^(.*?)[ ._\\-]+(?:episode|ep|e|الحلقة|حلقة|part|جزء)[ ._\\-]*(\\d{1,4})$"
        ).matchEntire(name)
        if (labeledEpisode != null) {
            val title = cleanTitle(labeledEpisode.groupValues[1])
            val episode = labeledEpisode.groupValues[2].toIntOrNull()
            if (title.length >= 2 && episode != null) return Triple(title, 0, episode)
        }

        val suffixNumber = Regex(
            "(?i)^(.*?)[ ._\\-]+(?:part[ ._\\-]*)?[\\(\\[]?(\\d{1,4})[\\)\\]]?$"
        ).matchEntire(name)
        if (suffixNumber != null) {
            val title = cleanTitle(suffixNumber.groupValues[1])
            val episode = suffixNumber.groupValues[2].toIntOrNull()
            if (title.length >= 2 && episode != null) return Triple(title, 0, episode)
        }

        val prefixNumber = Regex(
            "(?i)^[\\(\\[]?(\\d{1,4})[\\)\\]]?[ ._\\-]+(.+)$"
        ).matchEntire(name)
        if (prefixNumber != null) {
            val episode = prefixNumber.groupValues[1].toIntOrNull()
            val title = cleanTitle(prefixNumber.groupValues[2])
            if (title.length >= 2 && episode != null) return Triple(title, 0, episode)
        }

        // Numeric-only files use a meaningful parent-folder name only; generic folders are not guessed.
        val onlyNumber = name.toIntOrNull()
        if (onlyNumber != null) {
            val pathTitle = relativePath.replace('\\', '/').trimEnd('/')
                .substringAfterLast('/').trim()
            val generic = setOf(
                "", "movies", "videos", "video", "downloads", "download",
                "dcim", "camera", "whatsapp video", "whatsapp", "telegram"
            )
            if (pathTitle.lowercase(Locale.ROOT) !in generic) {
                return Triple(cleanTitle(pathTitle), 0, onlyNumber)
            }
        }
        return null
    }

    fun buildFolders(source: List<VideoTrackEntity>): List<Folder> {
        val seriesGroups = mutableListOf<SeriesGroup>()
        val seriesIndex = linkedMapOf<String, MutableList<SeriesGroup>>()
        val pathGroups = linkedMapOf<String, MutableList<VideoTrackEntity>>()
        val pathTitles = linkedMapOf<String, String>()

        source.asSequence().filterNot { it.isTrashed }.forEach { item ->
            val parsed = parseEpisode(item.title, item.relativePath)
            if (parsed != null) {
                val normalized = normalizeKey(parsed.first)
                val grams = characterGrams(normalized)
                val candidates = linkedMapOf<String, SeriesGroup>()
                grams.forEach { gram ->
                    seriesIndex[gram].orEmpty().forEach { group ->
                        if (!candidates.containsKey(group.key)) candidates[group.key] = group
                    }
                }
                val best = candidates.values.map { group ->
                    group to similarity(normalized, normalizeKey(group.title))
                }.filter { it.second >= 0.70 }.maxByOrNull { it.second }?.first

                val target = best ?: SeriesGroup(
                    key = "series:$normalized",
                    title = parsed.first,
                    items = mutableListOf()
                ).also { created ->
                    seriesGroups.add(created)
                    grams.forEach { gram -> seriesIndex.getOrPut(gram) { mutableListOf() }.add(created) }
                }

                target.items += item.copy(
                    seriesKey = target.key,
                    seriesTitle = target.title,
                    seasonNumber = parsed.second,
                    episodeNumber = parsed.third
                )
            } else {
                val folderName = item.relativePath.replace('\\', '/').trim('/')
                    .substringAfterLast('/').ifBlank { "مقاطع غير مصنفة" }
                val key = "folder:${normalizeKey(folderName)}"
                pathTitles[key] = folderName
                pathGroups.getOrPut(key) { mutableListOf() }.add(item)
            }
        }

        val seriesFolders = seriesGroups.map { group ->
            val sorted = group.items.sortedWith(
                compareBy<VideoTrackEntity> { it.seasonNumber }
                    .thenBy { it.episodeNumber }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
            )
            Folder(
                key = group.key,
                title = group.title,
                items = sorted,
                latestModifiedSec = sorted.maxOfOrNull { it.dateModifiedSec } ?: 0L,
                episodeCount = sorted.count { it.episodeNumber >= 0 }
            )
        }

        val pathFolders = pathGroups.map { (key, files) ->
            val sorted = files.sortedWith(
                compareBy<VideoTrackEntity> { naturalNumber(it.title) ?: Int.MAX_VALUE }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
            )
            Folder(
                key = key,
                title = pathTitles[key] ?: "مقاطع غير مصنفة",
                items = sorted,
                latestModifiedSec = sorted.maxOfOrNull { it.dateModifiedSec } ?: 0L,
                episodeCount = 0
            )
        }

        return (seriesFolders + pathFolders).sortedWith(
            compareByDescending<Folder> { it.latestModifiedSec }
                .thenBy { it.title.lowercase(Locale.ROOT) }
        )
    }

    fun normalizeKey(value: String): String {
        val decomposed = Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace('ـ', ' ')
            .lowercase(Locale.ROOT)

        val arabicNormalized = buildString(decomposed.length) {
            decomposed.forEach { c ->
                append(when (c) {
                    'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                    'ى', 'ئ' -> 'ي'
                    'ؤ' -> 'و'
                    'ة' -> 'ه'
                    else -> c
                })
            }
        }
        return Normalizer.normalize(arabicNormalized, Normalizer.Form.NFKC)
            .replace(Regex("[^\\p{L}\\p{N}]"), "")
    }

    private fun cleanTitle(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFKC)
            .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
            .replace('ـ', ' ')
            .replace(Regex("[._-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun characterGrams(value: String): Set<String> =
        if (value.length < 3) value.map { it.toString() }.toSet()
        else value.windowed(3).toSet()

    private fun naturalNumber(value: String): Int? {
        val normalized = normalizeDigits(value)
        return Regex("(\\d{1,4})(?!.*\\d)").find(normalized)?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        val longest = maxOf(a.length, b.length)
        val shortest = minOf(a.length, b.length)
        if (shortest == 0 || longest == 0) return 0.0
        if (longest - shortest > longest * 0.30) return 0.0

        var previous = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val current = IntArray(b.length + 1)
            current[0] = i + 1
            for (j in b.indices) {
                val substitution = if (a[i] == b[j]) 0 else 1
                current[j + 1] = minOf(
                    current[j] + 1,
                    previous[j + 1] + 1,
                    previous[j] + substitution
                )
            }
            previous = current
        }
        return 1.0 - previous[b.length].toDouble() / longest.toDouble()
    }
}
