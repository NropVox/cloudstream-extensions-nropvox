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
import com.lagradost.cloudstream3.network.WebViewResolver
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink

/**
 * WordPress JAV site (theme `retrotube`). Each post plays one default server: an x.videplay.us embed whose inline
 * fallback names a master playlist. Its segments are TikTok CDN files disguised as PNG, which the player probes itself.
 */import kotlinx.coroutines.CancellationException

class JavCC : MainAPI() {
    override var mainUrl = "https://javcc.me"
    override var name = "JavCC"
    override var lang = "en"
    override val hasMainPage = true
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.NSFW)

    override val mainPage = mainPageOf(
        "?filter=latest" to "Latest",
        "?filter=most-viewed" to "Most Viewed",
        "?filter=popular" to "Popular",
        "category/censored" to "Censored",
        "category/reducing-mosaic" to "Reducing Mosaic",
        "category/english-subtitle" to "English Subtitle",
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = app.get(JavCCParser.listUrl(mainUrl, request.data, page)).document
        return newHomePageResponse(
            HomePageList(request.name, JavCCParser.cards(doc).map { it.toSearchResponse() }, isHorizontalImages = true),
            hasNext = JavCCParser.hasNext(doc)
        )
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        if (query.isBlank()) return newSearchResponseList(emptyList(), false)
        val doc = app.get(JavCCParser.searchUrl(mainUrl, query, page)).document
        if (JavCCParser.isNothingFound(doc)) return newSearchResponseList(emptyList(), false)
        return newSearchResponseList(JavCCParser.cards(doc).map { it.toSearchResponse() }, JavCCParser.hasNext(doc))
    }

    override suspend fun load(url: String): LoadResponse {
        val detail = JavCCParser.detail(app.get(url).document)
            ?: throw ErrorLoadingException("JavCC: no video found at $url")
        return newMovieLoadResponse(detail.title, url, TvType.NSFW, url) {
            posterUrl = detail.poster
            plot = detail.plot
            year = detail.year
            duration = detail.minutes
            tags = detail.tags
            addActors(detail.actors)
            recommendations = detail.related.map { it.toSearchResponse() }
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val embed = JavCCParser.embedUrl(app.get(data).text)
        if (embed == null) {
            // Some posts show "Failed to retrieve JSON content" in place of the player.
            Log.w(name, "no player on $data")
            return false
        }
        // The embed host is slow at times; don't let the plain request use up the WebView's turn.
        val embedPage = try {
            app.get(embed, referer = "$mainUrl/", timeout = 10L).text
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
        val master = JavCCParser.masterUrl(embedPage) ?: sniffPlaylist(embed, "$mainUrl/")
        if (master == null) {
            Log.w(name, "no master playlist in $embed")
            return false
        }
        val embedOrigin = JavCCParser.origin(embed) ?: "$mainUrl/"
        // A few old posts name a master that 404s; a network error alone still lets the player try.
        val playlist = runCatching { app.get(master, referer = embedOrigin).text }.getOrNull()
        if (playlist != null && !JavCCParser.isPlaylist(playlist)) {
            Log.w(name, "master playlist is dead for $data: ${playlist.take(60)}")
            return false
        }
        // Segments sit behind fake .png names, which M3u8Helper rejects, so the player probes the playlist itself.
        callback(newExtractorLink(name, name, master, ExtractorLinkType.M3U8) {
            referer = embedOrigin
            quality = playlist?.let(JavCCParser::masterHeight) ?: Qualities.Unknown.value
        })
        return true
    }

    /**
     * Newer embeds decrypt the playlist address in the page's own player, so the page runs in a WebView until the
     * player asks for it.
     */
    private suspend fun sniffPlaylist(embed: String, referer: String): String? = WebViewResolver(
        interceptUrl = Regex("""\.m3u8"""),
        userAgent = null,
        useOkhttp = false,
        // On mobile the player fetches nothing until Play is pressed. Runs repeatedly while the page loads.
        script = PRESS_PLAY,
        timeout = SNIFF_TIMEOUT_MS,
    ).resolveUsingWebView(embed, referer = referer).first?.url?.toString()

    private companion object {
        const val SNIFF_TIMEOUT_MS = 30_000L
        const val PRESS_PLAY = "try { var p = jwplayer(); if (p.getState() !== 'playing') { p.setMute(true); p.play(); } } catch (e) {}"
    }

    private fun JavCCCard.toSearchResponse(): SearchResponse =
        newMovieSearchResponse(title, url, TvType.NSFW) { posterUrl = poster }
}
