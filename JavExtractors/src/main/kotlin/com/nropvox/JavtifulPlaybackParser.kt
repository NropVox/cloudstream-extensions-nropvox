package com.nropvox

import com.fasterxml.jackson.databind.JsonNode
import java.net.URI
import java.net.URLEncoder

internal object JavtifulPlaybackParser {
    data class Playback(val endpoint: String, val ticket: String?)

    data class PlayerSource(val src: String, val type: String?, val size: Int?)

    /**
     * The watch config used to ship `playback.endpoint`. It now ships only `playback.ticket`, and the page's own
     * watch.js derives the endpoint as `/video/{videoId}/playback` (see watch.js, "config.playback.endpoint = ..."),
     * so a ticket with no endpoint falls back to that path.
     */
    fun playback(node: JsonNode?, pageUrl: String, videoId: Long? = null): Playback? {
        if (node == null || !node.isObject) return null
        val ticketNode = node.get("ticket")
        if (ticketNode != null && (!ticketNode.isTextual || ticketNode.textValue().isBlank())) {
            return null
        }
        val endpoint = node.get("endpoint")?.takeIf { it.isTextual }?.textValue()
            ?.takeIf { it.isNotBlank() }
            ?: if (ticketNode != null && videoId != null && videoId > 0) "/video/$videoId/playback" else return null

        val resolved = try {
            URI(pageUrl).resolve(URI(endpoint)).normalize()
        } catch (_: Exception) {
            return null
        }
        if (!resolved.isHttpUrl()) return null

        val ticket = ticketNode?.textValue()
        if (ticket != null) return Playback(resolved.toASCIIString(), ticket)
        val path = resolved.rawPath.orEmpty()
        if (!path.matches(Regex("/playback/token=[a-fA-F0-9]+"))) return null
        return Playback(resolved.toASCIIString(), null)
    }

    fun renewTokenEndpoint(endpoint: String, token: String): String? {
        if (token.isBlank()) return null
        val uri = try {
            URI(endpoint)
        } catch (_: Exception) {
            return null
        }
        if (!uri.isHttpUrl()) return null
        val path = uri.rawPath ?: return null
        val tokenPath = Regex("""/playback/token=[a-fA-F0-9]+$""")
        if (!tokenPath.containsMatchIn(path)) return null

        val newPath = tokenPath.replace(
            path,
            "/playback/token=${URLEncoder.encode(token, "UTF-8").replace("+", "%20")}"
        )
        return buildString {
            append(uri.scheme).append("://").append(uri.rawAuthority).append(newPath)
            uri.rawQuery?.let { append('?').append(it) }
            uri.rawFragment?.let { append('#').append(it) }
        }
    }

    fun bestSource(data: JsonNode?, endpoint: String): PlayerSource? {
        val sources = data?.get("sources")?.takeIf { it.isArray } ?: return null
        var best: PlayerSource? = null
        for (source in sources) {
            if (!source.isObject) continue
            val src = source.get("src")?.takeIf { it.isTextual }?.textValue()
                ?.takeIf { it.isNotBlank() } ?: continue
            val resolved = try {
                URI(endpoint).resolve(URI(src)).normalize()
            } catch (_: Exception) {
                continue
            }
            if (!resolved.isHttpUrl()) continue
            val size = source.get("size")?.takeIf { it.isNumber }?.asInt()
            if (best == null || (size ?: 0) > (best.size ?: 0)) {
                best = PlayerSource(
                    src = resolved.toASCIIString(),
                    type = source.get("type")?.takeIf { it.isTextual }?.textValue(),
                    size = size
                )
            }
        }
        return best
    }

    /**
     * The media URL on javtiful.com answers 302 to a CDN that 403s without `Origin: https://javtiful.com`.
     * The player's network stack (Cronet) drops `Origin` on a cross-origin redirect, so the redirect is
     * resolved up front and the CDN URL handed to the player directly.
     */
    fun redirectTarget(from: String, location: String?): String? {
        if (location.isNullOrBlank()) return null
        val resolved = try {
            URI(from).resolve(URI(location.trim())).normalize()
        } catch (_: Exception) {
            return null
        }
        return if (resolved.isHttpUrl()) resolved.toASCIIString() else null
    }

    private fun URI.isHttpUrl(): Boolean =
        scheme in setOf("http", "https") && !host.isNullOrBlank()
}
