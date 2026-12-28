package eu.kanade.tachiyomi.extension.ja.asmrone

import keiyoushi.source.model.MangasPage
import keiyoushi.source.model.SChapter
import keiyoushi.source.model.SManga
import keiyoushi.utils.MarkdownDescription
import keiyoushi.utils.tryParseDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.format.DateTimeFormatter

private val RELEASE_DATE_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE
private val LYRIC_EXTENSIONS = listOf(".lrc", ".vtt", ".srt", ".ass", ".ssa")
private val AUDIO_EXTENSIONS = listOf(
    ".mp3", ".wav", ".wave", ".m4a", ".m4b", ".mp4", ".aac", ".flac", ".ogg", ".oga", ".opus",
    ".weba", ".aif", ".aiff", ".wma", ".amr", ".mka", ".webm",
)
private val LANGUAGE_ALIASES = mapOf(
    "zh-hans" to "zh-hans", "zh-cn" to "zh-hans", "chs" to "zh-hans", "sc" to "zh-hans",
    "cn" to "zh-hans", "simplified" to "zh-hans",
    "zh-hant" to "zh-hant", "zh-tw" to "zh-hant", "cht" to "zh-hant", "tc" to "zh-hant",
    "tw" to "zh-hant", "traditional" to "zh-hant",
    "ja-jp" to "ja", "japanese" to "ja", "jpn" to "ja", "jp" to "ja", "ja" to "ja",
    "en-us" to "en", "en-gb" to "en", "english" to "en", "eng" to "en", "en" to "en",
    "ko-kr" to "ko", "korean" to "ko", "kor" to "ko", "kr" to "ko", "ko" to "ko",
    "zh" to "zh", "zho" to "zh", "chi" to "zh", "chinese" to "zh",
)

@Serializable
class PopularRequest(
    private val keyword: String,
    private val page: Int,
    private val pageSize: Int,
)

@Serializable
class WorkListDto(
    private val works: List<WorkDto>,
    private val pagination: PaginationDto,
) {
    fun toMangasPage(page: Int) = MangasPage(
        mangas = works.map { it.toSManga() },
        hasNextPage = pagination.hasNextPage(page),
    )
}

@Serializable
class PaginationDto(
    private val pageSize: Int,
    private val totalCount: Int,
) {
    fun hasNextPage(page: Int): Boolean = page * pageSize < totalCount
}

@Serializable
class WorkDto(
    private val id: Long,
    private val title: String,
    private val thumbnailCoverUrl: String?,
    private val mainCoverUrl: String?,
    private val circle: CircleDto?,
    private val vas: List<VaDto> = emptyList(),
    private val tags: List<TagDto> = emptyList(),
    @SerialName("rate_average_2dp") private val rateAverage: Double?,
    @SerialName("rate_count") private val rateCount: Int?,
    @SerialName("dl_count") private val downloadCount: Int?,
    private val release: String?,
    private val duration: Double?,
    private val price: Int?,
    @SerialName("age_category_string") private val ageCategory: String?,
    private val nsfw: Boolean?,
    @SerialName("source_id") private val sourceId: String?,
    @SerialName("source_url") private val sourceUrl: String?,
) {
    fun toSManga(tracks: List<TrackDto>? = null, fallbackMemo: JsonObject? = null): SManga {
        val voiceActors = vas.map { it.name }.filter { it.isNotBlank() }.distinct()
        val ageLabel = ageLabel()
        val localizedTags = tags.mapNotNull { it.localizedName() }.distinct()
        val description = MarkdownDescription.Builder()
            .field("Circle", circle?.name)
            .field("Voice actors", voiceActors)
            .field("Release date", release)
            .field("Duration", duration?.takeIf { it > 0 }?.let(::formatDuration))
            .field("Price", price?.let { "$it JPY" })
            .field("Downloads", downloadCount?.toString())
            .field("Age rating", ageLabel)
            .field("Source ID", sourceId)
            .field("Source URL", sourceUrl)
            .build()

        return SManga(
            url = id.toString(),
            title = title,
            thumbnailUrl = thumbnailCoverUrl ?: mainCoverUrl,
            author = circle?.name,
            artist = voiceActors.joinToString().takeIf { it.isNotBlank() },
            description = description,
            genres = (localizedTags + listOfNotNull(ageLabel)).distinct(),
            status = SManga.Status.COMPLETED,
            contentRating = contentType(),
            rating = if ((rateCount ?: 0) > 0) {
                SManga.Rating.of(rateAverage?.takeIf { it > 0 }, max = 5, votes = rateCount)
            } else {
                null
            },
            externalLinks = listOfNotNull(
                sourceUrl?.takeIf { it.isNotBlank() }?.let {
                    SManga.ExternalLink(label = "Original source", url = it)
                },
            ),
            memo = buildJsonObject {
                val timestamp = releaseTimestamp()
                if (timestamp > 0) put("release_timestamp", timestamp)
                put("guixin.kind", "asmr")
                put("guixin.circle", circle?.name.orEmpty())
                (mainCoverUrl ?: thumbnailCoverUrl)?.takeIf { it.isNotBlank() }?.let {
                    put("guixin.cover_url", it)
                }
                put(
                    "guixin.voice_actors",
                    buildJsonArray {
                        voiceActors.forEach { add(it) }
                    },
                )
                put(
                    "guixin.tags",
                    buildJsonArray {
                        localizedTags.forEach { add(it) }
                    },
                )
                val folders = tracks?.folderSummaries().orEmpty()
                if (folders.isNotEmpty()) {
                    put(
                        "guixin.folders",
                        buildJsonArray {
                            folders.forEach { folder ->
                                add(
                                    buildJsonObject {
                                        put("path", buildJsonArray { folder.path.forEach { add(it) } })
                                        put("items", folder.items)
                                        put("audio", folder.audio)
                                        put("lyrics", folder.lyrics)
                                        if (folder.duration > 0) put("duration", folder.duration)
                                    },
                                )
                            }
                        },
                    )
                } else if (tracks == null) {
                    fallbackMemo?.get("guixin.folders")?.let { put("guixin.folders", it) }
                }
            },
        )
    }

    fun releaseTimestamp(): Long = RELEASE_DATE_FORMAT.tryParseDate(release)

    private fun ageLabel(): String? = when (ageCategory?.lowercase()) {
        "general" -> "General"
        "r15" -> "R15"
        "adult" -> "Adult"
        else -> null
    }

    private fun contentType(): SManga.ContentRating? = when (ageCategory?.lowercase()) {
        "general" -> SManga.ContentRating.Everyone
        "r15" -> SManga.ContentRating.Mature
        "adult" -> SManga.ContentRating.Adults
        else -> if (nsfw == true) SManga.ContentRating.Adults else null
    }
}

