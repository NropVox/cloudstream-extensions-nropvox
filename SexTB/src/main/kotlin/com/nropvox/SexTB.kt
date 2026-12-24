package com.nropvox

import android.util.Log
import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.addActors
import com.lagradost.cloudstream3.LoadResponse.Companion.addTrailer
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchQuality
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.nicehttp.NiceResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jsoup.nodes.Document

class SexTB : MainAPI() {
    override var mainUrl = "https://sextb.net"
    override var name = "SexTB"
    override val hasMainPage = true
    override var lang = "en"
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.NSFW)

    private val cloudflareInterceptor = CloudflareKiller()

    // The site answers a short or missing User-Agent with an "Access Restricted" page.
    private val commonHeaders = mapOf(
        "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
        "Referer" to "$mainUrl/",
        "Accept-Language" to "en-US,en;q=0.9"
    )

    // List URLs without the site's random slug suffix redirect to the real one, `/pg-N` and the query included.
    override val mainPage = mainPageOf(
        "$mainUrl/new-releases" to "New Releases",
        "$mainUrl/jav-uncensored?genre=all&studio=all&quality=all&year=all&sort=viewed" to "Uncensored",
        "$mainUrl/genre/ltx-encode" to "LTX Decensored",
        "$mainUrl/genre/uncensored-leaked" to "Uncensored Leaked",
        "$mainUrl/jav-subtitle" to "English Subtitle",
        "$mainUrl/jav-censored" to "Censored",
        "$mainUrl/jav-amateur" to "Amateur",
        "$mainUrl/studio/fc2ppv" to "FC2PPV",
        "$mainUrl/studio/caribbeancom" to "Caribbeancom",
        "$mainUrl/studio/1pondo" to "1Pondo",
        "$mainUrl/studio/heyzo" to "Heyzo",
        "$mainUrl/genre/beautiful-girl" to "Beautiful Girl",
        "$mainUrl/genre/creampie" to "Creampie",
        "$mainUrl/genre/big-tits" to "Big Tits",
        "$mainUrl/genre/cheating-wife" to "Cheating Wife",
    )

    /** The site answers 429 for a minute after about 25 requests. */
    private suspend fun fetch(url: String): NiceResponse {
        val response = app.get(url, headers = commonHeaders, interceptor = cloudflareInterceptor)
        if (response.code == 429) throw ErrorLoadingException("SexTB is limiting requests, try again in a minute")
        return response
    }

    private val menuLock = Mutex()
    private var menuLinks: Map<String, String> = emptyMap()

    /** Fifteen rows and a redirect for each would pass the request limit, so the redirects are looked up in the site's menu. */
    private suspend fun realUrl(url: String): String = menuLock.withLock {
        if (menuLinks.isEmpty()) menuLinks = SexTBParser.menuLinks(fetch("$mainUrl/new-releases").document, mainUrl)
        menuLinks[url] ?: url
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val document = try {
            fetch(SexTBParser.listUrl(realUrl(request.data), page)).document
        } catch (e: ErrorLoadingException) {
            // One failed row would take the whole home page down with it.
            Log.w(name, "${request.name}: ${e.message}")
            return newHomePageResponse(listOf(HomePageList(request.name, emptyList())), hasNext = false)
        }
        val items = SexTBParser.cards(document, mainUrl).map { it.toSearchResponse() }
        return newHomePageResponse(listOf(HomePageList(request.name, items)), hasNext = SexTBParser.hasNext(document))
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        if (SexTBParser.searchSlug(query).isEmpty()) return newSearchResponseList(emptyList(), hasNext = false)
        val url = SexTBParser.searchUrl(mainUrl, query, page)
        val document = fetch(url).document
        val items = SexTBParser.cards(document, mainUrl).map { it.toSearchResponse() }
        if (items.isEmpty()) Log.i("STB_Search", "No results for $url")
        return newSearchResponseList(items, hasNext = SexTBParser.hasNext(document))
    }

    private fun SexTBCard.toSearchResponse(): SearchResponse =
        newMovieSearchResponse(title, url, TvType.NSFW) {
            this.posterUrl = poster
            this.quality = if (hd) SearchQuality.HD else null
        }

    override suspend fun load(url: String): LoadResponse? {
        val res = fetch(url)
        val document = res.document
        val detail = SexTBParser.detail(document, mainUrl) ?: return null

        val plot = listOfNotNull(
            detail.plot,
            detail.japaneseTitle,
            detail.directors.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "Director: "),
            detail.series?.let { "Series: $it" },
        ).joinToString("\n\n").takeIf { it.isNotEmpty() }

        // Other versions of the same code (censored / LTX decensored / subtitled) come first: each has its own players.
        val recommendations = (SexTBParser.versions(document, mainUrl) +
            loadRelated(SexTBParser.filmId(res.text, document), url))
            .filter { it.url != url }
            .distinctBy { it.url }
            .map { it.toSearchResponse() }

        return newMovieLoadResponse(detail.title, url, TvType.NSFW, url) {
            this.posterUrl = detail.poster
            this.plot = plot
            this.year = detail.year
            this.duration = detail.durationMinutes
            this.tags = (detail.genres + detail.studio + detail.labels).distinct()
            this.recommendations = recommendations
            addActors(detail.cast.map { Actor(it) })
            // The trailer is a player embed on a JavExtractors host, or a direct file.
            detail.trailer?.let { trailer ->
                try {
                    addTrailer(trailer, "$mainUrl/", addRaw = trailer.endsWith(".mp4") || trailer.endsWith(".m3u8"))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.i("STB_Load", "trailer: ${e.message}")
                }
            }
        }
    }

    /** The related list is a POST to `/ajax/relatedAjax` (JSON); the old `/ajax/related/<id>` is a 404 now. */
    private suspend fun loadRelated(filmId: String?, pageUrl: String): List<SexTBCard> {
        if (filmId == null) return emptyList()
        val headers = commonHeaders + mapOf(
            "Referer" to pageUrl,
            "Origin" to mainUrl,
            "X-Requested-With" to "XMLHttpRequest",
        )
        return try {
            val related = SexTBParser.related(
                app.post(
                    "$mainUrl/ajax/relatedAjax", headers = headers, interceptor = cloudflareInterceptor,
                    data = mapOf("pg" to "1", "filmId" to filmId),
                ).text,
                mainUrl,
            )
            related.ifEmpty {
                val html = app.post(
                    "$mainUrl/ajax/recommendAjax", headers = headers, interceptor = cloudflareInterceptor,
                    data = mapOf("pg" to "1", "filmId" to filmId),
                ).document
                SexTBParser.cards(html, mainUrl)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i("STB_Load", "related: ${e.message}")
            emptyList()
        }
    }

    // Resolved by the JavExtractors plugin's SexTBPage, which JavStream shares. The referer tells it that SexTB itself is
    // asking, so it may show why the site refuses to play.
    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        var found = false
        loadExtractor(data, "$mainUrl/", subtitleCallback) { found = true; callback(it) }
        return found
    }
}
