package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** HTML and JSON parsing for sextb.net. Samples: `src/test/resources/sextb`, saved 2026-12-12. */
internal object SexTBParser {
    private val mapper = jacksonObjectMapper()

    private val filmIdRegex = Regex("""var filmId\s*=\s*(\d+)""")
    private val yearRegex = Regex("""\b(\d{4})\b""")
    private val digitsRegex = Regex("""\d+""")
    private val dashRuns = Regex("""-{2,}""")
    private val blankRuns = Regex("""\s+""")
    private val menuLinkRegex = Regex("""^/((?:genre|studio)/[a-z0-9-]+)-[a-z0-9]{8}$""")

    /**
     * The site only finds `yua-mikami`; `yua mikami` (and `yua+mikami`) answer "No Video were found" and then show
     * unrelated cards. Whitespace becomes `-`, and path/query characters are dropped.
     */
    fun searchSlug(query: String): String =
        query.trim().replace(Regex("""[/?#\\%]"""), " ").replace(blankRuns, "-").replace(dashRuns, "-").trim('-')

    fun searchUrl(base: String, query: String, page: Int): String =
        "$base/search/${searchSlug(query)}" + if (page > 1) "/pg-$page" else ""

    /** `jav-uncensored?genre=all` page 3 → `jav-uncensored/pg-3?genre=all`; the pager lives in the path. */
    fun listUrl(data: String, page: Int): String {
        if (page <= 1) return data
        val path = data.substringBefore("?").removeSuffix("/")
        val query = data.substringAfter("?", "")
        return "$path/pg-$page" + if (query.isNotEmpty()) "?$query" else ""
    }

    /**
     * `/genre/ltx-encode` redirects to `/genre/ltx-encode-s69gd8nr`; the menu of every page has the real links, so
     * reading them there saves one request per list. Keys and values are full URLs.
     */
    fun menuLinks(root: Element, base: String): Map<String, String> =
        root.select("a[href]").mapNotNull { a ->
            val path = a.attr("href").removePrefix(base)
            menuLinkRegex.find(path)?.let { "$base/${it.groupValues[1]}" to base + path }
        }.toMap()

    /** The list is empty when the first section holds the "No Video were found" notice. */
    fun isEmptyResult(root: Element): Boolean = root.selectFirst("h3.msg-result") != null

    /** Only the pager's own "Next" link counts: a page past the end redirects to page 1 instead of coming back empty. */
    fun hasNext(root: Element): Boolean =
        !isEmptyResult(root) && root.select("ul.pagination a").any { it.text().trim().startsWith("Next") }

    fun cards(root: Element, base: String): List<SexTBCard> {
        if (isEmptyResult(root)) return emptyList()
        return root.select("div.tray-item.movie-card").mapNotNull { card(it, base) }.distinctBy { it.url }
    }

    fun card(el: Element, base: String): SexTBCard? {
        if (el.hasClass("ad-card")) return null
        val link = el.selectFirst("a[href]") ?: return null
        val href = link.attr("href")
        if (!href.startsWith("/") || href.startsWith("/advertise") || href.startsWith("//")) return null
        val rawTitle = el.selectFirst(".tray-item-title")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: el.selectFirst("img[alt]")?.attr("alt")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        val code = el.selectFirst(".tray-item-code")?.text()?.trim()?.takeIf { it.isNotEmpty() }
        val img = el.selectFirst("img")
        val poster = (img?.attr("data-src")?.takeIf { it.isNotBlank() } ?: img?.attr("src"))
            ?.takeIf { it.isNotBlank() && !it.contains("default-cover") }
        return SexTBCard(
            url = base + href,
            title = displayTitle(code, rawTitle),
            poster = poster?.let { absolute(base, it) },
            hd = el.selectFirst(".tray-item-quality .hd") != null,
        )
    }

    /** The watch page's own heading is `CODE English title`; the cards say the same through their code badge. */
    fun displayTitle(code: String?, title: String): String {
        val t = title.trim()
        if (code.isNullOrBlank() || t.contains(code, ignoreCase = true)) return t
        return "$code $t"
    }

    fun filmId(html: String, root: Element? = null): String? =
        filmIdRegex.find(html)?.groupValues?.get(1)
            ?: root?.selectFirst(".episode-list button[data-source]")?.attr("data-source")?.takeIf { it.isNotBlank() }

    /**
     * Related movies, from `POST /ajax/relatedAjax` (`pg`, `filmId`). The link is `/<guid or code>`, the same
     * path the site's own script builds.
     */
    fun related(json: String, base: String): List<SexTBCard> {
        val items = runCatching { mapper.readValue<List<RelatedItem>>(json) }.getOrNull() ?: return emptyList()
        return items.mapNotNull { item ->
            val slug = (item.guid?.takeIf { it.isNotBlank() } ?: item.code)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = item.name?.let { org.jsoup.parser.Parser.unescapeEntities(it, false) }?.trim()
                ?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            SexTBCard(
                url = "$base/$slug",
                title = displayTitle(item.code?.uppercase(), name),
                poster = item.poster?.takeIf { it.isNotBlank() }?.let { absolute(base, it) },
                hd = item.quality != "0",
            )
        }.distinctBy { it.url }
    }

