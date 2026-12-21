package com.naghambest.hd.video.data

import java.text.Normalizer
import java.util.Locale

/** Pure name parser. It never renames or moves the original media files. */
object VideoGrouping {
    data class ParsedName(
        val seriesKey: String,
        val seriesTitle: String,
        val season: Int,
        val episode: Int
    )

    data class Folder(
        val key: String,
        val title: String,
        val items: List<VideoTrackEntity>,
        val latestModifiedSec: Long
    )

    private val seasonEpisode = Regex("(?i)\\bS(\\d{1,2})[ ._-]*E(\\d{1,4})\\b")
    private val xSeasonEpisode = Regex("(?i)\\b(\\d{1,2})\\s*[x×]\\s*(\\d{1,4})\\b")
    private val episodeWords = Regex("(?i)(?:episode|epis|ep|bölüm|bolum|الحلقة|الحلقه|حلقة|حلقه|ح)(?:\\s*(?:رقم|no\\.?))?\\s*[._ -]*0*(\\d{1,4})\\b")
    private val arabicOrdinalEpisode = Regex("(?:الحلقة|الحلقه|حلقة|حلقه)\\s*(?:رقم\\s*)?(الأولى|الاولى|الأول|الاول|الثانية|الثاني|الثالثة|الثالث|الرابعة|الرابع|الخامسة|الخامس|السادسة|السادس|السابعة|السابع|الثامنة|الثامن|التاسعة|التاسع|العاشرة|العاشر)(?!\\p{L})")
    private val seasonWords = Regex("(?i)(?:season|sezon|part|الموسم|موسم|الجزء|جزء)\\s*[._ -]*0*(\\d{1,2})\\b")
    private val seasonOrdinalWords = Regex("(?i)(?:season|part|الموسم|موسم|الجزء|جزء)\\s*(الأولى|الاولى|الأول|الاول|الثانية|الثاني|الثالثة|الثالث|الرابعة|الرابع|الخامسة|الخامس|السادسة|السادس|السابعة|السابع|الثامنة|الثامن|التاسعة|التاسع|العاشرة|العاشر)(?!\\p{L})")
    private val trailingNumber = Regex("(?:^|[\\s._-])0*(\\d{1,3})$")

    fun normalizeDigits(input: String): String = buildString(input.length) {
        input.forEach { ch ->
            append(
                when (ch) {
                    in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                    in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
                    else -> ch
                }
            )
        }
    }

    fun parse(fileTitle: String): ParsedName {
        val normalizedDigits = normalizeDigits(fileTitle.substringBeforeLast('.', fileTitle)).trim()
        var remainder = normalizedDigits
        var season = 0
        var episode = -1

        seasonEpisode.find(remainder)?.let { match ->
            season = match.groupValues[1].toIntOrNull() ?: 0
            episode = match.groupValues[2].toIntOrNull() ?: -1
            remainder = remainder.removeRange(match.range)
        }
        if (episode < 0) {
            xSeasonEpisode.find(remainder)?.let { match ->
                season = match.groupValues[1].toIntOrNull() ?: 0
                episode = match.groupValues[2].toIntOrNull() ?: -1
                remainder = remainder.removeRange(match.range)
            }
        }

        if (episode < 0) {
            episodeWords.find(remainder)?.let { match ->
                episode = match.groupValues[1].toIntOrNull() ?: -1
                remainder = remainder.removeRange(match.range)
            }
        }

        if (episode < 0) {
            arabicOrdinalEpisode.find(remainder)?.let { match ->
                episode = ordinalNumber(match.groupValues[1])
                remainder = remainder.removeRange(match.range)
            }
        }

        seasonWords.find(remainder)?.let { match ->
            if (season == 0) season = match.groupValues[1].toIntOrNull() ?: 0
            remainder = remainder.removeRange(match.range)
        }
        if (season == 0) {
            seasonOrdinalWords.find(remainder)?.let { match ->
                season = ordinalNumber(match.groupValues[1])
                remainder = remainder.removeRange(match.range)
            }
        }

        // Many Arabic/foreign uploads end with only a number (e.g. "مسلسل عثمان ١٢").
        // Use this conservative fallback only when no explicit episode token was found.
        if (episode < 0) {
            val match = trailingNumber.find(remainder)
            val candidate = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (candidate != null && candidate in 1..999 && remainder.length - match.value.length >= 3) {
                episode = candidate
                remainder = remainder.removeRange(match.range)
            }
        }

        val cleanTitle = cleanTitle(remainder)
        val key = normalizeKey(cleanTitle)
        // Keep the candidate key for a title-only episode, but buildFolders only
        // trusts it when at least one numbered episode confirms that series.
        return if (key.length >= 3) ParsedName(key, cleanTitle, season, episode)
        else ParsedName("", cleanTitle, season, episode)
    }