@Serializable
class CircleDto(
    val name: String,
)

@Serializable
class VaDto(
    val name: String,
)

@Serializable
class TagDto(
    private val name: String?,
    private val i18n: Map<String, LocalizedTagNameDto> = emptyMap(),
) {
    fun localizedName(): String? = i18n["ja-jp"]?.name
        ?: name
        ?: i18n["en-us"]?.name
        ?: i18n["zh-cn"]?.name
}

@Serializable
class LocalizedTagNameDto(
    val name: String?,
)

@Serializable
class TrackDto(
    private val type: String,
    private val title: String?,
    private val hash: String?,
    private val size: Long?,
    private val duration: Double?,
    private val mediaStreamUrl: String?,
    private val mediaDownloadUrl: String?,
    private val children: List<TrackDto> = emptyList(),
) {
    internal fun sourceFiles(): List<SourceFile> = buildList {
        collectSourceFiles(emptyList(), this)
    }

    fun findMedia(key: String): TrackDto? {
        if (type != "folder" && hash == key) return this
        return children.firstNotNullOfOrNull { it.findMedia(key) }
    }

    fun audioUrl(): String? = mediaStreamUrl?.takeIf { it.isNotBlank() }
        ?: mediaDownloadUrl?.takeIf { it.isNotBlank() }

    fun fileUrl(): String? = mediaDownloadUrl?.takeIf { it.isNotBlank() }
        ?: mediaStreamUrl?.takeIf { it.isNotBlank() }

    fun contentUrl(): String? = if (type == "audio") audioUrl() else fileUrl()

    /** 把根层节点当成作品根的子项：顶层文件夹自身也要进入统计（含只有图片/文本的目录）。 */
    internal fun collectTopLevelSummaries(out: MutableList<FolderSummary>) {
        if (type == "folder") {
            val folderPath = title?.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList()
            collectFolderSummaries(folderPath, out)
        }
    }

    private fun collectFolderSummaries(path: List<String>, out: MutableList<FolderSummary>): FolderTotals {
        val total = FolderTotals()
        for (child in children) {
            when (child.type) {
                "folder" -> {
                    val folderPath = child.title?.takeIf { it.isNotBlank() }?.let { path + it } ?: path
                    total.add(child.collectFolderSummaries(folderPath, out))
                }
                "audio" -> {
                    total.items++
                    total.audio++
                    total.duration += child.duration?.takeIf { it > 0 } ?: 0.0
                }
                "text" -> {
                    total.items++
                    val name = child.title.orEmpty()
                    if (LYRIC_EXTENSIONS.any { name.endsWith(it, ignoreCase = true) }) total.lyrics++
                }
                else -> total.items++
            }
        }
        if (path.isNotEmpty()) {
            out += FolderSummary(path, total.items, total.audio, total.lyrics, total.duration)
        }
        return total
    }

    private fun collectSourceFiles(path: List<String>, result: MutableList<SourceFile>) {
        when (type) {
            "folder" -> {
                val folderPath = title?.takeIf { it.isNotBlank() }?.let { path + it } ?: path
                children.forEach { it.collectSourceFiles(folderPath, result) }
            }
            "audio" -> {
                val key = hash?.takeIf { it.isNotBlank() } ?: return
                val trackTitle = title?.takeIf { it.isNotBlank() } ?: return
                result += SourceFile("audio", key, trackTitle, path, size, duration)
            }
            "text" -> {
                val key = hash
                val name = title
                if (!key.isNullOrBlank() && !name.isNullOrBlank() && LYRIC_EXTENSIONS.any { name.endsWith(it, ignoreCase = true) }) {
                    result += SourceFile("lyrics", key, name, path, size, duration)
                }
            }
            else -> Unit
        }
    }
}

