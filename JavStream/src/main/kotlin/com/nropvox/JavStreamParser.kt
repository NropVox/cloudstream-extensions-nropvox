package com.nropvox

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI
import kotlin.io.encoding.Base64

/** The code of a catalog title, and the code matching and page shapes of the sites it is looked up on. */
/** A site whose own provider code can be JavStream's catalog. */
internal enum class JavStreamCatalog(val title: String, val mainUrl: String) {
    SEXTB("SexTB", "https://sextb.net"),
    MISSAV("MissAV", "https://missav.live"),
    SUPJAV("SupJav", "https://supjav.com"),
    JAVTIFUL("Javtiful", "https://javtiful.com");

    companion object {
        /** The saved setting; SexTB when unset. */
        fun of(key: String?): JavStreamCatalog = values().firstOrNull { it.name == key } ?: SEXTB

        /** The catalog a title page or list URL belongs to; null for the catalogs this plugin used before. */
        fun ofUrl(url: String): JavStreamCatalog? = values().firstOrNull { url.startsWith("${it.mainUrl}/") }

        /** A main page row's `data`: a full URL, except for SupJav, whose rows are paths. */
        fun ofRow(data: String): JavStreamCatalog = ofUrl(data) ?: SUPJAV
    }
}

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
    private val titleTagsRegex = Regex("""^(?:\s|\[[^\]]*\]|uncensored\s+-\s+)+""", RegexOption.IGNORE_CASE)
    private val fc2TitleRegex = Regex("""^fc2[-_ ]?(?:ppv)?[-_ ]?(\d{5,})""", RegexOption.IGNORE_CASE)
    private val heyzoTitleRegex = Regex("""^(?:heyzo|hz)[-_ ]?(\d{4})""", RegexOption.IGNORE_CASE)
    private val codeTitleRegex =
        Regex("""^[a-z0-9]*[a-z][a-z0-9]*[-_]\d{2,}(?:[-_]\d{1,3}(?![a-z0-9]))?[a-z]?(?![a-z0-9])""", RegexOption.IGNORE_CASE)
    private val ltxjavSlugRegex = Regex("""/video/([^/?#]+)""")
    private val ltxjavFileRegex = Regex("""\bfile:\s*("(?:[^"\\]|\\.)*")""")

    /**
     * The code a catalog title starts with, after tags such as `[4K]` or MissAV's `Uncensored - `; blank when it has
     * none. `MIDA-605-RM` (SexTB's reduced-mosaic upload) is `MIDA-605`, FC2 is spelled
     * `FC2PPV-NNN`, and SexTB's `HZ-NNNN` is HEYZO.
     */
    fun codeOf(title: String): String {
        val text = title.replace(titleTagsRegex, "")
        fc2TitleRegex.find(text)?.let { return "FC2PPV-${it.groupValues[1]}" }
        heyzoTitleRegex.find(text)?.let { return "HEYZO-${it.groupValues[1]}" }
        return codeTitleRegex.find(text)?.value?.uppercase().orEmpty()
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
