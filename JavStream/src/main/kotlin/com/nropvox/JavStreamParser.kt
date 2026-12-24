package com.nropvox

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI
import kotlin.io.encoding.Base64

/** One card of a JavDB list: its `/v/{id}` page, the code in bold and the title after it. */
internal data class JavdbItem(val url: String, val code: String, val title: String, val poster: String?)

/** What a JavDB `/v/{id}` page says about a title. */
internal data class JavdbDetail(
    val code: String,
    val title: String,
    val poster: String?,
    val year: Int?,
    val minutes: Int?,
    val rating: Double?,
    val tags: List<String>,
    val actors: List<String>,
    val related: List<JavdbItem>,
)

/** JavDB's catalog pages, and the code matching and page shapes of the sites a JavDB code is looked up on. */
internal object JavStreamParser {
    private val mapper = jacksonObjectMapper()
    private val tokenRegex = Regex("[a-z]+|[0-9]+")
    private val fc2Regex = Regex("""^fc2[-_ ]?ppv[-_ ]?(\d+)$""", RegexOption.IGNORE_CASE)
    private val missavSuffixes = "(?:-uncensored-leak|-english-subtitle)?"
    private val javFc2SrcRegex = Regex("""\bsrc\s*:\s*['"](https?://[^'"\s]+)['"]""")
    const val JAVFC2_CARDS = ".movie-container > article, .movie-container > div"
    const val JAVFC2_LINK = "a.modern-movie-card__link[href], .movie-title a[href]"
    private val javhdServerRegex = Regex("""server\((\d+),\s*(\d+)\)""")
    private val atobRegex = Regex("""window\.atob\("([^"]+)"\)""")
    private val olidRegex = Regex("""var OLID = '([^']+)'""")
    private val fc2OnlyNumberRegex = Regex("""^fc2[-_ ]?(\d+)$""", RegexOption.IGNORE_CASE)
    private val dateRegex = Regex("""(\d{4})-\d{2}-\d{2}""")
    private val minutesRegex = Regex("""(\d+)\s*(?:minute|min|分)""", RegexOption.IGNORE_CASE)
    private val ratingRegex = Regex("""(\d+(?:\.\d+)?)""")
    private val ltxjavSlugRegex = Regex("""/video/([^/?#]+)""")
    private val ltxjavFileRegex = Regex("""\bfile:\s*("(?:[^"\\]|\\.)*")""")

    /** JavDB writes FC2 titles as `FC2-5000545`; every source site spells them `fc2ppv-5000545`. */
    fun normalizeCode(code: String): String =
        code.trim().let { c -> fc2OnlyNumberRegex.find(c)?.let { "fc2ppv-${it.groupValues[1]}" } ?: c }

    /** `?page=N` for list pages (`&page=N` when the URL has a query already); page 1 is the URL itself. */
    fun pageUrl(url: String, page: Int): String =
        if (page <= 1) url else url + (if ('?' in url) "&" else "?") + "page=$page"

    fun javdbItems(root: Element, base: String): List<JavdbItem> =
        root.select(".movie-list div.item").mapNotNull { item ->
            val anchor = item.selectFirst("a.box[href]") ?: return@mapNotNull null
            val url = absolute(anchor.attr("href"), base) ?: return@mapNotNull null
            val code = item.selectFirst(".video-title strong")?.text()?.trim().orEmpty()
            val title = anchor.attr("title").trim().ifEmpty { item.selectFirst(".video-title")?.ownText()?.trim().orEmpty() }
            if (code.isEmpty() && title.isEmpty()) return@mapNotNull null
            JavdbItem(url, code, title, item.selectFirst("img")?.attr("src")?.trim()?.takeIf { it.startsWith("http") })
        }

    fun javdbHasNext(root: Element): Boolean = root.selectFirst("a.pagination-next") != null

    /** The displayed name of a card: the code plus the title (ranking pages and the like list codes only). */
    fun javdbName(item: JavdbItem): String = listOf(item.code, item.title).filter { it.isNotEmpty() }.joinToString(" ")