internal class SourceFile(
    val kind: String,
    val key: String,
    val title: String,
    val path: List<String>,
    val size: Long?,
    val duration: Double?,
)

internal class FolderSummary(
    val path: List<String>,
    val items: Int,
    val audio: Int,
    val lyrics: Int,
    val duration: Double,
)

private class FolderTotals {
    var items: Int = 0
    var audio: Int = 0
    var lyrics: Int = 0
    var duration: Double = 0.0

    fun add(other: FolderTotals) {
        items += other.items
        audio += other.audio
        lyrics += other.lyrics
        duration += other.duration
    }
}

/** 作品根目录的完整文件夹统计（按站点目录顺序；含无音频目录）。 */
internal fun List<TrackDto>.folderSummaries(): List<FolderSummary> = buildList {
    this@folderSummaries.forEach { node -> node.collectTopLevelSummaries(this) }
}

/**
 * 站点字幕常见命名并不只是 `track.lrc`：
 *  - `track.mp3.vtt` / `track.wav.vtt`（音频全名 + 字幕扩展名，网站预览字幕的常见形式）
 *  - `track.ja.lrc` / `track.zh-cn.srt`（语言标签 + 字幕扩展名）
 * 并可能存在同名多种格式（VTT + LRC + SRT）。
 * 这里在比较歌名时循环剥掉字幕扩展名、语言标签、音频扩展名，只留下稳定的作品曲目名。
 */
private class NameStem(val stem: String, val language: String?)

/** 拆出“曲名主体”与尾部语言标签（.ja / _en / zh-CN 等），语言标签保留用于避免跨语言串配。 */
private fun splitNameStem(title: String): NameStem {
    var value = title.trim().lowercase()
    var detected: String? = null
    var changed = true
    while (changed) {
        changed = false
        val lyricExt = LYRIC_EXTENSIONS.firstOrNull { value.endsWith(it) }
        if (lyricExt != null) {
            value = value.removeSuffix(lyricExt)
            changed = true
            continue
        }
        val audioExt = AUDIO_EXTENSIONS.firstOrNull { value.endsWith(it) }
        if (audioExt != null) {
            value = value.removeSuffix(audioExt)
            changed = true
            continue
        }
        var matchedLanguage = false
        for ((alias, canonical) in LANGUAGE_ALIASES.entries.sortedByDescending { it.key.length }) {
            for (sep in listOf(".", "_", "-", " ")) {
                val suffix = sep + alias
                if (value.endsWith(suffix) && value.length > suffix.length) {
                    value = value.dropLast(suffix.length).trim()
                    if (detected == null) detected = canonical
                    changed = true
                    matchedLanguage = true
                    break
                }
            }
            if (matchedLanguage) break
        }
    }
    return NameStem(value.trim(), detected)
}

private fun mediaStem(title: String): String = splitNameStem(title).stem

private fun languageFromName(title: String): String? = splitNameStem(title).language

/** 目录名中的语言：日本語/英語/繁體/简体/한국어 等；仅用于提示语言，不参与歌名比较。 */
private fun languageFromPath(path: List<String>): String? {
    for (raw in path.asReversed()) {
        val s = raw.trim().lowercase()
        LANGUAGE_ALIASES[s]?.let { return it }
        when {
            s.contains("繁體") || s.contains("繁体") || s.contains("traditional") ||
                s.contains("zh-tw") || s.contains("zh-hant") -> return "zh-hant"
            s.contains("簡体") || s.contains("简体") || s.contains("簡體") || s.contains("simplified") ||
                s.contains("zh-cn") || s.contains("zh-hans") -> return "zh-hans"
            s.contains("日本語") || s.contains("japanese") -> return "ja"
            s.contains("英語") || s.contains("english") -> return "en"
            s.contains("한국어") || s.contains("korean") -> return "ko"
            s.contains("中文") || s.contains("chinese") -> return "zh"
        }
    }
    return null
}

