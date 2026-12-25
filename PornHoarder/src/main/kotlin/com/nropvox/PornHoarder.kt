package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.addActors
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor
import kotlinx.coroutines.CancellationException
import okhttp3.FormBody
import org.jsoup.nodes.Document
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Server-rendered PHP site that indexes uploads on public video hosts. Lists come from `ajax_search.php`;
 * a video page frames pornhoarder.net's player, which names the host embed when it gets `POST play=`.
 */
class PornHoarder : MainAPI() {
    override var mainUrl = "https://ww8.pornhoarder.org"
    override var name = "PornHoarder"
    override var lang = "en"
    override val hasMainPage = true
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.NSFW)

    // "sort|date|query" for ajax_search.php; " :: " is the site's OR.
    override val mainPage = mainPageOf(
        "0|0|" to "Latest Videos",
        TRENDING to "Trending Videos",
        "2|2|" to "Popular This Week",
        "2|0|" to "Most Popular",
        "0|0|onlyfans" to "Onlyfans",
        "0|0|milf" to "MILF",
        "0|0|asian :: jav :: japanese :: chinese :: korean" to "Asian",
        "0|0|big tits :: huge tits" to "Big Tits",
        "0|0|lesbian" to "Lesbian",
        "0|0|movie :: movies" to "Movies",
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = if (request.data == TRENDING) {
            app.get("$mainUrl/$TRENDING/?page=$page").document
        } else {
            val (sort, date, query) = request.data.split("|", limit = 3)
            searchPage(query, sort.toInt(), date.toInt(), page)
        }
        return newHomePageResponse(
            HomePageList(
                request.name,
                PornHoarderParser.cards(doc, mainUrl).map { it.toSearchResponse() },
                isHorizontalImages = true,
            ),
            hasNext = PornHoarderParser.hasNextPage(doc, page),
        )
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        if (query.isBlank()) return newSearchResponseList(emptyList(), false)
        val doc = searchPage(query.trim(), sort = 1, date = 0, page = page)
        return newSearchResponseList(
            PornHoarderParser.cards(doc, mainUrl).map { it.toSearchResponse() },
            PornHoarderParser.hasNextPage(doc, page),
        )
    }

    override suspend fun load(url: String): LoadResponse {
        val detail = PornHoarderParser.detail(app.get(url).document, mainUrl)
            ?: throw ErrorLoadingException("Could not read the video page: $url")
        return newMovieLoadResponse(detail.title, url, TvType.NSFW, url) {
            posterUrl = detail.poster
            plot = detail.plot
            tags = detail.tags
            duration = detail.durationMinutes
            recommendations = detail.similar.map { it.toSearchResponse() }
            addActors(detail.actors.map { Actor(it.name, it.image) })
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val doc = app.get(data).document
        val found = AtomicBoolean(false)
        val pages = listOf(data) + PornHoarderParser.alternatePages(doc, mainUrl).filter { it != data }
        pages.amap { page ->
            try {
                val pageDoc = if (page == data) doc else app.get(page).document
                val embed = resolveEmbed(pageDoc)
                if (embed == null) {
                    Log.w(name, "No embed for $page")
                } else {
                    val supported = loadExtractor(embed, PLAYER_REFERER, subtitleCallback) { link ->
                        found.set(true)
                        callback(link)
                    }
                    if (!supported) Log.w(name, "No extractor for $embed")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(name, "Server failed for $page: ${e.message}")
            }
        }
        return found.get()
    }

    // Too many player requests from one IP bring up a captcha, so replays reuse the known embed.
    private val embeds = ConcurrentHashMap<String, String>()

    private suspend fun resolveEmbed(videoPage: Document): String? {
        val player = PornHoarderParser.playerUrl(videoPage, mainUrl) ?: return null
        embeds[player]?.let { return it }
        val answer = app.post(player, data = mapOf("play" to ""), referer = player).document
        if (PornHoarderParser.isCaptcha(answer)) throw ErrorLoadingException("the player asks for a captcha")
        return PornHoarderParser.embedUrl(answer, player)?.also { embeds[player] = it }
    }

    private suspend fun searchPage(query: String, sort: Int, date: Int, page: Int): Document {
        // servers[] repeats, which a Map body can't express.
        val form = FormBody.Builder().apply {
            PornHoarderParser.searchForm(query, sort, date, page).forEach { (key, value) -> add(key, value) }
        }.build()
        return app.post("$mainUrl/ajax_search.php", requestBody = form, referer = "$mainUrl/search/").document
    }

    private fun PornHoarderParser.Card.toSearchResponse(): SearchResponse =
        newMovieSearchResponse(title, url, TvType.NSFW) { posterUrl = poster }

    private companion object {
        const val TRENDING = "trending-videos"
        const val PLAYER_REFERER = "https://pornhoarder.net/"
    }
}
