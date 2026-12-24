package com.nropvox

import android.content.SharedPreferences
import com.lagradost.api.Log
import com.lagradost.cloudstream3.ErrorLoadingException
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.runAllAsync
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.nicehttp.NiceResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.net.URLEncoder
import java.util.Collections

/**
 * Finds a JavDB movie code on each source site. Javtiful and MissAV watch pages are then resolved by the page
 * extractors of the JavExtractors plugin, which their own providers use too; JavGG, SupJav and JavHD list host
 * embeds, and JavFC2, JavHD's own player and LtxJav give an HLS playlist directly. MyPikPak is the user's own
 * PikPak share, reached through their mypikpak-proxy Worker.
 */
internal object JavStreamSources {
    private const val SEXTB = "https://sextb.net"
    private const val JAVTIFUL = "https://javtiful.com"
    private const val MISSAV = "https://missav.live"
    private const val JAVGG = "https://javgg.net"
    private const val SUPJAV = "https://supjav.com"
    private const val SUPJAV_PLAYER = "https://lk1.supremejav.com"
    private const val JAVFC2 = "https://javfc2.xyz"
    private const val JAVHD = "https://javhdz.tv"
    private const val LTXJAV = "https://ltxjav.com"

    private val cloudflareInterceptor by lazy { CloudflareKiller() }
    private val supjav by lazy { CloudflareGate(CloudflareKiller()) }
    private val javfc2 by lazy { CloudflareGate(CloudflareKiller()) }

    private const val PIKPAK_WAIT_S = 10

    private fun encode(code: String): String = URLEncoder.encode(code, "UTF-8").replace("+", "%20")

    private fun query(code: String): String = encode(JavStreamParser.searchQuery(code))

    /**
     * The proxy URL and API key are the ones set in the MyPikPak plugin's settings (same app, same preferences file),
     * so there is one place to configure them. Without a key the MyPikPak source stays silent.
     */
    private val pikPrefs = java.util.concurrent.atomic.AtomicReference<SharedPreferences?>()

    @Volatile private var pikCacheDir: File? = null

    private val pikpak by lazy {
        MyPikPakClient(
            proxyUrl = {
                pikPrefs.get()?.getString(MYPIKPAK_URL_PREF, null)?.trim()?.trimEnd('/')?.ifBlank { null } ?: MYPIKPAK_DEFAULT_PROXY
            },
            apiKey = { pikPrefs.get()?.getString(MYPIKPAK_KEY_PREF, null)?.trim().orEmpty() },
            tag = "JavStream MyPikPak",
            cacheDir = { pikCacheDir },
        )
    }

    /** [cacheDir] is the app's, so the MyPikPak plugin and this one share one saved catalog. */
    fun useMyPikPakPreferences(prefs: SharedPreferences, cacheDir: File) {
        pikPrefs.set(prefs)
        pikCacheDir = cacheDir
    }

    /** Starts the share's catalog download, so the first play doesn't wait for it. */
    fun warmMyPikPak() = pikpak.warmCatalog()

    private suspend fun all(tasks: List<suspend () -> Unit>) = runAllAsync(*tasks.toTypedArray())

    suspend fun sextb(code: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val page = JavStreamParser.findPage(
            app.get("$SEXTB/search/${encode(code)}", interceptor = cloudflareInterceptor).document,
            "div.tray-item", "a", code, SEXTB
        ) ?: return
        loadExtractor(page, subtitleCallback, callback)
    }

    /** The share's catalog says whether it holds the code, so a miss costs no `/play` (each one is a drive restore). */
    suspend fun mypikpak(code: String, callback: (ExtractorLink) -> Unit) {
        if (!pikpak.configured) return
        try {
            val index = pikpak.catalog()
            val movie = index.find(code)?.movie ?: return
            val folder = MyPikPakParser.folderIdFromPath(index.pathOf(movie))
            val files = MyPikPakParser.filesForCode(pikpak.listFolder(folder), code)
                .map { PikPlayFile(it.id, it.name) }
            if (files.isEmpty()) return
            // The player waits for every source, so a file PikPak is still copying isn't waited for: the restore goes on,
            // and the next play finds it ready.
            pikpak.emitLinks(files, "MyPikPak", waitSeconds = PIKPAK_WAIT_S, attempts = 1, callback = callback)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("JavStream", "MyPikPak: ${e.message}")
        }
    }

