package com.nropvox

import android.util.Log
import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.addActors
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.runAllAsync
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import com.lagradost.cloudstream3.utils.AppUtils.tryParseJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

class JavStream : MainAPI() {
    override var mainUrl = "https://javdb.com"
    override var name = "JavStream"
    override val hasMainPage = true
    override var lang = "en"
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.NSFW)

    private val cloudflareInterceptor = CloudflareKiller()

    private val commonHeaders get() = mapOf(
        "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
        "Referer" to "$mainUrl/",
        "Accept-Language" to "en-US,en;q=0.9",
        "Cookie" to "over18=1; locale=en"
    )

    // "Censored" is left out: it lists the same titles as "Latest". Uncensored, FC2 and anime lists need a JavDB login; FC2 and uncensored titles are still found by search.
    override val mainPage = mainPageOf(
        "${mainUrl}/" to "Latest",
        "${mainUrl}/rankings/movies?p=daily&t=censored" to "Top Today",
        "${mainUrl}/rankings/movies?p=weekly&t=censored" to "Top This Week",
        "${mainUrl}/rankings/movies?p=monthly&t=censored" to "Top This Month",
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val document = app.get(
            JavStreamParser.pageUrl(request.data, page), headers = commonHeaders, interceptor = cloudflareInterceptor
        ).document
        val items = JavStreamParser.javdbItems(document, mainUrl).map { it.toSearchResult() }

        return newHomePageResponse(
            listOf(HomePageList(request.name, items)), hasNext = JavStreamParser.javdbHasNext(document)
        )
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        val encodedQuery = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        val url = JavStreamParser.pageUrl("$mainUrl/search?q=$encodedQuery&f=all", page)

        val document = app.get(url, headers = commonHeaders, interceptor = cloudflareInterceptor).document
        val items = JavStreamParser.javdbItems(document, mainUrl).map { it.toSearchResult() }

        if (items.isEmpty()) {
            Log.w("JavStream", "Search list returned empty! URL: $url")
        }

        return newSearchResponseList(items, hasNext = JavStreamParser.javdbHasNext(document))
    }

    private fun JavdbItem.toSearchResult(): SearchResponse =
        newMovieSearchResponse(JavStreamParser.javdbName(this), url, TvType.NSFW) {
            this.posterUrl = poster
        }

    override suspend fun load(url: String): LoadResponse? {
        val document = app.get(url, headers = commonHeaders, interceptor = cloudflareInterceptor).document
        val detail = JavStreamParser.javdbDetail(document, mainUrl) ?: return null
        JavStreamSources.warmMyPikPak()
        val code = JavStreamParser.normalizeCode(detail.code)

        return newMovieLoadResponse(
            JavStreamParser.javdbName(JavdbItem(url, detail.code, detail.title, null)),
            url, TvType.NSFW, JavStreamLinks(url, code).toJson()
        ) {
            this.posterUrl = detail.poster
            this.year = detail.year
            this.tags = detail.tags
            this.duration = detail.minutes
            this.score = detail.rating?.let { Score.from5(it) }
            this.recommendations = detail.related.map { it.toSearchResult() }
            addActors(detail.actors.map { Actor(it) })
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val links = tryParseJson<JavStreamLinks>(data) ?: JavStreamParser.legacyLinks(data, mainUrl)
        val code = links.code.ifBlank { return false }
        // The page extractors look the code up on SubtitleCat too, so the same file can arrive more than once.
        val subtitles = Collections.synchronizedSet(HashSet<String>())
        val subtitle: (SubtitleFile) -> Unit = { if (subtitles.add(it.url)) subtitleCallback(it) }
        val found = AtomicBoolean(false)
        val link: (ExtractorLink) -> Unit = { found.set(true); callback(it) }

        // The player starts only once every source has returned, so a stalled site may not hold it for long.
        fun source(site: String, resolve: suspend () -> Unit): suspend () -> Unit = {
            withTimeoutOrNull(SOURCE_TIMEOUT_MS) { resolve() } ?: Log.w(name, "$site: timed out")
        }
        runAllAsync(
            source("SubtitleCat") { loadExtractor("https://subtitlecat.com/?query=$code", subtitle, link) },
            source("SexTB") { JavStreamSources.sextb(code, subtitle, link) },
            source("Javtiful") { JavStreamSources.javtiful(code, subtitle, link) },
            source("MissAV") { JavStreamSources.missav(code, subtitle, link) },
            source("JavGG") { JavStreamSources.javgg(code, subtitle, link) },
            source("SupJav") { JavStreamSources.supjav(code, subtitle, link) },
            source("JavFC2") { JavStreamSources.javfc2(code, subtitle, link) },
            source("JavHD") { JavStreamSources.javhd(code, subtitle, link) },
            source("LtxJav") { JavStreamSources.ltxjav(code, link) },
            source("MyPikPak") { JavStreamSources.mypikpak(code, link) },
        )
        return found.get()
    }

    private companion object {
        const val SOURCE_TIMEOUT_MS = 15_000L
    }
}
