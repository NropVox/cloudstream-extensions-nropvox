package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URLEncoder

const val MYPIKPAK_PREF_FILE = "MyPikPak"
const val MYPIKPAK_KEY_PREF = "proxy_api_key"
const val MYPIKPAK_URL_PREF = "proxy_url"
const val MYPIKPAK_DEFAULT_PROXY = "https://mypikpak-proxy.istarvin.workers.dev"

/**
 * Talks to the user's mypikpak-proxy Worker: `/browse` lists share folders, `/play` restores a file into the proxy's
 * PikPak account and returns uncapped signed URLs. Shared by the MyPikPak provider and by JavStream's MyPikPak source,
 * so the URL and key come from lambdas (each plugin reads its own preferences and build config).
 *
 * Keep one instance per plugin: it caches folder listings and the catalog.
 */
class MyPikPakClient(
    private val proxyUrl: () -> String,
    private val apiKey: () -> String,
    private val tag: String = "MyPikPak",
    /** The share every call goes to; the main share unless a plugin serves another one. */
    private val share: String = MyPikPakParser.SHARE_ID,
    /** Where the catalog is kept between app starts; null keeps it in memory only. */
    private val cacheDir: () -> File? = { null },
) {
    /** False when no key is set; the proxy can't be called then. */
    val configured: Boolean get() = apiKey().isNotBlank()

    private fun headers(): Map<String, String> {
        val key = apiKey()
        if (key.isBlank()) throw ErrorLoadingException("Set the mypikpak-proxy API key in MyPikPak's settings")
        return mapOf("Authorization" to "Bearer $key", "Accept" to "application/json")
    }

    private suspend fun proxyGet(path: String, timeout: Long = 30L): Pair<Int, String> {
        val res = app.get("${proxyUrl()}$path", headers = headers(), timeout = timeout)
        if (res.code == 401) throw ErrorLoadingException("mypikpak-proxy rejected the API key (401)")
        return res.code to res.text
    }

    // ---- folders ----

    private val folderCache = HashMap<String, Pair<Long, List<ProxyBrowseItem>>>()
    private val folderLock = Mutex()

    /** Every item of a share folder (all pages); null = the share root. Cached for [FOLDER_TTL_MS]. */
    suspend fun listFolder(folderId: String?): List<ProxyBrowseItem> {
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

    /** Forgets a cached listing, so a bad answer (empty page, throttled proxy) isn't served again for [FOLDER_TTL_MS]. */
    private suspend fun dropCachedFolder(folderId: String?) {
        folderLock.withLock { folderCache.remove(folderId ?: "") }
    }

    // ---- play ----

    /**
     * Restores [fileId] and returns its signed links. [waitSeconds] is how long the proxy may hold the call while PikPak
     * copies the file; a file that is still copying after [attempts] calls ends in an [ErrorLoadingException].
     */
    suspend fun play(fileId: String, quality: String = "auto", waitSeconds: Int = 25, attempts: Int = PLAY_ATTEMPTS): ProxyPlay {
        var last: ProxyPlay? = null
        repeat(attempts) { attempt ->
            val (code, body) = proxyGet("/play/$share/$fileId?format=json&quality=$quality&wait=$waitSeconds", timeout = waitSeconds + 20L)
            val parsed = runCatching { MyPikPakParser.parsePlay(body) }.getOrNull()
                ?: throw ErrorLoadingException("mypikpak-proxy play answered HTTP $code")
            if (code in 200..299 && parsed.status != "restoring") return parsed
            if (parsed.status != "restoring" && parsed.error != "restoring") {
                throw ErrorLoadingException("mypikpak-proxy: ${parsed.error ?: code} ${parsed.message.orEmpty()}".trim())
            }
            last = parsed
            Log.i(tag, "file $fileId still restoring (attempt ${attempt + 1})")
            if (attempt + 1 < attempts) delay(((parsed.retryAfter ?: 2).coerceIn(1, 10)) * 1000L)
        }
        throw ErrorLoadingException("PikPak is still copying ${last?.name ?: fileId}, try again in a minute")
    }

    /**
     * Plays every file of [files] and emits the links: originals of every file first, then the HLS transcodes, so the
     * original is always the default pick. A file that fails is logged and skipped. Returns how many links were emitted.
     */
    suspend fun emitLinks(
        files: List<PikPlayFile>,
        sourceName: String,
        waitSeconds: Int = 25,
        attempts: Int = PLAY_ATTEMPTS,
        preferHls: Boolean = false,
        callback: (ExtractorLink) -> Unit,
    ): Int {
        val results = coroutineScope {
            files.map { file ->
                async {
                    try {
                        file to play(file.id, waitSeconds = waitSeconds, attempts = attempts)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Log.w(tag, "play ${file.id} failed: ${e.message}")
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
        // Across several files, every link of the preferred kind goes before any of the other.
        val ordered = results.flatMap { (file, result) -> MyPikPakParser.linkSpecs(result, preferHls).map { file to it } }
            .sortedBy { it.second.hls != preferHls }
        for ((file, spec) in ordered) {
            val variant = if (files.size > 1) MyPikPakParser.variantLabel(file.name) ?: "main" else null
            val label = listOfNotNull(sourceName, variant, spec.label).joinToString(" ")
            callback(
                newExtractorLink(sourceName, label, spec.url, if (spec.hls) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO) {
                    quality = spec.rank
                }
            )
        }
        return ordered.size
    }

    // ---- catalog ----

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val catalogLock = Mutex()
    private var catalogAt = 0L
    private var catalogIndex: PikCatalogIndex? = null
    private var catalogFetch: Deferred<PikCatalogIndex>? = null

    /**
     * The newest catalog JSON of the share, downloaded through the proxy at most every [CATALOG_TTL_MS]. A cold fetch
     * is several proxy calls including a drive restore, so it runs in the client's own scope: a caller that gives up
     * (timeout, leaving the page) doesn't cancel it, and the next call finds the finished catalog. An older catalog, from
     * memory or from the file saved by an earlier run, is served at once while the new one downloads.
     */
    suspend fun catalog(): PikCatalogIndex {
        val fetch = catalogLock.withLock {
            if (catalogIndex == null) readSavedCatalog()
            val known = catalogIndex
            if (known != null && now() - catalogAt < CATALOG_TTL_MS) return known
            val running = catalogFetch?.takeIf { it.isActive } ?: scope.async { fetchCatalog() }.also { catalogFetch = it }
            if (known != null) return known
            running
        }
        return fetch.await()
    }

    private fun savedCatalog(): File? = cacheDir()?.let { File(it, "mypikpak-catalog-$share.json") }

    private suspend fun readSavedCatalog() = withContext(Dispatchers.IO) {
        val file = savedCatalog()?.takeIf { it.isFile && now() - it.lastModified() < SAVED_CATALOG_MAX_AGE_MS } ?: return@withContext
        try {
            catalogIndex = PikCatalogIndex(MyPikPakParser.parseCatalog(file.readText()))
            catalogAt = file.lastModified()
            Log.i(tag, "catalog read from ${file.name}")
        } catch (e: Exception) {
            Log.w(tag, "saved catalog unreadable: ${e.message}")
            file.delete()
        }
    }

    /** Written beside the old file and then renamed, so a half-written catalog is never read. */
    private fun saveCatalog(json: String) {
        val file = savedCatalog() ?: return
        val part = File.createTempFile("mypikpak-catalog", ".part", file.parentFile)
        try {
            part.writeText(json)
            if (!part.renameTo(file)) Log.w(tag, "catalog not saved")
        } catch (e: IOException) {
            Log.w(tag, "catalog not saved: ${e.message}")
        } finally {
            part.delete()
        }
    }

    /** Starts the catalog download without waiting for it; errors surface on the next [catalog] call. */
    fun warmCatalog() {
        if (!configured) return
        scope.async { runCatching { catalog() } }
    }

    private suspend fun fetchCatalog(): PikCatalogIndex {
        try {
            val roots = listFolder(null).filter { it.isFolder }
            if (roots.isEmpty()) {
                dropCachedFolder(null)
                throw ErrorLoadingException("share root is empty")
            }
            // The filter folder sits at the share root (since the 2026-12-19 re-share, next to ~600 other folders). Check
            // there first: the older layout nested it in a wrapper folder, and walking every root folder is hundreds of calls.
            var filterFolder: ProxyBrowseItem? = roots.firstOrNull { MyPikPakParser.isFilterFolder(it.name) }
            if (filterFolder == null) {
                for (parent in roots.map { it.id }.take(MAX_WRAPPER_FOLDERS)) {
                    filterFolder = listFolder(parent).firstOrNull { it.isFolder && MyPikPakParser.isFilterFolder(it.name) }
                    if (filterFolder != null) break
                    dropCachedFolder(parent)
                }
            }
            if (filterFolder == null) {
                dropCachedFolder(null)
                throw ErrorLoadingException("no catalog folder in the share (looked in ${roots.size} root folder(s): ${roots.joinToString { it.name }})")
            }
            val file = MyPikPakParser.latestCatalog(listFolder(filterFolder.id))
                ?: throw ErrorLoadingException("no pikpak-catalog JSON in ${filterFolder.name}")
            val url = play(file.id, "original").streams.firstOrNull { it.url.startsWith("http") }?.url
                ?: throw ErrorLoadingException("no link for ${file.name}")
            val json = app.get(url, timeout = 60L).text
            val index = PikCatalogIndex(MyPikPakParser.parseCatalog(json))
            saveCatalog(json)
            Log.i(tag, "catalog ${file.name}: ${index.entries.size} movies, ${index.catalog.folders.size} folders")
            catalogLock.withLock {
                catalogIndex = index
                catalogAt = now()
            }
            return index
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // Keep serving a stale catalog rather than an empty home page.
            return catalogLock.withLock {
                // Wait a while before trying again: until then every row and search would repeat the failing calls.
                catalogIndex?.also { catalogAt = now() - CATALOG_TTL_MS + CATALOG_RETRY_MS }
            }?.also { Log.w(tag, "catalog refresh failed, keeping the old one: ${e.message}") } ?: throw e
        }
    }

    private fun now() = System.currentTimeMillis()

    companion object {
        private const val MAX_PAGES = 20
        private const val MAX_WRAPPER_FOLDERS = 3
        private const val PLAY_ATTEMPTS = 3
        private const val FOLDER_TTL_MS = 10 * 60 * 1000L
        private const val CATALOG_TTL_MS = 6 * 60 * 60 * 1000L
        private const val CATALOG_RETRY_MS = 10 * 60 * 1000L
        private const val SAVED_CATALOG_MAX_AGE_MS = 14 * 24 * 60 * 60 * 1000L
    }
}
