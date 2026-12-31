package com.nropvox

import android.content.SharedPreferences
import android.util.Log
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.runAllAsync
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import com.lagradost.cloudstream3.utils.AppUtils.tryParseJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

internal const val JAVSTREAM_PREF_FILE = "JavStream"
internal const val JAVSTREAM_CATALOG_PREF = "catalog"

class JavStream(private val prefs: SharedPreferences) : MainAPI() {
    override var name = "JavStream"
    override val hasMainPage = true
    override var lang = "en"
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.NSFW)

    // Each site's own provider code, under this provider's name so its results and pages stay in JavStream.
    private val providers = HashMap<JavStreamCatalog, MainAPI>()

    private fun provider(catalog: JavStreamCatalog): MainAPI = synchronized(providers) {
        providers.getOrPut(catalog) {
            when (catalog) {
                JavStreamCatalog.SEXTB -> SexTB()
                JavStreamCatalog.MISSAV -> MissAV()
                JavStreamCatalog.SUPJAV -> SupJav()
                JavStreamCatalog.JAVTIFUL -> Javtiful()
            }.also { it.name = name }
        }
    }

    /** The one picked in the settings. It is read on every use, so switching needs no restart. */
    private val catalog: JavStreamCatalog
        get() = JavStreamCatalog.of(prefs.getString(JAVSTREAM_CATALOG_PREF, null))

    override var mainUrl: String
        get() = catalog.mainUrl
        set(_) {}

    override val mainPage get() = provider(catalog).mainPage

    // By the row, not the setting: rows of the previous catalog may still be on screen after a switch.
    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse? =
        provider(JavStreamCatalog.ofRow(request.data)).getMainPage(page, request)

    override suspend fun search(query: String, page: Int): SearchResponseList? = provider(catalog).search(query, page)

    // By the URL, so bookmarks and history keep opening after a switch.
    override suspend fun load(url: String): LoadResponse? {
        val source = JavStreamCatalog.ofUrl(url)
            ?: throw ErrorLoadingException("Saved from an old JavStream catalog. Search for the title again.")
        val response = provider(source).load(url) as? MovieLoadResponse ?: return null
        JavStreamSources.warmMyPikPak()
        response.dataUrl = JavStreamLinks(url, JavStreamParser.codeOf(response.name), response.dataUrl).toJson()
        return response
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val links = tryParseJson<JavStreamLinks>(data)
            ?: JavStreamParser.legacyLinks(data, JavStreamCatalog.SEXTB.mainUrl)
        val code = links.code
        // The page the title was opened from is played as it is; the other sites are searched by code.
        val opened = JavStreamCatalog.ofUrl(links.url)?.takeIf { links.data.isNotBlank() }
        if (code.isBlank() && opened == null) return false
        // The page extractors look the code up on SubtitleCat too, so the same file can arrive more than once.
        val subtitles = Collections.synchronizedSet(HashSet<String>())
        val subtitle: (SubtitleFile) -> Unit = { if (subtitles.add(it.url)) subtitleCallback(it) }
        val found = AtomicBoolean(false)
        val link: (ExtractorLink) -> Unit = { found.set(true); callback(it) }

        // The player starts only once every source has returned, so a stalled site may not hold it for long.
        fun source(site: String, resolve: suspend () -> Unit): suspend () -> Unit = {
            withTimeoutOrNull(SOURCE_TIMEOUT_MS) { resolve() } ?: Log.w(name, "$site: timed out")
        }

        fun search(site: String, resolve: suspend () -> Unit): suspend () -> Unit =
            source(site) { if (code.isNotBlank()) resolve() }

        fun catalogSite(site: JavStreamCatalog, resolve: suspend () -> Unit): suspend () -> Unit =
            if (site == opened) source(site.title) { provider(site).loadLinks(links.data, isCasting, subtitle, link) }
            else search(site.title, resolve)

        runAllAsync(
            search("SubtitleCat") { loadExtractor("https://subtitlecat.com/?query=$code", subtitle, link) },
            catalogSite(JavStreamCatalog.SEXTB) { JavStreamSources.sextb(code, subtitle, link) },
            catalogSite(JavStreamCatalog.JAVTIFUL) { JavStreamSources.javtiful(code, subtitle, link) },
            catalogSite(JavStreamCatalog.MISSAV) { JavStreamSources.missav(code, subtitle, link) },
            search("JavGG") { JavStreamSources.javgg(code, subtitle, link) },
            catalogSite(JavStreamCatalog.SUPJAV) { JavStreamSources.supjav(code, subtitle, link) },
            search("JavFC2") { JavStreamSources.javfc2(code, subtitle, link) },
            search("JavHD") { JavStreamSources.javhd(code, subtitle, link) },
            search("LtxJav") { JavStreamSources.ltxjav(code, link) },
            search("MyPikPak") { JavStreamSources.mypikpak(code, link) },
        )
        return found.get()
    }

    private companion object {
        const val SOURCE_TIMEOUT_MS = 15_000L
    }
}
