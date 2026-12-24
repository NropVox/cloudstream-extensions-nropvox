package com.nropvox

import android.content.SharedPreferences
import com.lagradost.api.Log
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SearchResponseList
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newSearchResponseList
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import com.lagradost.cloudstream3.utils.AppUtils.tryParseJson
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The "JAV-LTX合集" PikPak share: ~300 actress folders of restored LTX videos, reached through the user's
 * mypikpak-proxy Worker (same proxy and key as the MyPikPak provider, same preferences file).
 *
 * The share has no catalog JSON. The actress list is the folder listing itself (`/browse`, no restore); search matches
 * folder names, and video codes through the share's `JAV-LTX-汇总.xlsx` index (one `/play` restore per 6 hours, and
 * search falls back to names alone when it can't be had). A folder is a series whose episodes are its videos.
 */
class MyPikPakLtx(private val pref: SharedPreferences? = null) : MainAPI() {
    override var mainUrl = MyPikPakParser.SHARE_HOST
    override var name = "MyPikPak LTX"
    override var lang = "en"
    override val hasMainPage = true
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.NSFW)

    private val proxy: String
        get() = pref?.getString(MYPIKPAK_URL_PREF, null)?.trim()?.trimEnd('/')?.ifBlank { null } ?: MYPIKPAK_DEFAULT_PROXY

    private val apiKey: String
        get() = pref?.getString(MYPIKPAK_KEY_PREF, null)?.trim()?.ifBlank { null } ?: BuildConfig.MYPIKPAK_KEY

    private val share = MyPikPakLtxParser.SHARE_ID

    private val client = MyPikPakClient({ proxy }, { apiKey }, name, share)

    override val mainPage = mainPageOf(
        "popular" to "Most videos",
        "az" to "All actresses A-Z",
    )

    // ---- the actress list ----

    /** The actress folders, and the xlsx index file found on the way. */
    private class Library(val folders: List<MyPikPakLtxParser.LtxFolder>, val indexFile: ProxyBrowseItem?, val at: Long)

    private val libraryLock = Mutex()
    private var library: Library? = null

    /**
     * Finds the actress list by shape, not by name or id, so a renamed wrapper folder doesn't break it: from the share
     * root down, the first level holding a folder with [MyPikPakLtxParser.MIN_CATALOG_FOLDERS] or more sub-folders.
     * One caller at a time, so the home rows loading together share one walk (the client caches the listings).
     */
    private suspend fun library(): Library = libraryLock.withLock {
        library?.takeIf { System.currentTimeMillis() - it.at < LIBRARY_TTL_MS }?.let { return it }
        var level: List<String?> = listOf(null)
        var indexFile: ProxyBrowseItem? = null
        for (depth in 0 until MAX_DEPTH) {
            val listings = level.map { client.listFolder(it) }
            indexFile = indexFile ?: listings.flatten().firstOrNull { !it.isFolder && it.name.endsWith(".xlsx", ignoreCase = true) }
            val catalog = listings.firstOrNull { items -> items.count { it.isFolder } >= MyPikPakLtxParser.MIN_CATALOG_FOLDERS }
            if (catalog != null) {
                val folders = catalog.filter { it.isFolder }.map { MyPikPakLtxParser.parseFolder(it.id, it.name) }
                Log.i(name, "library: ${folders.size} folders, index file ${indexFile?.name}")
                return Library(folders, indexFile, System.currentTimeMillis()).also { library = it }
            }
            level = listings.flatten().filter { it.isFolder }.take(MAX_FANOUT).map { it.id }
            if (level.isEmpty()) break
        }
        throw ErrorLoadingException("Couldn't find the actress folders in the share")
    }

    // ---- the xlsx index ----

    private val sheetLock = Mutex()
    private var sheet: MyPikPakLtxParser.SheetIndex? = null
    private var sheetAt = 0L

    /** The index workbook's video names per folder, or null when it can't be had (failures are retried after 10 minutes). */
    private suspend fun sheetIndex(lib: Library): MyPikPakLtxParser.SheetIndex? = sheetLock.withLock {
        val age = System.currentTimeMillis() - sheetAt
        if (sheetAt != 0L && age < (if (sheet != null) SHEET_TTL_MS else SHEET_RETRY_MS)) return sheet
        val file = lib.indexFile
        sheet = try {
            if (file == null) null else withTimeoutOrNull(SHEET_TIMEOUT_MS) {
                val url = client.play(file.id, "original", waitSeconds = 20, attempts = 2).streams.firstOrNull { it.url.startsWith("http") }?.url
                    ?: throw ErrorLoadingException("no link for ${file.name}")
                val bytes = app.get(url, timeout = 60L).okhttpResponse.use { it.body.bytes() }
                MyPikPakLtxParser.parseIndexXlsx(bytes).also { Log.i(name, "index ${file.name}: ${it.videoCount} videos in ${it.videosByKey.size} folders") }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(name, "index unavailable: ${e.message}")
            null
        }
        sheetAt = System.currentTimeMillis()
        sheet
    }

    // ---- cards ----

    private fun folderUrl(folderId: String) = MyPikPakParser.shareUrl(MyPikPakParser.encodeSegment(folderId, share), shareId = share)

    private fun card(f: MyPikPakLtxParser.LtxFolder): SearchResponse {
        val title = f.videos?.let { "${f.name} · $it videos" } ?: f.name
        return newTvSeriesSearchResponse(title, folderUrl(f.id), TvType.NSFW)
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val folders = library().folders
        val ordered = when (request.data) {
            "popular" -> folders.sortedWith(compareByDescending<MyPikPakLtxParser.LtxFolder> { it.videos ?: 0 }.then(MyPikPakLtxParser.folderOrder))
            else -> folders.sortedWith(MyPikPakLtxParser.folderOrder)
        }
        return newHomePageResponse(
            HomePageList(request.name, ordered.page(page).map { card(it) }, isHorizontalImages = false),
            hasNext = page * PAGE_SIZE < ordered.size,
        )
    }

    override suspend fun search(query: String, page: Int): SearchResponseList {
        val lib = library()
        val byName = MyPikPakLtxParser.searchFolders(lib.folders, query)
        // A code or a title word is looked up in the xlsx index (null = unavailable, names only).
        val keys = sheetIndex(lib)?.keysFor(query).orEmpty()
        val byKey = lib.folders.filter { it.key != null }.associateBy { it.key }
        val byVideo = keys.mapNotNull { byKey[it] }.filter { f -> byName.none { it.id == f.id } }
        val all = (byName + byVideo).map { card(it) }
        return newSearchResponseList(all.page(page), hasNext = page * PAGE_SIZE < all.size)
    }

    // ---- load ----

    override suspend fun load(url: String): LoadResponse {
        val ref = MyPikPakParser.parseShareUrl(url) ?: throw ErrorLoadingException("Not a PikPak share URL: $url")
        val folderId = ref.folderId() ?: throw ErrorLoadingException("Open one of the actress folders")
        val items = client.listFolder(folderId)
        val videos = MyPikPakLtxParser.videosOf(items)
        if (videos.isEmpty()) {
            val subfolders = items.count { it.isFolder }
            throw ErrorLoadingException(if (subfolders > 0) "This folder holds $subfolders folders, open one of the actress folders" else "This folder has no videos")
        }
        val folder = library().folders.firstOrNull { it.id == folderId }
        val title = folder?.name ?: "PikPak folder"
        val episodes = videos.mapIndexed { i, f ->
            newEpisode(PikPlayData(share, listOf(PikPlayFile(f.id, f.name))).toJson()) {
                name = MyPikPakLtxParser.episodeTitle(f.name)
                episode = i + 1
                description = MyPikPakLtxParser.studioOf(f.name, folder?.name)
                runTime = f.duration?.takeIf { it > 0 }?.let { ((it + 30) / 60).toInt() }
            }
        }
        val gigabytes = videos.sumOf { it.size } / (1024.0 * 1024 * 1024)
        return newTvSeriesLoadResponse(title, url, TvType.NSFW, episodes) {
            plot = listOfNotNull(
                folder?.jp,
                "${videos.size} videos · %.1f GB".format(gigabytes),
            ).joinToString("\n")
            tags = episodes.mapNotNull { it.description }.distinct().take(8)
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
        // SubtitleCat (from the JavExtractors plugin, a no-op without it) is searched alongside the play calls.
        val emitted = coroutineScope {
            val subtitles = playData.files.firstNotNullOfOrNull { MyPikPakParser.extractCode(it.name) }?.let { code ->
                async {
                    try {
                        loadExtractor("https://subtitlecat.com/?query=$code", subtitleCallback, callback)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(name, "$code: SubtitleCat failed: ${e.message}")
                    }
                }
            }
            val count = client.emitLinks(playData.files, name, callback = callback)
            // The player starts only once this returns, so subtitles that are still loading get a few seconds and no more.
            if (subtitles != null && withTimeoutOrNull(SUBTITLE_GRACE_MS) { subtitles.await() } == null) {
                Log.w(name, "SubtitleCat is slow, playing without it")
                subtitles.cancel()
            }
            count
        }
        if (emitted == 0) throw ErrorLoadingException("mypikpak-proxy gave no playable link")
        return emitted > 0
    }

    private fun <T> List<T>.page(page: Int): List<T> = drop((page - 1).coerceAtLeast(0) * PAGE_SIZE).take(PAGE_SIZE)

    companion object {
        private const val PAGE_SIZE = 40
        private const val MAX_DEPTH = 4
        private const val MAX_FANOUT = 8
        private const val LIBRARY_TTL_MS = 10 * 60 * 1000L
        private const val SHEET_TTL_MS = 6 * 60 * 60 * 1000L
        private const val SHEET_RETRY_MS = 10 * 60 * 1000L
        private const val SHEET_TIMEOUT_MS = 45_000L
        private const val SUBTITLE_GRACE_MS = 3_000L
    }
}
