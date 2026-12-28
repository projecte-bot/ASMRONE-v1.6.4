package eu.kanade.tachiyomi.extension.ja.asmrone

import eu.kanade.tachiyomi.source.model.FilterList
import keiyoushi.annotation.Source
import keiyoushi.network.Fetch
import keiyoushi.network.fetch
import keiyoushi.network.get
import keiyoushi.network.post
import keiyoushi.source.KeiSource
import keiyoushi.source.model.MangasPage
import keiyoushi.source.model.Page
import keiyoushi.source.model.SChapter
import keiyoushi.source.model.SManga
import keiyoushi.source.model.SMangaUpdate
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.getLongOrNull
import keiyoushi.utils.parseAs
import keiyoushi.utils.toJsonRequestBody
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

@Source
abstract class ASMROne : KeiSource() {

    private val tracksTtlCache = ConcurrentHashMap<String, Pair<Long, List<TrackDto>>>()

    override fun getHomeUrl(): String = "https://www.asmr.one"

    override suspend fun getPopularMangaList(page: Int): MangasPage {
        val request = PopularRequest(keyword = "", page = page, pageSize = PAGE_SIZE)
        return client.post("$baseUrl/api/recommender/popular", Fetch.XHR, request.toJsonRequestBody())
            .parseAs<WorkListDto>()
            .toMangasPage(page)
    }

    override suspend fun getLatestMangaList(page: Int): MangasPage {
        val url = "$baseUrl/api/works".toHttpUrl().newBuilder()
            .addQueryParameter("order", "release")
            .addQueryParameter("sort", "desc")
            .addQueryParameter("page", page.toString())
            .addQueryParameter("pageSize", PAGE_SIZE.toString())
            .build()
        return client.get(url, Fetch.XHR).parseAs<WorkListDto>().toMangasPage(page)
    }

    override suspend fun getSearchMangaList(page: Int, query: String, filters: FilterList): MangasPage {
        val expression = buildSearchExpression(query, filters)
        val sort = filters.firstInstanceOrNull<SortFilter>() ?: SortFilter()
        val builder = if (expression.isBlank()) {
            "$baseUrl/api/search/".toHttpUrl().newBuilder()
        } else {
            "$baseUrl/api/search".toHttpUrl().newBuilder().addPathSegment(expression)
        }
        val url = builder
            .addQueryParameter("order", sort.order)
            .addQueryParameter("sort", if (sort.ascending) "asc" else "desc")
            .addQueryParameter("page", page.toString())
            .addQueryParameter("pageSize", PAGE_SIZE.toString())
            .addQueryParameter("includeTranslationWorks", "true")
            .build()
        return client.get(url, Fetch.XHR).parseAs<WorkListDto>().toMangasPage(page)
    }

    override suspend fun getMangaByUrl(url: HttpUrl): SManga? {
        val workId = parseWorkRouteId(url, baseUrl) ?: return null
        return fetchWork(workId.toString()).toSManga()
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean,
    ): SMangaUpdate {
        val tracksMutex = Mutex()
        var cachedTracks: List<TrackDto>? = null
        val releaseTimestamp = AtomicReference<Long?>(null)
        suspend fun getTracksOnce(): List<TrackDto> = tracksMutex.withLock {
            cachedTracks ?: fetchTracks(manga.url).also { cachedTracks = it }
        }
        return SMangaUpdate(
            manga = {
                if (fetchDetails) {
                    val work = fetchWork(manga.url)
                    releaseTimestamp.set(work.releaseTimestamp())
                    val tracks = if (fetchChapters) getTracksOnce() else null
                    work.toSManga(tracks, fallbackMemo = manga.memo)
                } else {
                    manga
                }
            },
            chapters = {
                if (fetchChapters) {
                    val tracks = getTracksOnce()
                    val timestamp = releaseTimestamp.get()
                        ?: manga.memo.getLongOrNull("release_timestamp")
                        ?: 0L
                    tracks.toChapters(timestamp)
                } else {
                    chapters
                }
            },
        )
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val workId = chapter.url.substringBefore('/')
        return listOf(
            Page(
                index = 0,
                imageUrl = "$baseUrl/api/cover/$workId.jpg?type=main",
                musicKey = chapter.url,
            ),
        )
    }

    override suspend fun getMusicRequest(page: Page): Request {
        val key = page.musicKey ?: throw IOException("Missing music key")
        val workId = key.substringBefore('/')
        val track = fetchTracksCached(workId).firstNotNullOfOrNull { it.findMedia(key) }
            ?: throw IOException("Media file not found: $key")
        val audioUrl = track.contentUrl() ?: throw IOException("Media URL not found: $key")
        return Request.Builder()
            .url(audioUrl)
            .headers(headers)
            .fetch(Fetch.MEDIA.from("${getHomeUrl()}/work/$workId"))
            .build()
    }

    override fun getMangaUrl(manga: SManga): String = "${getHomeUrl()}/work/${manga.url}"

    override fun getChapterUrl(chapter: SChapter): String {
        val workId = chapter.url.substringBefore('/')
        return "${getHomeUrl()}/work/$workId"
    }

    override fun getFilterList(data: JsonElement?): FilterList = filterList()

    private suspend fun fetchWork(id: String): WorkDto = client.get("$baseUrl/api/work/$id", Fetch.XHR).parseAs()

    private suspend fun fetchTracks(id: String): List<TrackDto> = client.get("$baseUrl/api/tracks/$id?v=2", Fetch.XHR).parseAs()

    private suspend fun fetchTracksCached(workId: String): List<TrackDto> {
        val now = android.os.SystemClock.elapsedRealtime()
        tracksTtlCache[workId]?.let { (expiresAt, tracks) ->
            if (now < expiresAt) return tracks
        }
        val tracks = fetchTracks(workId)
        if (tracks.isNotEmpty()) {
            if (tracksTtlCache.size >= 16 && !tracksTtlCache.containsKey(workId)) tracksTtlCache.clear()
            tracksTtlCache[workId] = now + 30_000L to tracks
        }
        return tracks
    }

    private fun buildSearchExpression(query: String, filters: FilterList): String = buildList {
        if (query.isNotBlank()) add(query.trim())
        filters.firstInstanceOrNull<TagFilter>()?.state?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(specialTerm("tag", it))
        }
        filters.firstInstanceOrNull<VoiceActorFilter>()?.state?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(specialTerm("va", it))
        }
        filters.firstInstanceOrNull<CircleFilter>()?.state?.trim()?.takeIf { it.isNotEmpty() }?.let {
            add(specialTerm("circle", it))
        }
        filters.firstInstanceOrNull<AgeFilter>()?.query?.let { add(specialTerm("age", it)) }
    }.joinToString(" ")

    private fun specialTerm(namespace: String, value: String): String = "\$$namespace:$value\$"
}

private const val PAGE_SIZE = 20

internal fun parseWorkRouteId(url: HttpUrl, baseUrl: String): Long? {
    val baseHost = baseUrl.toHttpUrlOrNull()?.host
    val allowed = setOfNotNull(baseHost, baseHost?.removePrefix("www."), "www.asmr.one", "asmr.one")
    if (url.host !in allowed) return null
    val segments = url.pathSegments
    val id = when {
        segments.firstOrNull() == "work" -> {
            val routeId = segments.getOrNull(1) ?: return null
            routeId.uppercase().removePrefix("RJ").toLongOrNull()
        }
        segments.size >= 3 && segments[0] == "api" && segments[1] == "work" -> segments[2].toLongOrNull()
        else -> null
    }
    return id?.takeIf { it > 0L }
}
