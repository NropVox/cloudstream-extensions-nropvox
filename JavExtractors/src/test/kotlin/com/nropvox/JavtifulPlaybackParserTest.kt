package com.nropvox

import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JavtifulPlaybackParserTest {
    private val mapper = ObjectMapper()
    private val pageUrl = "https://javtiful.com/video/123/example"

    @Test
    fun parsesLegacyTicketAndTokenizedPlaybackConfigs() {
        val legacy = mapper.readTree("""{"endpoint":"/video/123/playback","ticket":"signed-ticket"}""")
        val tokenized = mapper.readTree("""{"endpoint":"/playback/token=abc123"}""")

        assertEquals(
            JavtifulPlaybackParser.Playback(
                "https://javtiful.com/video/123/playback",
                "signed-ticket"
            ),
            JavtifulPlaybackParser.playback(legacy, pageUrl)
        )
        assertEquals(
            JavtifulPlaybackParser.Playback(
                "https://javtiful.com/playback/token=abc123",
                null
            ),
            JavtifulPlaybackParser.playback(tokenized, pageUrl)
        )
    }

    @Test
    fun derivesEndpointFromVideoIdWhenConfigShipsOnlyATicket() {
        // Live shape since Dec 2026: {"videoId":116975,"playback":{"ticket":"..."}}, no endpoint.
        val ticketOnly = mapper.readTree("""{"ticket":"signed-ticket"}""")

        assertEquals(
            JavtifulPlaybackParser.Playback("https://javtiful.com/video/116975/playback", "signed-ticket"),
            JavtifulPlaybackParser.playback(ticketOnly, "https://javtiful.com/video/116975/abf-408", 116975L)
        )
        assertNull(JavtifulPlaybackParser.playback(ticketOnly, pageUrl))
        assertNull(JavtifulPlaybackParser.playback(ticketOnly, pageUrl, 0L))
        assertNull(JavtifulPlaybackParser.playback(mapper.readTree("""{}"""), pageUrl, 123L))
        assertNull(JavtifulPlaybackParser.playback(mapper.readTree("""{"ticket":""}"""), pageUrl, 123L))
    }

    @Test
    fun rejectsInvalidPlaybackConfigsAndRenewsTokenInEndpointPath() {
        assertNull(JavtifulPlaybackParser.playback(mapper.readTree("""{"endpoint":"/x"}"""), pageUrl))
        assertNull(
            JavtifulPlaybackParser.playback(
                mapper.readTree("""{"endpoint":"/playback/token=abc123","ticket":""}"""),
                pageUrl
            )
        )
        assertEquals(
            "https://javtiful.com/playback/token=fresh-token?x=1",
            JavtifulPlaybackParser.renewTokenEndpoint(
                "https://javtiful.com/playback/token=abc123?x=1",
                "fresh-token"
            )
        )
    }

    @Test
    fun picksLargestHttpSourceAndSkipsMalformedEntries() {
        val data = mapper.readTree(
            """
            {
              "sources": [
                null,
                {"src":"javascript:alert(1)","size":2160},
                {"src":"https:opaque","size":1440},
                {"src":"https://cdn.test/low.mp4","size":360},
                {"src":"https://cdn.test/high.mp4","size":1080},
                {"src":"","size":4320}
              ]
            }
            """.trimIndent()
        )

        assertEquals(
            JavtifulPlaybackParser.PlayerSource(
                "https://cdn.test/high.mp4",
                null,
                1080
            ),
            JavtifulPlaybackParser.bestSource(data, "https://javtiful.com/playback/token=abc123")
        )
        assertNull(
            JavtifulPlaybackParser.bestSource(
                mapper.readTree("""{"sources":[]}"""),
                "https://javtiful.com/playback/token=abc123"
            )
        )
    }

    @Test
    fun resolvesCdnRedirectTargets() {
        val from = "https://javtiful.com/playback/token=abc123"
        assertEquals(
            "https://cdn.jav.si/v/token=1796-aB_c/def",
            JavtifulPlaybackParser.redirectTarget(from, "https://cdn.jav.si/v/token=1796-aB_c/def")
        )
        assertEquals(
            "https://javtiful.com/cdn/x.mp4",
            JavtifulPlaybackParser.redirectTarget(from, "/cdn/x.mp4")
        )
        assertNull(JavtifulPlaybackParser.redirectTarget(from, null))
        assertNull(JavtifulPlaybackParser.redirectTarget(from, " "))
        assertNull(JavtifulPlaybackParser.redirectTarget(from, "ftp://cdn.jav.si/x"))
    }
}
