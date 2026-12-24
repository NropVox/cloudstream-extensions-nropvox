package com.nropvox

import com.fasterxml.jackson.databind.ObjectMapper
import com.lagradost.api.Log
import com.lagradost.cloudstream3.network.WebViewResolver
import kotlinx.coroutines.delay
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import kotlin.concurrent.thread

/**
 * ltxjav.com's player decrypts its playlist in script and hands it to jwplayer as a `blob:` URL, so no `.m3u8` is
 * ever requested. The video page runs in a WebView (an embed opened on its own redirects there anyway), Play is
 * pressed in its same-origin iframe, and the playlist text is read back. Its segments are plain absolute MPEG-TS
 * URLs, so only the text has to be served to the player, over loopback.
 */
internal object LtxJavPlayer {
    private const val TAG = "LtxJavPlayer"
    private const val TIMEOUT_MS = 20_000L
    private const val MAX_PLAYLISTS = 8
    private const val DONE = "ltx-playlist=read"

    /** Runs over and over while the page loads. The last request only tells [WebViewResolver] to stop. */
    private val SCRIPT = """(function () {
        if (window.ltxPlaylist) return window.ltxPlaylist;
        var frames = document.querySelectorAll("iframe");
        for (var i = 0; i < frames.length; i++) {
            try {
                var w = frames[i].contentWindow, p = w.jwplayer(), item = p.getPlaylistItem && p.getPlaylistItem();
                if (item && String(item.file).indexOf("blob:") === 0) {
                    var x = new w.XMLHttpRequest(); x.open("GET", item.file, false); x.send();
                    window.ltxPlaylist = x.responseText;
                    setTimeout(function () { new Image().src = "/favicon.ico?$DONE"; }, 200);
                    return window.ltxPlaylist;
                }
                if (p.getState() === "idle") { p.setMute(true); p.play(); }
            } catch (e) {}
        }
        return "";
    })()"""

    private var server: ServerSocket? = null
    private val playlists = object : LinkedHashMap<String, ByteArray>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > MAX_PLAYLISTS
    }

    /** Loopback URL of the playlist behind a `/video/<slug>` page, or null. */
    suspend fun playlistUrl(videoPage: String): String? {
        var text: String? = null
        WebViewResolver(
            interceptUrl = Regex(Regex.escape(DONE)),
            userAgent = null,
            useOkhttp = false,
            script = SCRIPT,
            scriptCallback = { result -> if (text == null) text = playlistOf(result) },
            timeout = TIMEOUT_MS,
        ).resolveUsingWebView(videoPage)
        repeat(5) { if (text == null) delay(100) }
        return text?.let(::serve)
    }

    /** `evaluateJavascript` hands strings back as JSON literals. */
    fun playlistOf(scriptResult: String): String? =
        runCatching { ObjectMapper().readTree(scriptResult)?.takeIf { it.isTextual }?.textValue() }.getOrNull()
            ?.takeIf { it.startsWith("#EXTM3U") && "#EXTINF" in it && "http" in it }

    @Synchronized
    private fun serve(playlist: String): String {
        val id = UUID.randomUUID().toString()
        playlists[id] = playlist.toByteArray()
        return "http://127.0.0.1:${(server ?: start()).localPort}/$id.m3u8"
    }

    @Synchronized
    private fun find(id: String): ByteArray? = playlists[id]

    private fun start(): ServerSocket {
        val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        server = socket
        // An uncaught exception in a detached thread kills the app, so everything here is caught.
        thread(isDaemon = true, name = "ltxjav-local") {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    break
                }
                try {
                    answer(client)
                } catch (e: Exception) {
                    Log.w(TAG, "connection: ${e.javaClass.simpleName}")
                }
            }
        }
        return socket
    }

    private fun answer(client: Socket) = client.use {
        it.soTimeout = 5_000
        val input = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val request = input.readLine()?.split(' ') ?: return@use
        while (true) if (input.readLine().isNullOrEmpty()) break
        val body = find(request.getOrNull(1).orEmpty().removePrefix("/").substringBefore(".m3u8"))
        val out = it.getOutputStream()
        if (body == null) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
        } else {
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: ${body.size}\r\n" +
                    "Connection: close\r\n\r\n").toByteArray()
            )
            if (request[0] == "GET") out.write(body)
        }
        out.flush()
    }
}