private fun languageOf(title: String, path: List<String>): String? = languageFromName(title) ?: languageFromPath(path)

private fun lyricMatchesAudio(audio: SourceFile, lyric: SourceFile): Boolean {
    val audioStem = mediaStem(audio.title)
    val lyricStem = mediaStem(lyric.title)
    return audioStem.isNotEmpty() && audioStem == lyricStem
}

internal fun languageCompatible(audioLanguage: String?, lyricLanguage: String?): Boolean {
    if (audioLanguage == null || lyricLanguage == null || audioLanguage == lyricLanguage) return true
    return (audioLanguage == "zh" && (lyricLanguage == "zh-hans" || lyricLanguage == "zh-hant")) ||
        (lyricLanguage == "zh" && (audioLanguage == "zh-hans" || audioLanguage == "zh-hant"))
}

internal fun List<TrackDto>.toChapters(releaseTimestamp: Long): List<SChapter> {
    val files = flatMap { it.sourceFiles() }
    val audio = files.filter { it.kind == "audio" }
    val lyrics = files.filter { it.kind == "lyrics" }
    val audioCountByFolder = audio.groupingBy { it.path }.eachCount()
    val audioLanguages = audio.map { languageOf(it.title, it.path) }
    val attached = List(audio.size) { LinkedHashMap<String, SourceFile>() }
    for (lyric in lyrics) {
        val lyricLanguage = languageOf(lyric.title, lyric.path)
        fun isCompatible(audioIndex: Int): Boolean = languageCompatible(audioLanguages[audioIndex], lyricLanguage)
        // 先同目录精确匹配；再看同一语言/版本父目录下的翻译字幕目录（如 02英語/04：LyRiCs…）；
        // 最后全局按曲名匹配（如 05：特典/07：LyRiCs字幕数据 或 多言語対応/…/字幕与歌词文件）。
        var hits = audio.withIndex().filter { (index, track) ->
            isCompatible(index) && track.path == lyric.path && lyricMatchesAudio(track, lyric)
        }
        if (hits.isEmpty() && lyric.path.isNotEmpty()) {
            val parent = lyric.path.dropLast(1)
            hits = audio.withIndex().filter { (index, track) ->
                isCompatible(index) && track.path.dropLast(1) == parent && lyricMatchesAudio(track, lyric)
            }
        }
        if (hits.isEmpty()) {
            hits = audio.withIndex().filter { (index, track) ->
                isCompatible(index) && lyricMatchesAudio(track, lyric)
            }
        }
        if (hits.isEmpty() && audioCountByFolder[lyric.path] == 1) {
            hits = audio.withIndex().filter { (index, track) ->
                isCompatible(index) && track.path == lyric.path
            }
        }
        for (hit in hits) {
            attached[hit.index][lyric.key] = lyric
        }
    }
    return audio.mapIndexed { index, track ->
        val attachedLyrics = attached[index].values.toList()
        SChapter(
            url = track.key,
            name = track.title,
            dateUpload = releaseTimestamp,
            hasMusic = true,
            memo = buildJsonObject {
                put("guixin.kind", "audio")
                put("guixin.path", buildJsonArray { track.path.forEach { add(it) } })
                track.duration?.takeIf { it > 0 }?.let { put("guixin.duration", it) }
                track.size?.let { put("guixin.size", it) }
                put(
                    "guixin.lyrics",
                    buildJsonArray {
                        attachedLyrics.forEach { lyric ->
                            add(
                                buildJsonObject {
                                    put("title", lyric.title)
                                    put("hash", lyric.key)
                                    lyric.size?.let { put("size", it) }
                                },
                            )
                        }
                    },
                )
            },
        )
    }
}

internal fun formatDuration(seconds: Double): String {
    val totalSeconds = seconds.toLong().coerceAtLeast(0)
    val hours = totalSeconds / 3600
    val minutes = totalSeconds % 3600 / 60
    val secs = totalSeconds % 60
    fun Long.twoDigits() = toString().padStart(2, '0')
    return if (hours > 0) {
        "$hours:${minutes.twoDigits()}:${secs.twoDigits()}"
    } else {
        "${minutes.twoDigits()}:${secs.twoDigits()}"
    }
}
