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
import com.lagradost.cloudstream3.utils.loadExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * One public PikPak share (the "JAV LTX 98Tang" share, shown as "98Tang PikPak"), reached through the user's mypikpak-proxy Worker.
 * PikPak's own API needs a minted captcha token per call and caps share links at ~57 % of a file, so every call goes
 * to the proxy: `/browse` lists folders, `/play` restores a file into the proxy's PikPak account and returns uncapped
 * signed URLs. Covers, actresses, studios and ratings come from `pikpak-catalog-<date>.json`, which the share keeps
 * in its "TamperMonkey Filter" folder; the rows and search are built from it without any proxy call.
 */
class MyPikPak(private val pref: SharedPreferences? = null, cacheDir: File? = null) : MainAPI() {
    override var mainUrl = MyPikPakParser.SHARE_HOST
    override var name = "98Tang PikPak"
    override var lang = "en"
    override val hasMainPage = true
    override val hasQuickSearch = false
    override val supportedTypes = setOf(TvType.NSFW)

    private val proxy: String
        get() = pref?.getString(MYPIKPAK_URL_PREF, null)?.trim()?.trimEnd('/')?.ifBlank { null } ?: MYPIKPAK_DEFAULT_PROXY

    private val apiKey: String
        get() = pref?.getString(MYPIKPAK_KEY_PREF, null)?.trim()?.ifBlank { null } ?: BuildConfig.MYPIKPAK_KEY

    private val client = MyPikPakClient({ proxy }, { apiKey }, name, cacheDir = { cacheDir })

    override val mainPage = mainPageOf(
        "new" to "New",
        "latest" to "Latest added",
        "top" to "Top rated",
        "collections" to "Daily updates",
        "actresses" to "Actresses",
    )

    private suspend fun listFolder(folderId: String?) = client.listFolder(folderId)

    private suspend fun catalog() = client.catalog()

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
            val count = client.emitLinks(playData.files, name, preferHls = true, callback = callback)
            // The player starts only once this returns, so subtitles that are still loading get a few seconds and no more.
            if (subtitles != null && withTimeoutOrNull(SUBTITLE_GRACE_MS) { subtitles.await() } == null) {
                Log.w(name, "SubtitleCat is slow, playing without it")
                subtitles.cancel()
            }
            count
        }
        if (emitted == 0 && playData.files.isNotEmpty()) throw ErrorLoadingException("mypikpak-proxy gave no playable link")
        return emitted > 0
    }

    private fun <T> List<T>.page(page: Int): List<T> = drop((page - 1).coerceAtLeast(0) * PAGE_SIZE).take(PAGE_SIZE)

    companion object {
        private const val PAGE_SIZE = 40
        private const val SUBTITLE_GRACE_MS = 3_000L
    }
}
