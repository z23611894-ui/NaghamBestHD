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

    private val patterns = listOf(
        Regex("(?i)^(.*?)[ ._\\-]+S(\\d{1,2})[ ._\\-]*E(\\d{1,3}).*$"),
        Regex("(?i)^(.*?)[ ._\\-]+(\\d{1,2})x(\\d{1,3}).*$"),
        Regex("(?i)^(.*?)\\bSeason[ ._\\-]*(\\d{1,2})[ ._\\-]*Episode[ ._\\-]*(\\d{1,3}).*$")
    )

    fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { c -> append(when (c) {
            in '٠'..'٩' -> '0' + (c - '٠')
            in '۰'..'۹' -> '0' + (c - '۰')
            else -> c
        }) }
    }

    fun buildFolders(source: List<VideoTrackEntity>): List<Folder> {
        val grouped = linkedMapOf<String, MutableList<VideoTrackEntity>>()
        val titles = hashMapOf<String, String>()
        source.filterNot { it.isTrashed }.forEach { item ->
            val parsed = parse(item.title)
            val key: String
            val title: String
            if (parsed != null) {
                key = "series:${normalizeKey(parsed.first)}"
                title = parsed.first
            } else {
                val path = item.relativePath.trim('/').substringAfterLast('/').ifBlank { "مقاطع أخرى" }
                key = "folder:${normalizeKey(path)}"
                title = path
            }
            titles[key] = title
            grouped.getOrPut(key) { mutableListOf() }.add(
                if (parsed != null) item.copy(seriesKey = key, seriesTitle = title,
                    seasonNumber = parsed.second, episodeNumber = parsed.third) else item
            )
        }
        return grouped.map { (key, files) ->
            val sorted = files.sortedByDescending { it.dateModifiedSec }
            Folder(key, titles[key] ?: "مقاطع أخرى", sorted,
                files.maxOfOrNull { it.dateModifiedSec } ?: 0L,
                files.count { it.episodeNumber >= 0 })
        }.sortedWith(compareByDescending<Folder> { it.latestModifiedSec }.thenBy { it.title.lowercase(Locale.ROOT) })
    }

    private fun parse(raw: String): Triple<String, Int, Int>? {
        val name = normalizeDigits(raw.substringBeforeLast('.', raw)).trim()
        patterns.forEach { regex ->
            val m = regex.matchEntire(name) ?: return@forEach
            val title = cleanTitle(m.groupValues[1])
            val season = m.groupValues[2].toIntOrNull() ?: return@forEach
            val episode = m.groupValues[3].toIntOrNull() ?: return@forEach
            if (title.length >= 2) return Triple(title, season, episode)
        }
        // Conservative support for split files such as Movie_01, Movie_part02 or Movie (03).
        val numbered = Regex("(?i)^(.*?)[ ._-]+(?:part[ ._-]*)?\\(?([0-9]{1,2})\\)?$").matchEntire(name)
        if (numbered != null) {
            val title = cleanTitle(numbered.groupValues[1])
            val episode = numbered.groupValues[2].toIntOrNull()
            if (title.length >= 4 && episode != null) return Triple(title, 0, episode)
        }
        return null
    }

    private fun cleanTitle(value: String): String = value
        .replace(Regex("[._-]+"), " ").replace(Regex("\\s+"), " ").trim()

    private fun normalizeKey(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+"), "")
}
