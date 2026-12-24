package com.nropvox

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.jsoup.nodes.Document
import java.net.URI
import java.util.Calendar

object XHamsterParser {
    data class Card(val title: String, val url: String, val poster: String?)
    data class Detail(
        val title: String,
        val poster: String?,
        val plot: String?,
        val media: List<Media>,
        val hlsMaster: String? = null,
        val minutes: Int? = null,
        val year: Int? = null,
        val tags: List<String> = emptyList(),
        val actors: List<String> = emptyList(),
        val related: List<Card> = emptyList(),
    )
    private const val BASE = "https://xhamster.com"
    private val mapper = ObjectMapper()

    private fun JsonNode.flag(key: String): Boolean = get(key)?.asBoolean() == true

    data class Media(val url: String, val quality: Int?)

    /**
     * The page's own data. The server renders only the first few cards of a list as HTML and leaves the rest as
     * empty skeletons, so lists, paging and metadata are read from here.
     */
    private fun initials(doc: Document): JsonNode? {
        val script = doc.selectFirst("script#initials-script")?.data() ?: return null
        val json = script.indexOf('{').takeIf { it >= 0 }?.let(script::substring) ?: return null
        return runCatching { mapper.readTree(json) }.getOrNull()
    }

    private fun JsonNode.text(key: String): String? = get(key)?.asText()?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

    private fun thumbs(list: JsonNode, base: String): List<Card> = list.mapNotNull { item ->
        Card(item.text("title") ?: return@mapNotNull null, absolute(item.text("pageURL") ?: return@mapNotNull null, base), item.text("thumbURL"))
    }.distinctBy { it.url }

    fun cards(doc: Document, base: String): List<Card> {
        val data = initials(doc)
        // Home and newest, then hd/4k/vr, then search.
        val fromData = listOf("/layoutPage/videoListProps", "/layoutPage/trendingVideoListProps", "/searchResult")
            .firstNotNullOfOrNull { path -> data?.at("$path/videoThumbProps")?.let { thumbs(it, base) }?.ifEmpty { null } }
        return fromData ?: doc.select(".video-thumb").mapNotNull { item ->
            val link = item.selectFirst("[data-role=thumb-link][href]") ?: return@mapNotNull null
            val title = link.attr("aria-label").ifBlank {
                item.selectFirst("img[alt]")?.attr("alt").orEmpty()
            }.trim()
            if (title.isBlank()) return@mapNotNull null
            val poster = item.selectFirst("img[src]")?.attr("src")?.takeIf { it.isNotBlank() }
            Card(title, absolute(link.attr("href"), base), poster)
        }.distinctBy { it.url }
    }

    fun hasNextPage(doc: Document, page: Int, base: String): Boolean {
        val data = initials(doc)
        val last = data?.at("/layoutPage/paginationProps/lastPageNumber")?.asInt()?.takeIf { it > 0 }
            ?: data?.at("/pagination/maxPages")?.asInt()?.takeIf { it > 0 }
        if (last != null) return last > page
        return doc.select("a[href]").any { link ->
            val path = runCatching { URI(absolute(link.attr("href"), base)).path.orEmpty() }.getOrDefault("")
            path.trim('/').toIntOrNull()?.let { it > page } == true
        }
    }

    // The player state lists one MP4 per quality ("144p" .. "720p") inside script data, with
    // slashes escaped as \/. The <video src> inside <noscript> only carries the 480p fallback.
    private val mp4Quality = Regex("""https://[^"\s\\<>]+?/(\d{3,4})p\.h264\.mp4""")

    // Multi-variant HLS master. Its variants are named "<height>p.<codec>.mp4.m3u8" next to it.
    private const val MASTER_SUFFIX = "_TPL_.av1.mp4.m3u8"
    private val hlsMasterUrl = Regex("""https://[^"\s\\<>]+?/_TPL_\.av1\.mp4\.m3u8""")
    private val resolutionHeight = Regex("""RESOLUTION=\d+x(\d+)""")

    fun detail(doc: Document): Detail? {
        val title = doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim()
            ?.takeIf { it.isNotBlank() } ?: return null
        val html = doc.html().replace("\\/", "/")
        val data = initials(doc)
        val tags = data?.at("/videoTagsComponent/tags")?.toList().orEmpty()
        val fromState = mp4Quality.findAll(html).map {
            Media(it.value, it.groupValues[1].toIntOrNull())
        }
        val fromVideoTag = doc.select("video[src]").mapNotNull { video ->
            val url = video.attr("src").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Media(url, Regex("(\\d+)p(?:\\.|$)").find(url)?.groupValues?.get(1)?.toIntOrNull())
        }
        val media = (fromState + fromVideoTag).distinctBy { it.quality ?: it.url }.sortedBy { it.quality ?: 0 }.toList()
        return Detail(
            title = title,
            poster = doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { null },
            plot = doc.selectFirst("meta[property=og:description]")?.attr("content")?.ifBlank { null },
            media = media,
            hlsMaster = hlsMasterUrl.find(html)?.value,
            minutes = data?.at("/videoModel/duration")?.asInt()?.let { (it + 30) / 60 }?.takeIf { it > 0 },
            year = data?.at("/videoModel/created")?.asLong()?.takeIf { it > 0 }
                ?.let { Calendar.getInstance().apply { timeInMillis = it * 1000 }.get(Calendar.YEAR) },
            tags = tags.filter { it.flag("isCategory") || it.flag("isTag") }.mapNotNull { it.text("name") },
            actors = tags.filter { it.flag("isPornstar") }.mapNotNull { it.text("name") },
            related = data?.at("/relatedVideosComponent/videoTabInitialData/videoListProps/videoThumbProps")?.let { thumbs(it, BASE) }.orEmpty(),
        )
    }

    /** Heights advertised by a master playlist, e.g. [144, 240, 480, 720, 1080, 2160]. */
    fun hlsHeights(master: String): List<Int> =
        resolutionHeight.findAll(master).mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().toList()

    /** H.264 MPEG-TS variant: the form the phone's decoder is most likely to handle. */
    fun h264Variant(master: String, height: Int): String =
        master.replace(MASTER_SUFFIX, "${height}p.h264.mp4.m3u8")

    /** AV1 fMP4 variant, used only when the H.264 one is missing. */
    fun av1Variant(master: String, height: Int): String =
        master.replace("_TPL_", "${height}p")

    private fun absolute(path: String, base: String): String =
        runCatching { URI(base).resolve(path).toString() }.getOrDefault(path)
}
