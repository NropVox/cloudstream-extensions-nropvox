package com.nropvox

import android.content.SharedPreferences
import com.lagradost.api.Log
import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.ActorData
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import com.lagradost.cloudstream3.utils.AppUtils.tryParseJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder

const val MYPIKPAK_PREF_FILE = "MyPikPak"
const val MYPIKPAK_KEY_PREF = "proxy_api_key"
const val MYPIKPAK_URL_PREF = "proxy_url"
const val MYPIKPAK_DEFAULT_PROXY = "https://mypikpak-proxy.istarvin.workers.dev"

/**
 * One public PikPak share (the "JAV LTX 98Tang" share), reached through the user's mypikpak-proxy Worker.
 * PikPak's own API needs a minted captcha token per call and caps share links at ~57 % of a file, so every call goes
 * to the proxy: `/browse` lists folders, `/play` restores a file into the proxy's PikPak account and returns uncapped
 * signed URLs. Covers, actresses, studios and ratings come from `pikpak-catalog-<date>.json`, which the share keeps
 * in its "TamperMonkey Filter" folder; the rows and search are built from it without any proxy call.
 */
class MyPikPak(private val pref: SharedPreferences? = null) : MainAPI() {
    override var mainUrl = MyPikPakParser.SHARE_HOST
    override var name = "MyPikPak"
    override var lang = "ja"
    override val hasMainPage = true
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.NSFW)

    private val share = MyPikPakParser.SHARE_ID

    private val proxy: String
        get() = pref?.getString(MYPIKPAK_URL_PREF, null)?.trim()?.trimEnd('/')?.ifBlank { null } ?: MYPIKPAK_DEFAULT_PROXY

    private val apiKey: String
        get() = pref?.getString(MYPIKPAK_KEY_PREF, null)?.trim()?.ifBlank { null } ?: BuildConfig.MYPIKPAK_KEY

    override val mainPage = mainPageOf(
        "new" to "New",
        "latest" to "Latest added",
        "top" to "Top rated",
        "collections" to "Daily updates",
        "actresses" to "Actresses",
    )

    // ---- proxy ----

    private fun headers(): Map<String, String> {
        if (apiKey.isBlank()) throw ErrorLoadingException("Set the mypikpak-proxy API key in MyPikPak's settings")
        return mapOf("Authorization" to "Bearer $apiKey", "Accept" to "application/json")
    }

    private suspend fun proxyGet(path: String, timeout: Long = 30L): Pair<Int, String> {
        val res = app.get("$proxy$path", headers = headers(), timeout = timeout)
        if (res.code == 401) throw ErrorLoadingException("mypikpak-proxy rejected the API key (401)")
        return res.code to res.text
    }

    private val folderCache = HashMap<String, Pair<Long, List<ProxyBrowseItem>>>()
    private val folderLock = Mutex()

    /** Every item of a share folder (all pages); null = the share root. Cached for [FOLDER_TTL_MS]. */
    private suspend fun listFolder(folderId: String?): List<ProxyBrowseItem> {
        val key = folderId ?: ""
        folderLock.withLock { folderCache[key]?.takeIf { now() - it.first < FOLDER_TTL_MS }?.let { return it.second } }
        val out = ArrayList<ProxyBrowseItem>()
        var token = ""
        for (page in 0 until MAX_PAGES) {
            val path = "/browse/$share" + (folderId?.let { "/$it" } ?: "") + "?limit=100" +
                (if (token.isNotEmpty()) "&page_token=" + URLEncoder.encode(token, "UTF-8") else "")
            val (code, body) = proxyGet(path)
            if (code !in 200..299) throw ErrorLoadingException("mypikpak-proxy browse answered HTTP $code: ${body.take(200)}")
            val parsed = MyPikPakParser.parseBrowse(body)
            out += parsed.items
            token = parsed.nextPageToken
            if (token.isEmpty()) break
        }
        folderLock.withLock { folderCache[key] = now() to out }
        return out
    }

    private suspend fun play(fileId: String, quality: String = "auto"): ProxyPlay {
        var last: ProxyPlay? = null
        repeat(PLAY_ATTEMPTS) { attempt ->
            val (code, body) = proxyGet("/play/$share/$fileId?format=json&quality=$quality&wait=25", timeout = 45L)
            val parsed = runCatching { MyPikPakParser.parsePlay(body) }.getOrNull()
                ?: throw ErrorLoadingException("mypikpak-proxy play answered HTTP $code")
            if (code in 200..299 && parsed.status != "restoring") return parsed
            if (parsed.status != "restoring" && parsed.error != "restoring") {
                throw ErrorLoadingException("mypikpak-proxy: ${parsed.error ?: code} ${parsed.message.orEmpty()}".trim())
            }
            last = parsed
            Log.i(name, "file $fileId still restoring (attempt ${attempt + 1})")
            delay(((parsed.retryAfter ?: 2).coerceIn(1, 10)) * 1000L)
        }
        throw ErrorLoadingException("PikPak is still copying ${last?.name ?: fileId}, try again in a minute")
    }

    // ---- catalog ----

    private val catalogLock = Mutex()
    private var catalogAt = 0L
    private var catalogIndex: PikCatalogIndex? = null

    /** The newest catalog JSON of the share, downloaded through the proxy at most every [CATALOG_TTL_MS]. */
    private suspend fun catalog(): PikCatalogIndex = catalogLock.withLock {
        catalogIndex?.takeIf { now() - catalogAt < CATALOG_TTL_MS }?.let { return it }
        try {
            val top = listFolder(null).firstOrNull { it.isFolder } ?: throw ErrorLoadingException("share root is empty")
            val filterFolder = listFolder(top.id).firstOrNull { it.isFolder && MyPikPakParser.isFilterFolder(it.name) }
                ?: throw ErrorLoadingException("no catalog folder in the share")
            val file = MyPikPakParser.latestCatalog(listFolder(filterFolder.id))
                ?: throw ErrorLoadingException("no pikpak-catalog JSON in ${filterFolder.name}")
            val url = play(file.id, "original").streams.firstOrNull { it.url.startsWith("http") }?.url
                ?: throw ErrorLoadingException("no link for ${file.name}")
            val index = PikCatalogIndex(MyPikPakParser.parseCatalog(app.get(url, timeout = 60L).text))
            Log.i(name, "catalog ${file.name}: ${index.entries.size} movies, ${index.catalog.folders.size} folders")
            catalogIndex = index
            catalogAt = now()
            index
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // Keep serving a stale catalog rather than an empty home page.
            catalogIndex?.also { Log.w(name, "catalog refresh failed, keeping the old one: ${e.message}") } ?: throw e
        }
    }

    // ---- cards ----

    private fun PikCatalogIndex.card(e: PikCatalogIndex.Entry): SearchResponse {
        val actress = actressesOf(e.movie).firstOrNull()?.name
        val title = listOfNotNull(e.code, actress).joinToString(" · ")
        return newMovieSearchResponse(title, MyPikPakParser.shareUrl(pathOf(e.movie), e.code), TvType.NSFW) {
            posterUrl = e.movie.coverUrl?.takeIf { it.startsWith("https://") }
        }
    }

    private fun folderCard(f: PikCatalogIndex.FolderEntry): SearchResponse =
        newTvSeriesSearchResponse(f.folder.name, MyPikPakParser.shareUrl(f.folder.path), TvType.NSFW) {
            posterUrl = f.cover
        }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val index = catalog()
        val (cards, horizontal, total) = when (request.data) {
            "new" -> Triple(index.flaggedNew.page(page).map { index.card(it) }, true, index.flaggedNew.size)
            "latest" -> Triple(index.latest.page(page).map { index.card(it) }, true, index.latest.size)
            "top" -> Triple(index.topRated.page(page).map { index.card(it) }, true, index.topRated.size)
            "collections" -> Triple(index.collectionFolders.page(page).map { folderCard(it) }, true, index.collectionFolders.size)
            "actresses" -> Triple(index.actressFolders.page(page).map { folderCard(it) }, false, index.actressFolders.size)
            else -> Triple(emptyList(), true, 0)
        }
        return newHomePageResponse(
            HomePageList(request.name, cards, isHorizontalImages = horizontal),
            hasNext = page * PAGE_SIZE < total,
        )
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        val index = catalog()
        val all = index.searchFolders(query).map { folderCard(it) } + index.search(query).map { index.card(it) }
        return newSearchResponseList(all.page(page), hasNext = page * PAGE_SIZE < all.size)
    }

    // ---- load ----

    override suspend fun load(url: String): LoadResponse {
        val ref = MyPikPakParser.parseShareUrl(url) ?: throw ErrorLoadingException("Not a PikPak share URL: $url")
        val index = catalog()
        return if (ref.code != null) loadMovie(index, ref, url) else loadFolder(index, ref, url)
    }

    private suspend fun loadMovie(index: PikCatalogIndex, ref: MyPikPakParser.ShareRef, url: String): LoadResponse {
        val code = ref.code!!
        val files = MyPikPakParser.filesForCode(listFolder(ref.folderId()), code)
        if (files.isEmpty()) throw ErrorLoadingException("$code is not in its PikPak folder any more")
        val entry = index.find(code)
        val movie = entry?.movie
        val main = files.first()
        val data = PikPlayData(ref.shareId, files.map { PikPlayFile(it.id, it.name) }).toJson()
        val actresses = movie?.let { index.actressesOf(it) }.orEmpty()
        val studio = index.studioOf(code)?.name
        return newMovieLoadResponse(MyPikPakParser.cleanTitle(main.name), url, TvType.NSFW, data) {
            posterUrl = movie?.coverUrl?.takeIf { it.startsWith("https://") }
            plot = buildList {
                if (actresses.isNotEmpty()) add(actresses.joinToString(", ") { a -> listOfNotNull(a.name, a.jp?.ifBlank { null }).joinToString(" ") })
                studio?.let { add("Studio: $it") }
                movie?.d?.let { add("Added $it") }
                movie?.r?.takeIf { it > 0 }?.let { add("javdb %.2f/5 (%d votes)".format(it, movie.v ?: 0)) }
                if (files.size > 1) add("${files.size} files: " + files.joinToString(" · ") { MyPikPakParser.variantLabel(it.name) ?: "main" })
            }.joinToString("\n")
            tags = listOfNotNull(studio, if (movie?.n == 1) "New" else null)
            score = movie?.r?.takeIf { it > 0 }?.let { Score.from10(it * 2) }
            duration = main.duration?.takeIf { it > 0 }?.let { ((it + 30) / 60).toInt() }
            actors = actresses.map { ActorData(Actor(it.name, it.i?.takeIf { u -> u.startsWith("https://") })) }
        }
    }

    private suspend fun loadFolder(index: PikCatalogIndex, ref: MyPikPakParser.ShareRef, url: String): LoadResponse {
        val folderId = ref.folderId()
        val folder = index.catalog.folders.values.firstOrNull { it.path.trim('/') == ref.segments.joinToString("/") }
        val files = listFolder(folderId).filter { !it.isFolder && MyPikPakParser.isVideo(it.name) }
        if (files.isEmpty()) throw ErrorLoadingException("This folder has no videos")
        val episodes = files.mapIndexed { i, f ->
            val entry = MyPikPakParser.extractCode(f.name)?.let { index.find(it) }
            newEpisode(PikPlayData(ref.shareId, listOf(PikPlayFile(f.id, f.name))).toJson()) {
                name = MyPikPakParser.cleanTitle(f.name)
                episode = i + 1
                posterUrl = entry?.movie?.coverUrl?.takeIf { it.startsWith("https://") }
                runTime = f.duration?.takeIf { it > 0 }?.let { ((it + 30) / 60).toInt() }
            }
        }
        val actress = folder?.a?.let { index.catalog.actresses[it.toString()] }
        return newTvSeriesLoadResponse(folder?.name ?: "PikPak folder", url, TvType.NSFW, episodes) {
            posterUrl = actress?.i?.takeIf { it.startsWith("https://") } ?: episodes.firstNotNullOfOrNull { it.posterUrl }
            plot = "${files.size} videos"
            actress?.let { actors = listOf(ActorData(Actor(it.name, it.i?.takeIf { u -> u.startsWith("https://") }))) }
        }
    }

    // ---- links ----

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val playData = tryParseJson<PikPlayData>(data) ?: return false
        if (playData.files.isEmpty()) return false
        val results = coroutineScope {
            // SubtitleCat (from the JavExtractors plugin, a no-op without it) is searched alongside the play calls.
            val subtitles = playData.files.firstNotNullOfOrNull { MyPikPakParser.extractCode(it.name) }?.let { code ->
                async {
                    try {
                        withTimeoutOrNull(SUBTITLE_TIMEOUT_MS) {
                            loadExtractor("https://subtitlecat.com/?query=$code", subtitleCallback, callback)
                        } ?: Log.w(name, "$code: SubtitleCat timed out")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(name, "$code: SubtitleCat failed: ${e.message}")
                    }
                }
            }
            val played = playData.files.map { file ->
                async {
                    try {
                        file to play(file.id)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Log.w(name, "play ${file.id} failed: ${e.message}")
                        null
                    }
                }
            }.awaitAll().filterNotNull()
            subtitles?.await()
            played
        }
        var emitted = 0
        // Originals of every file first, then the HLS transcodes, so the original is always the default pick.
        val ordered = results.flatMap { (file, result) -> MyPikPakParser.linkSpecs(result).map { file to it } }
            .sortedBy { it.second.hls }
        for ((file, spec) in ordered) {
            val variant = if (playData.files.size > 1) MyPikPakParser.variantLabel(file.name) ?: "main" else null
            val label = listOfNotNull(name, variant, spec.label).joinToString(" ")
            callback(
                newExtractorLink(name, label, spec.url, if (spec.hls) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO) {
                    quality = spec.rank
                }
            )
            emitted++
        }
        if (emitted == 0 && playData.files.isNotEmpty()) throw ErrorLoadingException("mypikpak-proxy gave no playable link")
        return emitted > 0
    }

    private fun <T> List<T>.page(page: Int): List<T> = drop((page - 1).coerceAtLeast(0) * PAGE_SIZE).take(PAGE_SIZE)

    private fun now() = System.currentTimeMillis()

    companion object {
        private const val PAGE_SIZE = 40
        private const val MAX_PAGES = 20
        private const val PLAY_ATTEMPTS = 3
        private const val SUBTITLE_TIMEOUT_MS = 20_000L
        private const val FOLDER_TTL_MS = 10 * 60 * 1000L
        private const val CATALOG_TTL_MS = 6 * 60 * 60 * 1000L
    }
}
