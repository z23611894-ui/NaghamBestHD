package com.naghambest.hd.video.data

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoGroupingTest {
    @Test
    fun arabicAndEnglishMuradNamesShareOneSeriesKey() {
        val english = VideoGrouping.parse("Murat Alemdar - Episode 07.mp4")
        val arabic = VideoGrouping.parse("مراد علمدار - الحلقة ٠٨.mp4")
        assertEquals("مراد علمدار", english.seriesKey)
        assertEquals(7, english.episode)
        assertEquals(english.seriesKey, arabic.seriesKey)
        assertEquals(8, arabic.episode)
    }

    @Test
    fun valleyOfTheWolvesAliasAndTrailingEpisodeAreRecognized() {
        val parsed = VideoGrouping.parse("Valley of the Wolves - 12.mp4")
        assertEquals("مراد علمدار", parsed.seriesKey)
        assertEquals(12, parsed.episode)
    }

    @Test
    fun kurulusOsmanSeasonAndEpisodeAreRecognized() {
        val parsed = VideoGrouping.parse("Kurulus Osman S02E007 1080p.mp4")
        assertEquals("عثمان", parsed.seriesKey)
        assertEquals(2, parsed.season)
        assertEquals(7, parsed.episode)
    }

    @Test
    fun foldersSortEpisodesNumericallyRatherThanByDate() {
        fun item(name: String, uri: String, modified: Long): VideoTrackEntity {
            val parsed = VideoGrouping.parse(name)
            return VideoTrackEntity(
                uri = uri,
                title = name,
                mimeType = "video/mp4",
                durationMs = 60_000L,
                sizeBytes = 100L,
                dateAddedSec = modified,
                dateModifiedSec = modified,
                relativePath = "",
                seriesKey = parsed.seriesKey,
                seriesTitle = parsed.seriesTitle,
                seasonNumber = parsed.season,
                episodeNumber = parsed.episode
            )
        }
        val folders = VideoGrouping.buildFolders(listOf(
            item("مراد علمدار الحلقة ١٠", "a", 10),
            item("Murat Alemdar Episode 2", "b", 30),
            item("Murat Alemdar Episode 1", "c", 20)
        ))
        val episodeOrder = folders.single().items.map { it.episodeNumber }
        assertEquals(listOf(1, 2, 10), episodeOrder)
    }

    @Test
    fun turkishSeriesAndEpisodeLabelsAreRecognized() {
        val parsed = VideoGrouping.parse("Kurtlar Vadisi Bölüm 12.mp4")
        assertEquals("مراد علمدار", parsed.seriesKey)
        assertEquals(12, parsed.episode)
    }

    @Test
    fun unclassifiedVideosNeverExposePhoneFolderNames() {
        fun item(name: String, uri: String, modified: Long, path: String): VideoTrackEntity {
            val parsed = VideoGrouping.parse(name)
            return VideoTrackEntity(
                uri = uri, title = name, mimeType = "video/mp4", durationMs = 60_000L,
                sizeBytes = 100L, dateAddedSec = modified, dateModifiedSec = modified,
                relativePath = path, seriesKey = parsed.seriesKey, seriesTitle = parsed.seriesTitle,
                seasonNumber = parsed.season, episodeNumber = parsed.episode
            )
        }
        val folders = VideoGrouping.buildFolders(listOf(
            item("random_clip_a.mp4", "a", 10, "Movies/SnapTube/"),
            item("birthday_clip.mp4", "b", 20, "Download/Share/")
        ))
        assertEquals(1, folders.size)
        assertEquals("مقاطع أخرى", folders.single().title)
        assertEquals(setOf("a", "b"), folders.single().items.map { it.uri }.toSet())
    }

}
