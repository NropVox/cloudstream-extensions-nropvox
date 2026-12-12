package com.nropvox

import org.jsoup.nodes.Element
import java.net.URLEncoder

/** HTML and player-page parsing for ltxjav.com. Samples: ltxjav.com-recon/samples. */
internal object LtxJavParser {
    /** The media host answers 403 unless the Referer is exactly this (trailing slash included). */
    const val REFERER = "https://ltxjav.com/"

    private val fileRegex = Regex("""\bfile:\s*("(?:[^"\\]|\\.)*")""")
    private val isoDuration = Regex("""PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?""")
    private val durationRegex = Regex(""""duration"\s*:\s*"(PT[^"]+)"""")
    private val bracketTitle = Regex("""^\[(?:(?:Jasna LTX Restored|LTX)\s+)?([^\]]+)\]\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)
    private val slugRegex = Regex("""/video/([^/?#]+)""")
    private val codeSlugRegex = Regex("""(?:fc2-ppv|[0-9]*[a-z]+)-\d{2,7}""")

    /** `videos?category=uncensored` page 3 → `https://ltxjav.com/videos?category=uncensored&page=3`. */
    fun listUrl(base: String, path: String, page: Int): String {
        val url = "$base/${path.trimStart('/')}"
        if (page <= 1) return url
        return url + (if ('?' in url) "&" else "?") + "page=$page"
    }

    /** The site matches whole words only and ignores `page`. */
    fun searchUrl(base: String, query: String): String =
        "$base/search?q=" + URLEncoder.encode(query.trim(), "UTF-8")

    fun embedUrl(base: String, slug: String): String = "$base/embed/$slug"

    fun slugOf(url: String): String? = slugRegex.find(url)?.groupValues?.get(1)

    /**
     * The JAV code SubtitleCat can search for, or null. Only `ssni-737`, `heyzo-1234`, `fc2-ppv-1234567` shapes
     * qualify: dated uncensored codes (`carib-080426-001`) and title slugs (`god-of-auction-ep-2-2025`) would make
     * SubtitleCat search for a wrong code.
     */
    fun subtitleCode(slug: String): String? = slug.lowercase().takeIf { codeSlugRegex.matches(it) }

    fun cards(root: Element, base: String): List<LtxJavCard> =
        root.select("a.vid-card[href^=/video/]").mapNotNull { a ->
            val title = a.selectFirst("div.line-clamp-2")?.text()?.trim()
                ?: a.selectFirst("img[alt]")?.attr("alt")?.trim()
            if (title.isNullOrEmpty()) return@mapNotNull null
            val src = a.selectFirst("img[src]")?.attr("src")?.takeIf { it.isNotBlank() }
            LtxJavCard(base + a.attr("href"), cleanTitle(title), src?.let { absolute(base, it) })
        }.distinctBy { it.url }

    /** Only `/videos` pages have a pager; the "next" link is absent on the last page. */
    fun hasNext(root: Element): Boolean = root.selectFirst("a[rel=next]") != null

    /**
     * Cards say `[LTX SSNI-737] Title`, the detail page `[Jasna LTX Restored SSNI-737] Title`, uncensored
     * `[CARIB-080426-001] Title`, Korean/Chinese titles carry no bracket. Keep the code, drop the label.
     */
    fun cleanTitle(raw: String): String {
        val m = bracketTitle.find(raw.trim()) ?: return raw.trim()
        return "${m.groupValues[1].trim()} ${m.groupValues[2].trim()}".trim()
    }

    fun detail(root: Element, base: String): LtxJavDetail? {
        val title = root.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotEmpty() }
            ?: root.selectFirst("meta[property=og:title]")?.attr("content")?.substringBeforeLast(" — ")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        val poster = root.selectFirst("meta[property=og:image]")?.attr("content")?.takeIf { it.isNotBlank() }
        val ld = root.select("script[type=application/ld+json]").joinToString("\n") { it.data() }
        val props = root.select(".prop-group").mapNotNull { group ->
            val label = group.selectFirst("span")?.text()?.trim()?.removeSuffix(":")?.trim().orEmpty()
            val value = group.children().drop(1).joinToString(" ") { it.text().trim() }.trim()
            if (label.isEmpty() || value.isEmpty()) null else label to value
        }
        val idols = root.select("a[href^=/idol/]").mapNotNull { a ->
            a.selectFirst(".crew-name, div.font-bold")?.text()?.trim()?.takeIf { it.isNotEmpty() }
                ?: a.selectFirst("img[alt]")?.attr("alt")?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()
        return LtxJavDetail(
            title = cleanTitle(title),
            poster = poster,
            minutes = durationRegex.find(ld)?.groupValues?.get(1)?.let(::isoMinutes),
            idols = idols,
            tags = root.select("a.pill-tag").map { it.text().trim() }.filter { it.isNotEmpty() },
            props = props,
            related = root.select(".deck-list").flatMap { cards(it, base) },
        )
    }

    /** `PT2H29M48S` → 150. Nearest minute, at least 1 so a 40 s clip isn't 0. */
    fun isoMinutes(iso: String): Int? {
        val m = isoDuration.matchEntire(iso.trim()) ?: return null
        val (h, min, s) = m.destructured
        val seconds = (h.toIntOrNull() ?: 0) * 3600 + (min.toIntOrNull() ?: 0) * 60 + (s.toIntOrNull() ?: 0)
        return if (seconds == 0) null else ((seconds + 30) / 60).coerceAtLeast(1)
    }

    /**
     * jwplayer `file: "https:\/\/media8…\/playlist.m3u8"`. The value is a JSON string, so it must be decoded,
     * not stripped of backslashes: tokenized URLs carry `&`, which would otherwise become a literal `u0026`.
     */
    fun streamUrl(embedHtml: String): String? =
        fileRegex.find(embedHtml)?.groupValues?.get(1)?.let(::jsonString)?.takeIf { it.startsWith("http") }

    private fun jsonString(literal: String): String {
        val body = literal.substring(1, literal.length - 1)
        val out = StringBuilder(body.length)
        var i = 0
        while (i < body.length) {
            val c = body[i]
            if (c != '\\' || i + 1 >= body.length) { out.append(c); i++; continue }
            when (val n = body[i + 1]) {
                'u' -> if (body.length >= i + 6) {
                    out.append(body.substring(i + 2, i + 6).toInt(16).toChar()); i += 6
                } else { out.append(n); i += 2 }
                'n' -> { out.append('\n'); i += 2 }
                't' -> { out.append('\t'); i += 2 }
                else -> { out.append(n); i += 2 }   // \/ \\ \"
            }
        }
        return out.toString()
    }

    /** Plot text: no description exists on the site, so show what the page does list. */
    fun plot(detail: LtxJavDetail): String? =
        detail.props.filter { (k, _) -> k != "Type" }
            .joinToString("\n") { (k, v) -> "$k: $v" }
            .ifBlank { null }

    private fun absolute(base: String, src: String): String =
        if (src.startsWith("http")) src else base + (if (src.startsWith("/")) src else "/$src")
}
