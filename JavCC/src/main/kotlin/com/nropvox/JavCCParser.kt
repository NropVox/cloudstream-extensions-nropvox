package com.nropvox

import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLEncoder
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

internal data class JavCCCard(val url: String, val title: String, val poster: String?)

internal data class JavCCDetail(
    val title: String,
    val poster: String?,
    val plot: String?,
    val year: Int?,
    val minutes: Int?,
    val actors: List<String>,
    val tags: List<String>,
    val related: List<JavCCCard>,
)

/** HTML of javcc.me (WordPress theme `retrotube`) and of its x.videplay.us embed pages. */
internal object JavCCParser {
    private val defaultUrlRegex = Regex("""defaultUrl\s*=\s*["']([^"']+)["']""")
    private val base64BlobRegex = Regex("""base64,([A-Za-z0-9+/=]{16,})""")
    private val masterRegex = Regex("""<iframe[^>]*\bsrc="(https?://[^"\s]+-master\.m3u8/[^"\s]+)"""")
    private val resolutionRegex = Regex("""RESOLUTION=\d+x(\d+)""")
    private val dateRegex = Regex("""Date:\s*[A-Za-z]+\s+\d{1,2},\s*(\d{4})""")
    private val durationRegex = Regex("""Duration:\s*(?:(\d+):)?(\d+):(\d+)""")

    /** `?filter=latest` page 3 → `…/page/3?filter=latest`; `category/censored` page 3 → `…/category/censored/page/3`. */
    fun listUrl(base: String, path: String, page: Int): String {
        val route = path.substringBefore('?').trim('/')
        val query = path.substringAfter('?', "").let { if (it.isEmpty()) "" else "?$it" }
        val paged = if (page > 1) listOf(route, "page/$page").filter { it.isNotEmpty() }.joinToString("/") else route
        return "$base/$paged$query"
    }

    fun searchUrl(base: String, query: String, page: Int): String =
        listUrl(base, "?s=" + URLEncoder.encode(query, "UTF-8"), page)

    fun cards(root: Element): List<JavCCCard> =
        root.select("article.thumb-block").mapNotNull { card ->
            val link = card.selectFirst("a[href]") ?: return@mapNotNull null
            val title = link.attr("title").ifBlank { card.selectFirst(".entry-header span")?.text().orEmpty() }.trim()
            val url = link.absUrl("href").ifEmpty { link.attr("href") }
            if (title.isEmpty() || url.isEmpty()) return@mapNotNull null
            JavCCCard(url, title, thumb(card.selectFirst("img")))
        }.distinctBy { it.url }

    /** Cards are lazy: the real image is `data-src`, and `src` (when present) is a placeholder. */
    private fun thumb(img: Element?): String? {
        img ?: return null
        return listOf(img.attr("data-src"), img.attr("src"))
            .firstOrNull { it.isNotBlank() && !it.startsWith("data:") }
    }

    fun hasNext(root: Element): Boolean =
        root.select(".pagination a[href]").any { it.text().trim().equals("Next", ignoreCase = true) }

    /** A search without hits shows "Nothing found" and then fills the page with random videos. */
    fun isNothingFound(root: Element): Boolean =
        root.select("#main h1, #main h2").any { it.text().trim().equals("Nothing found", ignoreCase = true) }

    fun detail(root: Element): JavCCDetail? {
        val title = root.selectFirst("h1.entry-title")?.text()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val poster = (root.selectFirst("meta[itemprop=thumbnailUrl]") ?: root.selectFirst("meta[property=og:image]"))
            ?.attr("content")?.takeIf { it.isNotBlank() }
        val date = root.selectFirst("#video-date")?.text().orEmpty()
        val tags = (root.select(".tags-list a[href]") + root.select("#video-actors a[href*=/studios/]"))
            .map { it.text().trim() }.filter { it.isNotEmpty() }.distinct()
        return JavCCDetail(
            title = title,
            poster = poster,
            plot = root.selectFirst(".video-description .desc")?.text()?.trim()?.takeIf { it.isNotEmpty() },
            year = dateRegex.find(date)?.groupValues?.get(1)?.toIntOrNull(),
            minutes = minutes(date),
            actors = root.select("#video-actors a[href*=/actor/]").map { it.text().trim() }.filter { it.isNotEmpty() }.distinct(),
            tags = tags,
            related = root.select(".under-video-block").flatMap { cards(it) }.distinctBy { it.url },
        )
    }

    /** `Duration: 01:40:00` → 100. Rounds a stray seconds part up. */
    fun minutes(text: String): Int? {
        val m = durationRegex.find(text) ?: return null
        val (h, min, sec) = m.destructured.let { (a, b, c) -> Triple(a.toIntOrNull() ?: 0, b.toInt(), c.toInt()) }
        return (h * 60 + min + if (sec >= 30) 1 else 0).takeIf { it > 0 }
    }

    /**
     * The detail page's play button is a WP Rocket "lazy script": the JS is base64 inside a `data:` attribute and holds
     * `var defaultUrl = "https://x.videplay.us/x/<id>"`. Plain inline scripts are checked as well.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun embedUrl(detailHtml: String): String? {
        defaultUrlRegex.find(detailHtml)?.groupValues?.get(1)?.let { return it }
        for (blob in base64BlobRegex.findAll(detailHtml)) {
            val script = runCatching { Base64.decode(blob.groupValues[1]).decodeToString() }.getOrNull() ?: continue
            defaultUrlRegex.find(script)?.groupValues?.get(1)?.let { return it }
        }
        return null
    }

    /**
     * The embed is a JWPlayer page with an encrypted playlist, but its `realembed()` fallback carries the master in clear:
     * `<iframe class="c-iframe" src="https://api.videplay.us/o/v-master.m3u8/<token>">`. The host (videplay.us,
     * streamplay.win) and path vary, so only the `-master.m3u8/` shape is relied on.
     */
    fun masterUrl(embedHtml: String): String? = masterRegex.find(embedHtml)?.groupValues?.get(1)

    /** Tallest variant of a master playlist, e.g. 720. */
    fun masterHeight(playlist: String): Int? = resolutionRegex.findAll(playlist).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull()

    fun isPlaylist(text: String): Boolean = text.trimStart().startsWith("#EXTM3U")

    /** `https://x.videplay.us/x/abc` → `https://x.videplay.us/`. */
    fun origin(url: String): String? = runCatching {
        URI(url).let { if (it.scheme != null && it.host != null) "${it.scheme}://${it.host}/" else null }
    }.getOrNull()
}
