package com.nropvox

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages fetched from javcc.me on 2026-12-12; see javcc.me-recon. */
class JavCCParserTest {
    private val base = "https://javcc.me"

    private fun text(name: String) = javaClass.getResource("/javcc/$name")!!.readText()
    private fun page(name: String): Document = Jsoup.parse(text(name), "$base/")

    @Test fun listUrlsPageBeforeTheQuery() {
        assertEquals("$base/?filter=latest", JavCCParser.listUrl(base, "?filter=latest", 1))
        assertEquals("$base/page/3?filter=most-viewed", JavCCParser.listUrl(base, "?filter=most-viewed", 3))
        assertEquals("$base/category/censored", JavCCParser.listUrl(base, "category/censored", 1))
        assertEquals("$base/category/censored/page/2", JavCCParser.listUrl(base, "category/censored", 2))
    }

    @Test fun searchUrlsEncodeAndPageAtTheRoot() {
        assertEquals("$base/?s=abp", JavCCParser.searchUrl(base, "abp", 1))
        assertEquals("$base/page/2?s=sone+758", JavCCParser.searchUrl(base, "sone 758", 2))
    }

    @Test fun latestCardsUseLazyThumbs() {
        val doc = page("latest.html")
        val cards = JavCCParser.cards(doc)
        assertEquals(20, cards.size)
        val first = cards.first()
        assertEquals("$base/ghpm-59", first.url)
        assertEquals("GHPM-59 Supandekusa Moon Angel KAORI", first.title)
        assertEquals("https://pic.javcc.me/image/ghpm-59.jpg", first.poster)
        assertTrue(cards.none { it.poster.isNullOrBlank() })
        assertTrue(JavCCParser.hasNext(doc))
        assertFalse(JavCCParser.isNothingFound(doc))
    }

    @Test fun titlesAreUnescaped() {
        val cards = JavCCParser.cards(page("search-nothing-found.html"))
        assertTrue(cards.first().title.contains("Sister-in-Law’s"))
    }

    @Test fun categoryPage() {
        val doc = page("category-censored-page2.html")
        assertEquals("$base/sods-109", JavCCParser.cards(doc).first().url)
        assertTrue(JavCCParser.hasNext(doc))
    }

    @Test fun searchPagesEndWithoutNext() {
        assertEquals("$base/abp-376-sub", JavCCParser.cards(page("search-abp.html")).first().url)
        assertTrue(JavCCParser.hasNext(page("search-abp.html")))
        assertTrue(JavCCParser.hasNext(page("search-abp-page2.html")))
        assertFalse(JavCCParser.hasNext(page("search-abp-last.html")))
    }

    @Test fun nothingFoundIsNotFilledWithRandomVideos() {
        val doc = page("search-nothing-found.html")
        assertTrue(JavCCParser.isNothingFound(doc))
        assertFalse(JavCCParser.isNothingFound(page("search-abp.html")))
    }

    @Test fun detailFields() {
        val d = JavCCParser.detail(page("detail-ghpm-59.html"))!!
        assertEquals("GHPM-59 Supandekusa Moon Angel KAORI", d.title)
        assertEquals("https://pic.javcc.me/image/ghpm-59.jpg", d.poster)
        assertEquals(2026, d.year)
        assertEquals(100, d.minutes)
        assertEquals(listOf("Kaori"), d.actors)
        assertTrue(d.tags.containsAll(listOf("Censored", "Big Tits", "Special Effects", "Giga")))
        assertTrue(d.plot!!.startsWith("Movies Details: Supandekusa Moon Angel KAORI"))
        assertEquals(20, d.related.size)
        assertEquals("$base/hzgd-099", d.related.first().url)
    }

    @Test fun durationsToMinutes() {
        assertEquals(100, JavCCParser.minutes("Duration: 01:40:00"))
        assertEquals(242, JavCCParser.minutes("Date: x Duration: 04:02:00"))
        assertEquals(45, JavCCParser.minutes("Duration: 45:00"))
        assertNull(JavCCParser.minutes("no duration"))
    }

    @Test fun defaultEmbedIsInsideTheBase64Script() {
        assertEquals("https://x.videplay.us/x/GjOlN6RHQAvkeCgK", JavCCParser.embedUrl(text("detail-ghpm-59.html")))
    }

    @Test fun plainInlineScriptAlsoWorks() {
        val html = """<script>var defaultUrl = "https://x.videplay.us/x/abc123";</script>"""
        assertEquals("https://x.videplay.us/x/abc123", JavCCParser.embedUrl(html))
    }

    @Test fun brokenPlayerPageHasNoEmbed() {
        assertNull(JavCCParser.embedUrl(text("detail-broken-player.html")))
    }

    @Test fun masterComesFromTheRealEmbedFallback() {
        val a = JavCCParser.masterUrl(text("embed-ghpm-59.html"))!!
        assertTrue(a, a.startsWith("https://api.videplay.us/o/v-master.m3u8/VTJGc2RHVmtYMStiWVZidWRGbGhH"))
        val b = JavCCParser.masterUrl(text("embed-fns-282.html"))!!
        assertTrue(b, b.startsWith("https://apiraw1.streamplay.win/o/v-master.m3u8/VTJGc2RH"))
        assertFalse(b.contains('"'))
    }

    @Test fun oldPostsWithVodMasterAreStillExtracted() {
        val u = JavCCParser.masterUrl(text("embed-abp-776-rm-dead.html"))!!
        assertTrue(u, u.startsWith("https://api.videplay.us/t/vod-master.m3u8/"))
    }

    @Test fun masterQualityAndPlaylistCheck() {
        val master = text("master-fns-282.m3u8")
        assertTrue(JavCCParser.isPlaylist(master))
        assertEquals(720, JavCCParser.masterHeight(master))
        assertFalse(JavCCParser.isPlaylist("<html><head><title>404 Not Found</title>"))
        assertNull(JavCCParser.masterHeight("#EXTM3U\n#EXTINF:10,\nseg.ts"))
    }

    @Test fun embedOrigin() {
        assertEquals("https://x.videplay.us/", JavCCParser.origin("https://x.videplay.us/x/GjOlN6RHQAvkeCgK"))
        assertNull(JavCCParser.origin("not a url"))
        assertNotNull(JavCCParser.origin("https://a.b/c"))
    }
}
