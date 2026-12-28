package eu.kanade.tachiyomi.extension.ja.asmrone

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ASMROneTest {
    @Test
    fun languageMatrix() {
        assertTrue(languageCompatible("zh", "zh-hans"))
        assertTrue(languageCompatible("zh-hans", "zh"))
        assertTrue(languageCompatible("zh", "zh-hant"))
        assertTrue(languageCompatible("zh-hant", "zh"))
        assertFalse(languageCompatible("zh-hans", "zh-hant"))
        assertFalse(languageCompatible("ja", "en"))
        assertTrue(languageCompatible("ja", "ja"))
        assertTrue(languageCompatible(null, "ja"))
    }

    private fun track(type: String, title: String?, hash: String?) = TrackDto(
        type = type, title = title, hash = hash, size = 10L, duration = 10.0,
        mediaStreamUrl = "https://example.com/m", mediaDownloadUrl = "https://example.com/m",
    )

    @Test
    fun chineseGenericFolderMatchesZhCnSubtitleAndSkipsBrokenAudio() {
        val folder = TrackDto(
            type = "folder", title = "中文", hash = null, size = null, duration = null,
            mediaStreamUrl = null, mediaDownloadUrl = null,
            children = listOf(
                track("audio", "track.mp3", "254160/1"),
                track("text", "track.zh-cn.lrc", "254160/2"),
                track("audio", "broken.mp3", null),
            ),
        )
        val chapters = listOf(folder).toChapters(1000L)
        assertEquals(1, chapters.size)
        val lyrics = chapters[0].memo["guixin.lyrics"]!!.jsonArray
        assertEquals(1, lyrics.size)
    }

    @Test
    fun detailOnlyMemoKeepsExistingFolders() {
        val work = WorkDto(
            id = 1L, title = "t", thumbnailCoverUrl = null, mainCoverUrl = null, circle = null,
            rateAverage = null, rateCount = null, downloadCount = null, release = null,
            duration = null, price = null, ageCategory = null, nsfw = null, sourceId = null, sourceUrl = null,
        )
        val oldFolders = buildJsonArray { add(buildJsonObject { put("items", 2) }) }
        val fallback = buildJsonObject { put("guixin.folders", oldFolders) }
        val memo = work.toSManga(null, fallbackMemo = fallback).memo
        assertNotNull(memo["guixin.folders"])
    }

    @Test
    fun routeParsingSupportsRjCaseAndApiLinks() {
        assertEquals(123L, parseWorkRouteId("https://www.asmr.one/work/RJ0123".toHttpUrl(), "https://api.asmr-100.com"))
        assertEquals(123L, parseWorkRouteId("https://asmr.one/work/rj0123".toHttpUrl(), "https://api.asmr-100.com"))
        assertEquals(123L, parseWorkRouteId("https://api.asmr-100.com/api/work/123".toHttpUrl(), "https://api.asmr-100.com"))
        assertNull(parseWorkRouteId("https://evil.example.com/work/123".toHttpUrl(), "https://api.asmr-100.com"))
        assertNull(parseWorkRouteId("https://www.asmr.one/work/abc".toHttpUrl(), "https://api.asmr-100.com"))
    }
}
