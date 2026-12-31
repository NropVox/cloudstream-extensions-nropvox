package com.nropvox

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI
import kotlin.io.encoding.Base64

/** ThePornDB's catalog answers, and the code matching and page shapes of the sites a code is looked up on. */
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
    private val splitNumberRegex = Regex("""^([a-z]+)-(\d{4})-(\d)$""")
    private val rentalPrefixRegex = Regex("""^(?!3dsvr)[1-9](?=[a-z]{2,}-)""")
    private val paddedNumberRegex = Regex("""^([a-z]+)-(0\d{4}|00\d{3,})$""")
    private val heyzoRegex = Regex("""^hz-(\d{4})$""")
    private val undashedCodeRegex = Regex("""^([a-z]{2,6})(\d{3,5})$""", RegexOption.IGNORE_CASE)
    private val ltxjavSlugRegex = Regex("""/video/([^/?#]+)""")
    private val ltxjavFileRegex = Regex("""\bfile:\s*("(?:[^"\\]|\\.)*")""")

    fun tpdbList(json: String): TpdbList = mapper.readValue(json)

    fun tpdbTitle(json: String): TpdbTitle? = mapper.readValue<TpdbDetail>(json).data

    /**
     * The code the source sites know a title by. TPDB's `external_id` is mostly that (`mida-605`), but some come from
     * DMM content ids: zero-padded (`dht-01384`), split in the wrong place (`vrkm-0195-0`, content id `vrkm01950`) or
     * with a rental edition's digit in front (`4midv-366`). Three-digit prefixes (`300MIUM`) belong to the code, and so
     * do the zeros of `0303` and of dates (`cr-081014`).
     */
    fun tpdbCode(title: TpdbTitle): String {
        var code = title.externalId?.trim()?.lowercase().orEmpty()
        splitNumberRegex.find(code)?.destructured?.let { (label, number, last) ->
            if (title.url.orEmpty().trimEnd('/').endsWith("=$label$number$last")) code = "$label-$number$last"
        }
        code = code.replace(rentalPrefixRegex, "")
        paddedNumberRegex.find(code)?.destructured?.let { (label, number) ->
            code = "$label-${number.trimStart('0').padStart(3, '0')}"
        }
        return code.replace(heyzoRegex, "heyzo-$1").uppercase()
    }

    /** The code plus the title. Most TPDB titles already start with the `external_id`, which the code replaces. */
    fun tpdbName(title: TpdbTitle): String {
        val prefix = title.externalId?.trim().orEmpty()
        val text = title.title?.trim().orEmpty()
        val rest = if (prefix.isNotEmpty() && text.startsWith(prefix, ignoreCase = true))
            text.drop(prefix.length).trimStart(' ', ':', '-') else text
        return listOf(tpdbCode(title), rest).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** The cards of a list. Editions of one title (`midv-366`, `4midv-366`) share a code, so only the first is kept. */
    fun tpdbCards(titles: List<TpdbTitle>): List<TpdbTitle> =
        titles.filter { it.id.isNotEmpty() && tpdbName(it).isNotEmpty() }.distinctBy { t -> tpdbCode(t).ifEmpty { t.id } }

    /** The whole landscape cover. TPDB's `poster` is a portrait strip cut out of it, often with the studio's logo on top. */
    fun tpdbCover(title: TpdbTitle): String? = title.background?.medium ?: title.background?.large ?: title.poster

    /** Performers as name to picture, under the person's own name where TPDB knows them. */
    fun tpdbActors(title: TpdbTitle): List<Pair<String, String?>> = title.performers.orEmpty().mapNotNull { p ->
        val name = p.parent?.name?.ifBlank { null } ?: p.name?.ifBlank { null } ?: return@mapNotNull null
        name to (p.parent?.face ?: p.face)
    }.distinctBy { it.first }

    /** `https://theporndb.net/jav/{id}` → the id; null for pages of the JavDB catalog this plugin used before. */
    fun tpdbId(url: String, base: String): String? =
        url.takeIf { it.startsWith("$base/jav/") }?.removePrefix("$base/jav/")
            ?.substringBefore('?')?.substringBefore('#')?.trim('/')?.ifEmpty { null }

    /** TPDB finds nothing for `mida605`. */
    fun tpdbQuery(query: String): String = query.trim().replace(undashedCodeRegex, "$1-$2")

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
