package com.nropvox

import com.lagradost.api.Log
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
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Server-rendered JAV site with no JSON API: lists, search and details are HTML. The player is a first-party
 * iframe (`/embed/<slug>`) whose jwplayer config holds one HLS playlist. The `media8` host demands
 * `Referer: https://ltxjav.com/`; uncensored titles use a signed `media6` URL that expires, so it is resolved at play time.
 */
class LtxJav : MainAPI() {
    override var mainUrl = "https://ltxjav.com"
    override var name = "LtxJav"
    override var lang = "en"
    override val hasMainPage = true
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.NSFW)

    override val mainPage = mainPageOf(
        "videos" to "New Videos",
        "videos?category=ltx-restored" to "Jasna LTX Restored",
        "videos?category=uncensored" to "Uncensored",
        "videos?sort=views" to "Most Viewed",
        "videos?cat=korean-av" to "Korean AV",
        "videos?cat=chinese-av" to "Chinese AV",
        "videos?cat=drama" to "Drama",
        "videos?cat=amateur" to "Amateur",
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = app.get(LtxJavParser.listUrl(mainUrl, request.data, page)).document
        return newHomePageResponse(
            HomePageList(request.name, LtxJavParser.cards(doc, mainUrl).map { it.toSearchResponse() }, isHorizontalImages = true),
            hasNext = LtxJavParser.hasNext(doc)
        )
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        // The site returns up to 48 hits and ignores `page`; a later page would repeat the first.
        if (query.isBlank() || page > 1) return newSearchResponseList(emptyList(), false)
        val doc = app.get(LtxJavParser.searchUrl(mainUrl, query)).document
        return newSearchResponseList(LtxJavParser.cards(doc, mainUrl).map { it.toSearchResponse() }, false)
    }

    override suspend fun load(url: String): LoadResponse {
        val detail = LtxJavParser.detail(app.get(url).document, mainUrl)
            ?: throw ErrorLoadingException("LtxJav: no video found at $url")
        return newMovieLoadResponse(detail.title, url, TvType.NSFW, url) {
            posterUrl = detail.poster
            plot = LtxJavParser.plot(detail)
            tags = detail.tags
            duration = detail.minutes
            addActors(detail.idols)
            recommendations = detail.related.map { it.toSearchResponse() }
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val slug = LtxJavParser.slugOf(data) ?: return false
        val stream = coroutineScope {
            // The site has no subtitle tracks. SubtitleCat (from the JavExtractors plugin, a no-op without it)
            // is searched in parallel; the player waits for loadLinks, so cap how long it may take.
            val subtitles = LtxJavParser.subtitleCode(slug)?.let { code ->
                async {
                    try {
                        withTimeoutOrNull(SUBTITLE_TIMEOUT_MS) {
                            loadExtractor("https://subtitlecat.com/?query=$code", subtitleCallback, callback)
                        } ?: Log.w(name, "$slug: SubtitleCat timed out")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(name, "$slug: SubtitleCat failed: ${e.message}")
                    }
                }
            }
            val embed = LtxJavParser.embedUrl(mainUrl, slug)
            val stream = LtxJavParser.streamUrl(app.get(embed, referer = data).text) ?: LtxJavPlayer.playlistUrl(data)
            subtitles?.await()
            stream
        }
        if (stream == null) {
            Log.w(name, "$slug: no playlist from the embed page")
            return false
        }
        // Harmless for the signed host, required for media8 (403 without it), for the playlist and every segment.
        callback(newExtractorLink(name, "$name HLS", stream, ExtractorLinkType.M3U8) {
            quality = Qualities.Unknown.value
            referer = LtxJavParser.REFERER
            headers = mapOf("Referer" to LtxJavParser.REFERER)
        })
        return true
    }

    private companion object {
        const val SUBTITLE_TIMEOUT_MS = 8_000L
    }

    private fun LtxJavCard.toSearchResponse(): SearchResponse =
        newMovieSearchResponse(title, url, TvType.NSFW) { posterUrl = poster }
}
