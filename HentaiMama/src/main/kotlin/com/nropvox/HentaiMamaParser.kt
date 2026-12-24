package com.nropvox

import org.jsoup.nodes.Element

/** Card and player parsing for hentaimama.io. */
internal object HentaiMamaParser {
    data class Card(val title: String, val url: String, val poster: String?)

    private val sourcesRegex = Regex("""sources:\s*(\[\{.*?\}\])""", RegexOption.DOT_MATCHES_ALL)

    /**
     * `article.item` (poster grids, episode feed) and `article.series-card` (genre/search pages). Those pages also mix
     * in one `dt-ad-native` card, an advert dressed up as a title.
     */
    fun cards(root: Element): List<Card> =
        root.select("article.series-card:not(.dt-ad-native), article.item:not(.dt-ad-native)").mapNotNull(::card)

    private fun card(item: Element): Card? {
        val link = item.selectFirst("h3 a[href]") ?: item.selectFirst("a.dt-ep-cover[href]") ?: return null
        val url = link.absUrl("href").ifBlank { return null }
        // Episode cards name the series in `.season_m .b`; the h3 holds the episode title.
        val title = item.selectFirst("div.season_m span.b")?.text()?.trim()?.ifBlank { null }
            ?: link.text().trim().ifBlank { return null }
        return Card(title, url, item.selectFirst("img")?.absUrl("src")?.ifBlank { null })
    }

    /** The JW Player `sources: [{…}]` array of an embed page, as JSON text. */
    fun sourcesJson(embed: String): String? = sourcesRegex.find(embed)?.groupValues?.get(1)
}