    fun javdbDetail(root: Element, base: String): JavdbDetail? {
        val code = root.selectFirst(".movie-panel-info a[data-clipboard-text]")?.attr("data-clipboard-text")?.trim()
            ?.takeIf { it.isNotEmpty() } ?: return null
        val title = root.selectFirst("h2.title strong.current-title")?.text()?.trim().orEmpty()
        val blocks = root.select(".movie-panel-info .panel-block")
        val values = blocks.joinToString("\n") { it.selectFirst(".value")?.text().orEmpty() }
        return JavdbDetail(
            code = code,
            title = title,
            poster = root.selectFirst("img.video-cover")?.attr("src")?.trim()?.takeIf { it.startsWith("http") },
            year = dateRegex.find(values)?.groupValues?.get(1)?.toIntOrNull(),
            minutes = blocks.firstNotNullOfOrNull { minutesRegex.find(it.selectFirst(".value")?.text().orEmpty()) }
                ?.groupValues?.get(1)?.toIntOrNull(),
            rating = root.selectFirst(".movie-panel-info .score-stars")?.parent()?.ownText()
                ?.let { ratingRegex.find(it)?.value?.toDoubleOrNull() }?.takeIf { it > 0 },
            tags = root.select(".movie-panel-info .value a[href^=/tags?]").map { it.text().trim() }.filter { it.isNotEmpty() },
            actors = root.select(".movie-panel-info .value a[href^=/actors/]").map { it.text().trim() }.filter { it.isNotEmpty() },
            related = root.select(".tile-images.tile-small").lastOrNull()?.select("a.tile-item[href^=/v/]")?.mapNotNull { a ->
                val url = absolute(a.attr("href"), base) ?: return@mapNotNull null
                JavdbItem(
                    url, a.selectFirst(".video-number")?.text()?.trim().orEmpty(),
                    a.attr("title").trim(), a.selectFirst("img")?.attr("src")?.trim()?.takeIf { it.startsWith("http") }
                )
            }.orEmpty(),
        )
    }

    /** `fc2ppv-5000545` → `fc[-_ ]?2[-_ ]?ppv[-_ ]?5000545`, so each site's own spelling of the code matches. */
    private fun codeBody(code: String): String? {
        val tokens = tokenRegex.findAll(code.lowercase()).map { it.value }.toList()
        if (tokens.none { it[0].isDigit() } || tokens.none { it[0].isLetter() }) return null
        return tokens.joinToString("[-_ ]?")
    }

    /**
     * Matches the code as a whole word: `MIDA-605` is found in `[4K]MIDA-605 Newcomer…` and `/jav/mida-605/`,
     * but not in `MIDA-6050` or SexTB's `MIDA-605-RM` (a different upload of the same title).
     */
    fun codeRegex(code: String): Regex? = codeBody(code)?.let {
        Regex("(?<![a-z0-9])$it(?![a-z0-9]|[-_][a-z0-9])", RegexOption.IGNORE_CASE)
    }

    /** Not every site understands `fc2ppv-NNN`, but all of them find an FC2 title by its number. */
    fun searchQuery(code: String): String = fc2Regex.find(code)?.groupValues?.get(1) ?: code

    /** Movie `data` from before it became JSON: the bare SexTB code, which the app made absolute against the provider's main URL. */
    fun legacyLinks(data: String, base: String): JavStreamLinks {
        val code = data.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
        return JavStreamLinks(url = if (data.startsWith("http")) data else "$base/$code", code = code)
    }

    fun absolute(href: String, base: String): String? =
        href.trim().takeIf { it.isNotEmpty() }?.let { runCatching { URI("$base/").resolve(it).toString() }.getOrNull() }

    private fun Element.mentions(pattern: Regex): Boolean =
        pattern.containsMatchIn(text()) || select("a[href], img[alt]").any { a ->
            listOf("href", "title", "alt").any { pattern.containsMatchIn(a.attr(it)) }
        }

    /** The page linked from the first of the [cards] that mentions [code]. */
    fun findPage(root: Element, cards: String, link: String, code: String, base: String): String? {
        val pattern = codeRegex(code) ?: return null
        val card: Element = root.select(cards).firstOrNull { it.mentions(pattern) } ?: return null
        val anchor: Element = card.selectFirst(link) ?: return null
        return absolute(anchor.attr("href"), base)
    }