    /** "Other Versions": the same code as censored / LTX decensored / subtitled releases, each with its own players. */
    fun versions(root: Element, base: String): List<SexTBCard> =
        root.select("#versions_box div.tray-item.movie-card").mapNotNull { card(it, base) }.distinctBy { it.url }

    fun detail(root: Element, base: String): SexTBDetail? {
        val h1 = root.selectFirst("h1.film-info-title") ?: return null
        val (code, english, japanese) = splitHeading(h1)
        val title = displayTitle(code, english).ifBlank { return null }

        val rows = root.select("#infomation div.description").associate { row ->
            row.text().substringBefore(":").trim().lowercase() to row
        }
        fun links(label: String) = rows[label]?.select("a[href]")?.map { it.text().trim() }
            ?.filter { it.isNotEmpty() }.orEmpty()
        fun value(label: String) = rows[label]?.selectFirst("strong")?.text()?.trim()?.takeIf { it.isNotEmpty() }

        val studio = links("studio")
        val label = links("label").filter { l -> studio.none { it.equals(l, ignoreCase = true) } }
        val poster = root.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
            ?: root.selectFirst("#infomation img")?.let { it.attr("data-src").ifBlank { it.attr("src") } }
                ?.takeIf { it.isNotBlank() && !it.contains("default-cover") }

        return SexTBDetail(
            code = code,
            title = title,
            japaneseTitle = japanese,
            poster = poster?.let { absolute(base, it) },
            plot = synopsis(root.selectFirst("span.full-text-desc")?.text()),
            year = value("release date")?.let { yearRegex.find(it)?.groupValues?.get(1)?.toIntOrNull() },
            durationMinutes = value("runtimes")?.let { digitsRegex.find(it)?.value?.toIntOrNull() },
            genres = links("genre(s)"),
            studio = studio,
            labels = label,
            cast = links("cast(s)"),
            directors = links("director"),
            series = rows["series"]?.selectFirst("a[href]")?.attr("title")?.removePrefix("Series ")?.trim()
                ?.takeIf { it.isNotEmpty() },
            hd = value("quality")?.equals("HD", ignoreCase = true) == true,
            trailer = root.selectFirst("#IframeTrailer")?.attr("data-src")?.takeIf { it.isNotBlank() }?.let { absolute(base, it) },
            hasPlayers = root.selectFirst(".episode-list button.btn-player:not(.vip)") != null,
        )
    }

    /**
     * The heading is `<strong><a>CODE</a> English title<br><a>CODE2</a> 日本語タイトル</strong>`; the second line is missing
     * for titles without a Japanese name.
     */
    fun splitHeading(h1: Element): Triple<String?, String, String?> {
        val container = h1.selectFirst("strong") ?: h1
        val first = ArrayList<Node>()
        val second = ArrayList<Node>()
        var afterBreak = false
        for (node in container.childNodes()) {
            if (node is Element && node.tagName() == "br") afterBreak = true else (if (afterBreak) second else first).add(node)
        }
        fun lineText(nodes: List<Node>) = nodes.joinToString("") {
            when (it) {
                is TextNode -> it.text()
                is Element -> if (it.tagName() == "a") "" else it.text()
                else -> ""
            }
        }.replace(blankRuns, " ").trim()
        val code = first.filterIsInstance<Element>().firstOrNull { it.tagName() == "a" }?.text()?.trim()?.takeIf { it.isNotEmpty() }
        val english = lineText(first).ifEmpty { h1.text().replace(blankRuns, " ").trim() }
        return Triple(code, english, lineText(second).takeIf { it.isNotEmpty() })
    }

    /**
     * The long description is `CODE - Title. This movie release date D is about <synopsis>. Genre: a, b. Rate and
     * discuss this video with other people. …`; keep the synopsis, and nothing when the site has none.
     */
    fun synopsis(raw: String?): String? {
        val text = raw?.replace(blankRuns, " ")?.trim().orEmpty()
        if (text.isEmpty()) return null
        val about = text.substringAfter(" is about ", "")
        if (about.isEmpty()) return null
        val body = about.substringBefore(" Genre:").substringBefore(" Rate and discuss").trim()
        return body.takeIf { it.length > 3 }
    }

    private fun absolute(base: String, url: String): String = when {
        url.startsWith("http://") || url.startsWith("https://") -> url
        url.startsWith("//") -> "https:$url"
        url.startsWith("/") -> base + url
        else -> "$base/$url"
    }
}

internal data class SexTBCard(val url: String, val title: String, val poster: String?, val hd: Boolean)

internal data class SexTBDetail(
    val code: String?,
    val title: String,
    val japaneseTitle: String?,
    val poster: String?,
    val plot: String?,
    val year: Int?,
    val durationMinutes: Int?,
    val genres: List<String>,
    val studio: List<String>,
    val labels: List<String>,
    val cast: List<String>,
    val directors: List<String>,
    val series: String?,
    val hd: Boolean,
    val trailer: String?,
    val hasPlayers: Boolean,
)

@JsonIgnoreProperties(ignoreUnknown = true)
internal data class RelatedItem(
    @JsonProperty("code") val code: String? = null,
    @JsonProperty("guid") val guid: String? = null,
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("poster") val poster: String? = null,
    @JsonProperty("quality") val quality: String? = null,
)