    private fun ordinalNumber(value: String): Int = when (value) {
        "الأولى", "الاولى", "الأول", "الاول" -> 1
        "الثانية", "الثاني" -> 2
        "الثالثة", "الثالث" -> 3
        "الرابعة", "الرابع" -> 4
        "الخامسة", "الخامس" -> 5
        "السادسة", "السادس" -> 6
        "السابعة", "السابع" -> 7
        "الثامنة", "الثامن" -> 8
        "التاسعة", "التاسع" -> 9
        "العاشرة", "العاشر" -> 10
        else -> -1
    }

    private fun cleanTitle(value: String): String {
        return value
            .replace(Regex("(?i)\\b(480p|720p|1080p|2160p|4k|web[- ]?dl|bluray|x264|x265|hevc)\\b"), " ")
            .replace(Regex("(?i)^\\s*(?:مسلسل|series|tv\\s+series)\\s+"), " ")
            .replace(Regex("(?i)\\s+(?:مترجم|مدبلج|ترجمة)$"), " ")
            .replace(Regex("[\\[\\](){},.!]+"), " ")
            .replace(Regex("[_ .-]+"), " ")
            .trim()
    }

    private fun normalizeKey(value: String): String {
        val noMarks = Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
        val key = noMarks
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
        val compact = key.replace(" ", "")
        return when {
            key.contains("المؤسس عثمان") || key == "عثمان" ||
                compact.contains("kurulusosman") || compact == "osmanghazi" ||
                compact.contains("founderosman") -> "عثمان"
            key.contains("وادي الذئاب") || key.contains("مراد علمدار") ||
                compact in setOf(
                    "muratalemdar",
                    "muradalemdar",
                    "polatalemdar",
                    "valleyofthewolves",
                    "valleyofwolves",
                    "kurtlarvadisi"
                ) -> "مراد علمدار"
            else -> key
        }
    }

    fun buildFolders(source: List<VideoTrackEntity>): List<Folder> {
        if (source.isEmpty()) return emptyList()
        val folders = LinkedHashMap<String, MutableList<VideoTrackEntity>>()
        val titles = HashMap<String, String>()
        val confirmedSeries = source.asSequence()
            .filter { it.episodeNumber >= 0 && it.seriesKey.isNotBlank() }
            .map { it.seriesKey }
            .toHashSet()

        source.forEach { item ->
            val key: String
            val title: String
            if (item.seriesKey.isNotBlank() && item.seriesKey in confirmedSeries) {
                key = "series:${item.seriesKey}"
                title = item.seriesTitle.ifBlank { item.title }
            } else {
                // Never mirror phone storage folders (SnapTube, Share, Download, etc.) in this virtual library.
                // Unclassified videos remain in one app-only group; source files are never moved or renamed.
                key = "other:unclassified"
                title = "مقاطع أخرى"
            }
            folders.getOrPut(key) { mutableListOf() }.add(item)
            titles.putIfAbsent(key, title)
        }

        return folders.map { (key, values) ->
            val ordered = if (key.startsWith("series:")) {
                values.sortedWith(
                    compareBy<VideoTrackEntity> { it.seasonNumber }
                        .thenBy { if (it.episodeNumber < 0) Int.MAX_VALUE else it.episodeNumber }
                        .thenByDescending { it.dateModifiedSec }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
                )
            } else values.sortedByDescending { it.dateModifiedSec }
            Folder(key, titles[key] ?: "مقاطع أخرى", ordered, values.maxOfOrNull { it.dateModifiedSec } ?: 0L)
        }.sortedWith(compareByDescending<Folder> { it.latestModifiedSec }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    }
}