    suspend fun ltxjav(code: String, callback: (ExtractorLink) -> Unit) {
        val page = JavStreamParser.findPage(
            app.get("$LTXJAV/search?q=${encode(JavStreamParser.searchQuery(code))}").document,
            "a.vid-card[href^=/video/]", "a.vid-card", code, LTXJAV
        ) ?: return
        val slug = JavStreamParser.ltxjavSlug(page) ?: return
        val stream = JavStreamParser.ltxjavStream(app.get("$LTXJAV/embed/$slug", referer = page).text)
            ?: LtxJavPlayer.playlistUrl(page) ?: return
        // media8 answers 403 to the playlist and every segment without this exact Referer.
        callback(newExtractorLink("LtxJav", "LtxJav HLS", stream, ExtractorLinkType.M3U8) {
            referer = "$LTXJAV/"
            headers = mapOf("Referer" to "$LTXJAV/")
        })
    }

    suspend fun javtiful(code: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val page = JavStreamParser.findPage(
            app.get("$JAVTIFUL/search?q=${query(code)}").document,
            "article.video-card:not(.video-card--partner)", "a.video-card__title", code, JAVTIFUL
        ) ?: return
        loadExtractor(page, subtitleCallback, callback)
    }

    suspend fun missav(code: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val page = JavStreamParser.missavPage(
            app.get("$MISSAV/en/search/${query(code)}", interceptor = cloudflareInterceptor).document, code
        ) ?: return
        loadExtractor(page, subtitleCallback, callback)
    }

    /** Pages live at `/jav/{code}/`, so the search is only a fallback for codes spelled differently there. */
    suspend fun javgg(code: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val direct = app.get(JavStreamParser.javggUrl(JAVGG, code))
        val document = if (direct.code in 200..299) direct.document else {
            val page = JavStreamParser.findPage(
                app.get("$JAVGG/?s=${query(code)}").document, ".result-item", "a[href]", code, JAVGG
            ) ?: return
            app.get(page).document
        }
        all(JavStreamParser.javggEmbeds(document).map { embed ->
            suspend { loadExtractor(embed, subtitleCallback, callback) }
        })
    }

    suspend fun supjav(code: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val page = JavStreamParser.findPage(
            supjav.get("$SUPJAV/?s=${query(code)}").document, "div.post", "a[href]", code, SUPJAV
        ) ?: return
        all(JavStreamParser.supjavServers(supjav.get(page).document).map { link ->
            suspend { supjavServer(link, subtitleCallback, callback) }
        })
    }

    /** `?l=<data-link>` returns a page with `OLID`; `?c=<OLID reversed>` 302s to the host embed. */
    private suspend fun supjavServer(
        link: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ) {
        val player = app.get("$SUPJAV_PLAYER/supjav.php?l=$link", referer = "$SUPJAV/")
        val token = JavStreamParser.supjavToken(player.text) ?: return
        val embed = app.get("$SUPJAV_PLAYER/supjav.php?c=$token", referer = player.url, allowRedirects = false)
            .headers["location"]?.takeIf { it.startsWith("http") }?.substringBefore('#') ?: return
        loadExtractor(embed, "$SUPJAV_PLAYER/", subtitleCallback, callback)
    }

