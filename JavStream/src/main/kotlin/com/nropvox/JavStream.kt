package com.nropvox

import android.util.Log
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
import com.lagradost.cloudstream3.app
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class JavStream : MainAPI() {
    override var mainUrl = "https://theporndb.net"
    override var name = "JavStream"
    override val hasMainPage = true
    override var lang = "en"
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.NSFW)

    // `orderBy`, then the studio's TPDB site ids. TPDB has no rankings, so the rows after the first two are studios. It
    // files S1 and Moodyz under two sites each (the second one holds most of the new titles), which one row joins.
    override val mainPage = mainPageOf(
        "recently_released" to "New Releases",
        "recently_created" to "Recently Added",
        "recently_released|9510,75186" to "S1 NO.1 STYLE",
        "recently_released|9577,76545" to "Moodyz",
        "recently_released|9534" to "Idea Pocket",
        "recently_released|9623" to "Madonna",
        "recently_released|3216" to "Prestige",
        "recently_released|2872" to "SOD Create",
        "recently_released|9541" to "Faleno",
        "recently_released|3119" to "HEYZO (Uncensored)",
    )

    private suspend fun api(path: String): String {
        if (BuildConfig.PORNDB_API_KEY.isBlank()) throw ErrorLoadingException("This build has no ThePornDB API key")
        val response = app.get(
            "$API/$path",
            headers = mapOf("Authorization" to "Bearer ${BuildConfig.PORNDB_API_KEY}", "Accept" to "application/json")
        )
        return when (response.code) {
            in 200..299 -> response.text
            401, 403 -> throw ErrorLoadingException("ThePornDB refused the API key (HTTP ${response.code})")
            else -> throw ErrorLoadingException("ThePornDB answered HTTP ${response.code}")
        }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        // TPDB lists announced titles too, dated up to years ahead; no site has those yet.
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val query = "jav?orderBy=${request.data.substringBefore('|')}&date=$today&date_operation=%3C%3D&per_page=$PER_PAGE&page=$page"
        val sites = request.data.substringAfter('|', "").split(',')
        val lists = coroutineScope {
            sites.map { site ->
                async { JavStreamParser.tpdbList(api(if (site.isEmpty()) query else "$query&site_id=$site")) }
            }.awaitAll()
        }
        val titles = lists.flatMap { it.data }.let { all -> if (lists.size > 1) all.sortedByDescending { it.date } else all }
        return newHomePageResponse(
            listOf(HomePageList(request.name, cards(titles), isHorizontalImages = true)), hasNext = lists.any { it.links?.next != null }
        )
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        val q = URLEncoder.encode(JavStreamParser.tpdbQuery(query), "UTF-8")
        val list = JavStreamParser.tpdbList(api("jav?q=$q&per_page=$PER_PAGE&page=$page"))
        return newSearchResponseList(cards(list.data), hasNext = list.links?.next != null)
    }

    private fun cards(titles: List<TpdbTitle>): List<SearchResponse> = JavStreamParser.tpdbCards(titles).map { title ->
        newMovieSearchResponse(JavStreamParser.tpdbName(title), "$mainUrl/jav/${title.id}", TvType.NSFW) {
            this.posterUrl = JavStreamParser.tpdbCover(title)
        }
    }

    override suspend fun load(url: String): LoadResponse? = coroutineScope {
        val id = JavStreamParser.tpdbId(url, mainUrl)
            ?: throw ErrorLoadingException("Saved from the old JavDB catalog. Search for the title again.")
        val similar = async {
            try {
                JavStreamParser.tpdbList(api("jav/$id/similar")).data
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(name, "Similar titles: ${e.message}")
                emptyList()
            }
        }
        val title = JavStreamParser.tpdbTitle(api("jav/$id")) ?: throw ErrorLoadingException("ThePornDB has no such title")
        JavStreamSources.warmMyPikPak()
        val code = JavStreamParser.tpdbCode(title)
        val related = similar.await().filter { JavStreamParser.tpdbCode(it) != code }

        newMovieLoadResponse(
            JavStreamParser.tpdbName(title), url, TvType.NSFW, JavStreamLinks(url, code).toJson()
        ) {
            this.posterUrl = JavStreamParser.tpdbCover(title)
            this.backgroundPosterUrl = title.background?.large
            this.plot = title.description?.ifBlank { null }
            this.year = title.date?.take(4)?.toIntOrNull()
            this.tags = title.tags?.mapNotNull { it.name }
            this.duration = title.duration?.let { it / 60 }?.takeIf { it > 0 }
            this.recommendations = cards(related)
            addActors(JavStreamParser.tpdbActors(title).map { (name, image) -> Actor(name, image) })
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
        const val API = "https://api.theporndb.net"
        const val PER_PAGE = 25 // the most /jav allows
        const val SOURCE_TIMEOUT_MS = 15_000L
    }
}
