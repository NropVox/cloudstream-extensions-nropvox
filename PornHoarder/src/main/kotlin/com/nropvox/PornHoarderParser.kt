package com.nropvox

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI

object PornHoarderParser {
    data class Card(val title: String, val url: String, val poster: String?)
    data class Actor(val name: String, val image: String?)
    data class Detail(
        val title: String,
        val poster: String?,
        val plot: String?,
        val tags: List<String>,
        val actors: List<Actor>,
        val durationMinutes: Int?,
        val similar: List<Card>,
    )

    /**
     * Server ids sent as `servers[]`. Left out because nothing plays from them (checked 2026-12-25):
     * 47 bigwarp and 48 vidnest no longer resolve in DNS, 35 netu times out, 40 filemoon blocks
     * automated clients, 44 veev has no extractor.
     */
    private val liveServers = listOf(21, 45, 12, 25, 41, 42, 43, 29)

    /** Form body for `ajax_search.php`. [sort]: 0 date, 1 relevance, 2 popularity. [date]: 0 any, 2 last week, 3 last month. */
    fun searchForm(query: String, sort: Int, date: Int, page: Int): List<Pair<String, String>> = listOf(
        "search" to query,
        "sort" to sort.toString(),
        "date" to date.toString(),
        "author" to "0",
        "page" to page.toString(),
    ) + liveServers.map { "servers[]" to it.toString() }

    fun cards(doc: Element, base: String): List<Card> = doc.select("a.video-link[href*=/video/]").mapNotNull { link ->
        val title = link.selectFirst("h1")?.text()?.trim().orEmpty()
        if (title.isEmpty()) return@mapNotNull null
        Card(title, absolute(link.attr("href"), base), link.selectFirst(".video-image.primary")?.lazyImage(base))
    }.distinctBy { it.url }

    /** Both the AJAX pager (`span`) and the page pager (`a`) carry the target page in `data-page`. */
    fun hasNextPage(doc: Element, page: Int): Boolean =
        doc.select(".pagination [data-page]").any { (it.attr("data-page").toIntOrNull() ?: 0) > page }

    fun detail(doc: Document, base: String): Detail? {
        val title = doc.selectFirst(".video-detail-content > h1")?.text()?.trim()?.ifEmpty { null } ?: return null
        val description = doc.selectFirst(".video-detail-description")
        val tagLinks = description?.select("a[href^=/tag/], a[href^=/studio/]").orEmpty()
        return Detail(
            title = title,
            poster = doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { null },
            plot = description?.selectFirst("h3:containsOwn(Description) + p")?.text()?.trim()?.ifEmpty { null },
            tags = tagLinks.map { it.text().trim() }.filter { it.isNotEmpty() }.distinct(),
            actors = description?.select("a.video-pornstar").orEmpty().mapNotNull { star ->
                val name = star.selectFirst(".video-pornstar-title")?.text()?.trim()?.ifEmpty { null }
                name?.let { Actor(it, star.selectFirst("[data-src]")?.lazyImage(base)) }
            },
            durationMinutes = doc.selectFirst(".video-info .item[title^=video duration is]")
                ?.attr("title")?.substringAfter("video duration is ")?.let(::minutes),
            similar = doc.selectFirst(".video-detail-right")?.let { cards(it, base) }.orEmpty(),
        )
    }

    /** The same video on other servers: each one has its own page with its own player. */
    fun alternatePages(doc: Element, base: String): List<String> =
        doc.select(".video-detail-servers a[href*=/video/]").map { absolute(it.attr("href"), base) }.distinct()

    fun playerUrl(doc: Element, base: String): String? =
        doc.selectFirst(".video-player iframe[src*=player.php]")?.attr("src")?.let { absolute(it, base) }

    /** Host embed in the player's answer to `POST play=`. */
    fun embedUrl(doc: Element, base: String): String? =
        doc.selectFirst("body > iframe[src]")?.attr("src")?.ifBlank { null }?.let { absolute(it, base) }

    /** The player answers with an image captcha instead of an embed after too many requests from one IP. */
    fun isCaptcha(doc: Element): Boolean = doc.selectFirst(".main-loader.captcha, input[name=captcha_id]") != null

    /** "10:03" or "1:02:10" to whole minutes, at least 1. */
    fun minutes(length: String): Int? {
        val parts = length.trim().split(":").map { it.toIntOrNull() ?: return null }
        if (parts.size !in 2..3) return null
        val seconds = parts.fold(0) { total, part -> total * 60 + part }
        return (seconds / 60).coerceAtLeast(1)
    }

    private fun Element.lazyImage(base: String): String? =
        attr("data-src").ifBlank { null }?.let { absolute(it, base) }

    private fun absolute(path: String, base: String): String =
        runCatching { URI(base).resolve(path).toString() }.getOrDefault(path)
}