    /** Watch pages live at `/watch/{code}.html`; the site searches FC2 titles by number only. */
    suspend fun javfc2(code: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        var document = javfc2.get(JavStreamParser.javFc2Url(JAVFC2, code)).document
        var stream = JavStreamParser.javFc2Stream(document)
        if (stream == null) {
            val page = JavStreamParser.findPage(
                javfc2.get("$JAVFC2/search?q=${query(code)}&per_page=0").document,
                JavStreamParser.JAVFC2_CARDS, JavStreamParser.JAVFC2_LINK, code, JAVFC2
            ) ?: return
            document = javfc2.get(page).document
            stream = JavStreamParser.javFc2Stream(document) ?: return
        }
        JavStreamParser.javFc2Subtitles(document, JAVFC2).forEach { (label, url) ->
            // The .vtt sits behind the same challenge, and the player fetches it on its own.
            subtitleCallback(newSubtitleFile(label, url) {
                headers = javfc2.headers(url) + mapOf("Referer" to "$JAVFC2/")
            })
        }
        // Segments sit behind fake .png names, which M3u8Helper rejects, so the player probes the playlist itself.
        callback(newExtractorLink("JavFC2", "JavFC2", stream, ExtractorLinkType.M3U8) {
            referer = "$JAVFC2/"
        })
    }

    /** JavHD's titles don't carry the code, so each of the top results is checked on its own page. */
    suspend fun javhd(code: String, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit) {
        val pages = JavStreamParser.javhdResults(app.get("$JAVHD/search/${query(code)}/").document, JAVHD).take(2)
        val embeds = Collections.synchronizedSet(HashSet<String>())
        all(pages.map { page -> suspend { javhdPage(page, code, embeds, subtitleCallback, callback) } })
    }

    private suspend fun javhdPage(
        url: String,
        code: String,
        embeds: MutableSet<String>,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ) {
        val document = app.get(url).document
        if (!JavStreamParser.javhdMatches(document, code)) return
        // The first server's player is already on the page; the others come from /ajax.
        val pagePlayer = document.selectFirst("#video")?.html().orEmpty()
        all(JavStreamParser.javhdServers(document).map { (id, server) ->
            suspend {
                val player = pagePlayer.takeIf {
                    server == "1" && (JavStreamParser.javhdStream(it) ?: JavStreamParser.iframeSrc(it)) != null
                } ?: app.post(
                    "$JAVHD/ajax",
                    referer = url,
                    headers = mapOf("Origin" to JAVHD),
                    json = mapOf("id" to id.toInt(), "server" to server.toInt())
                ).parsedSafe<JavStreamHdPlayer>()?.player.orEmpty()
                val stream = JavStreamParser.javhdStream(player)
                val embed = JavStreamParser.iframeSrc(player)
                if (stream != null) {
                    // TikTok CDN segments with fake .png names again, so no M3u8Helper.
                    callback(newExtractorLink("JavHD", "JavHD", stream, ExtractorLinkType.M3U8) {
                        referer = "$JAVHD/"
                    })
                } else if (embed != null && embeds.add(embed)) {
                    loadExtractor(embed, "$JAVHD/", subtitleCallback, callback)
                }
            }
        })
    }
}

/**
 * supjav.com and javfc2.xyz answer every path with a Cloudflare challenge. The first request solves it alone; later ones
 * replay the clearance two at a time, since 5+ parallel requests deadlock inside CloudflareKiller.
 */
private class CloudflareGate(private val cloudflare: CloudflareKiller) {
    @Volatile private var warmUntil = 0L
    private val lock = Mutex()
    private val slots = Semaphore(2)

    /** The clearance cookie and user agent the challenge was solved with. */
    fun headers(url: String): Map<String, String> = cloudflare.getCookieHeaders(url).toMap()

    suspend fun get(url: String): NiceResponse {
        if (System.currentTimeMillis() >= warmUntil) lock.withLock {
            if (System.currentTimeMillis() >= warmUntil) {
                val response = app.get(url, interceptor = cloudflare, timeout = 60L)
                if (response.code in 200..299) warmUntil = System.currentTimeMillis() + WARM_MS
                return checked(response)
            }
        }
        return checked(slots.withPermit { app.get(url, interceptor = cloudflare, timeout = 60L) })
    }

    private fun checked(response: NiceResponse): NiceResponse {
        if (response.code in listOf(403, 503) && response.headers["server"].orEmpty().startsWith("cloudflare")) {
            warmUntil = 0L
            throw ErrorLoadingException("Cloudflare check not passed")
        }
        return response
    }

    private companion object {
        const val WARM_MS = 10 * 60 * 1000L
    }
}