    /** MissAV has `/en/{code}` plus `-uncensored-leak`/`-english-subtitle` uploads; the plain one first. */
    fun missavPage(root: Element, code: String): String? {
        val slug = Regex("^${codeBody(code) ?: return null}$missavSuffixes$", RegexOption.IGNORE_CASE)
        return root.select("div.grid.grid-cols-2 > div a[href]")
            .map { it.attr("href").substringBefore('?').substringBefore('#').trimEnd('/') }
            .filter { slug.matches(it.substringAfterLast('/')) }
            .minByOrNull { it.length }
    }

    fun javggUrl(base: String, code: String): String = "$base/jav/${code.lowercase()}/"

    fun javggEmbeds(root: Element): List<String> =
        root.select(".pframe > iframe").map { it.attr("src").trim() }.filter { it.startsWith("http") }.distinct()

    fun javFc2Url(base: String, code: String): String = "$base/watch/${code.lowercase()}.html"

    /** The script holding the player's `sources` list has moved between wrappers before, so every inline script is read. */
    fun javFc2Stream(root: Element): String? = root.select("script").firstNotNullOfOrNull { script ->
        script.data().takeIf { "sources" in it }
            ?.let { javFc2SrcRegex.find(it.replace("\\/", "/"))?.groupValues?.get(1) }
    }

    fun javFc2Subtitles(root: Element, base: String): List<Pair<String, String>> =
        root.select("track[kind=subtitles][src]").mapNotNull { track ->
            absolute(track.attr("src"), base)?.let { track.attr("label").ifBlank { "English" } to it }
        }

    fun javhdResults(root: Element, base: String): List<String> =
        root.select("#movie-last-movie > li a[href]").mapNotNull { absolute(it.attr("href"), base) }.distinct()

    /** JavHD titles are Vietnamese; only the description names the code. */
    fun javhdMatches(root: Element, code: String): Boolean {
        val text = root.selectFirst("#film-content-wrapper")?.text() ?: return false
        return codeRegex(code)?.containsMatchIn(text) == true
    }

    /** `server(4016,3)` → `4016` to `3`. */
    fun javhdServers(root: Element): List<Pair<String, String>> =
        root.select(".user-action > .server").mapNotNull { server ->
            javhdServerRegex.find(server.attr("onclick"))?.let { it.groupValues[1] to it.groupValues[2] }
        }.distinct()

    /** The site's own jwplayer hides its playlist URL in `window.atob("…")`. */
    fun javhdStream(playerHtml: String): String? =
        atobRegex.find(playerHtml)?.groupValues?.get(1)
            ?.let { runCatching { Base64.decode(it).decodeToString() }.getOrNull() }
            ?.takeIf { it.startsWith("http") }

    fun iframeSrc(playerHtml: String): String? =
        Jsoup.parse(playerHtml).selectFirst("iframe[src]")?.attr("src")?.trim()?.takeIf { it.startsWith("http") }

    /** SupJav's TV server (turbovidhls) has no DNS records any more. */
    fun supjavServers(root: Element): List<String> =
        root.select(".btns a.btn-server[data-link]")
            .filterNot { it.text().trim().equals("TV", ignoreCase = true) }
            .map { it.attr("data-link") }.filter { it.isNotBlank() }.distinct()

    /** The player page's `OLID`, reversed, is the `?c=` token whose 302 points at the host embed. */
    fun supjavToken(playerHtml: String): String? =
        olidRegex.find(playerHtml)?.groupValues?.get(1)?.reversed()

    /** LtxJav's `/video/ssni-737` page → its slug, which names the `/embed/` player. */
    fun ltxjavSlug(pageUrl: String): String? = ltxjavSlugRegex.find(pageUrl)?.groupValues?.get(1)

    /**
     * The embed player's jwplayer `file: "https:\/\/media8…\/playlist.m3u8"`. The value is a JSON string, so it is
     * decoded, not stripped of backslashes: signed URLs carry `&`, written as `\u0026`.
     */
    fun ltxjavStream(embedHtml: String): String? =
        ltxjavFileRegex.find(embedHtml)?.groupValues?.get(1)?.let { runCatching { mapper.readValue<String>(it) }.getOrNull() }
            ?.takeIf { it.startsWith("http") }
}
