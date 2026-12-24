package com.nropvox

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages saved from ltxjav.com on 2026-12-12; see ltxjav.com-recon. */
class LtxJavParserTest {
    private val base = "https://ltxjav.com"

    private fun text(name: String) = javaClass.getResource("/ltxjav/$name")!!.readText()
    private fun page(name: String): Document = Jsoup.parse(text(name), "$base/")

    @Test fun listUrlsAppendThePageParam() {
        assertEquals("$base/videos", LtxJavParser.listUrl(base, "videos", 1))
        assertEquals("$base/videos?page=2", LtxJavParser.listUrl(base, "videos", 2))
        assertEquals("$base/videos?category=uncensored&page=3", LtxJavParser.listUrl(base, "videos?category=uncensored", 3))
        assertEquals("$base/videos?sort=views", LtxJavParser.listUrl(base, "videos?sort=views", 1))
    }

    @Test fun searchUrlEncodes() {
        assertEquals("$base/search?q=jun+kakei", LtxJavParser.searchUrl(base, " jun kakei "))
    }

    @Test fun slugsComeFromVideoUrls() {
        assertEquals("ssni-737", LtxJavParser.slugOf("https://ltxjav.com/video/ssni-737"))
        assertEquals("god-of-auction-ep-2-2025", LtxJavParser.slugOf("https://ltxjav.com/video/god-of-auction-ep-2-2025?x=1"))
        assertNull(LtxJavParser.slugOf("https://ltxjav.com/idol/jun-kakei"))
    }

    @Test fun subtitleCodesOnlyForPlainJavCodes() {
        assertEquals("ssni-737", LtxJavParser.subtitleCode("ssni-737"))
        assertEquals("heyzo-1234", LtxJavParser.subtitleCode("HEYZO-1234"))
        assertEquals("fc2-ppv-1234567", LtxJavParser.subtitleCode("fc2-ppv-1234567"))
        assertEquals("300mium-123", LtxJavParser.subtitleCode("300mium-123"))
        assertNull(LtxJavParser.subtitleCode("carib-080426-001"))
        assertNull(LtxJavParser.subtitleCode("god-of-auction-ep-2-2025"))
        assertNull(LtxJavParser.subtitleCode("women-i-want-to-eat-1234"))
    }

    @Test fun titlesKeepTheCodeAndDropTheLabel() {
        assertEquals("SSNI-737 Extreme Orgasms", LtxJavParser.cleanTitle("[Jasna LTX Restored SSNI-737] Extreme Orgasms"))
        assertEquals("HUNTB-291 A \"quoted\" title", LtxJavParser.cleanTitle("[LTX HUNTB-291] A \"quoted\" title"))
        assertEquals("CARIB-080426-001 First experience", LtxJavParser.cleanTitle("[CARIB-080426-001] First experience"))
        assertEquals("God of Auction Ep 2 (2025)", LtxJavParser.cleanTitle("God of Auction Ep 2 (2025)"))
    }

    @Test fun listCardsAre32WithRelativeThumbsMadeAbsolute() {
        val doc = page("videos.html")
        val cards = LtxJavParser.cards(doc, base)
        assertEquals(32, cards.size)
        assertEquals(32, cards.map { it.url }.distinct().size)
        val first = cards.first()
        assertEquals("$base/video/huntb-291", first.url)
        assertTrue(first.title.startsWith("HUNTB-291 "))
        assertEquals("$base/thumbnail/huntb-291/cover.webp", first.poster)
        assertTrue(cards.all { it.poster!!.startsWith("$base/thumbnail/") })
        assertTrue(LtxJavParser.hasNext(doc))
    }

    @Test fun searchPageHasCardsAndNoPager() {
        val doc = page("search-kakei.html")
        val cards = LtxJavParser.cards(doc, base)
        assertEquals(listOf("$base/video/ssni-737"), cards.map { it.url })
        assertFalse(LtxJavParser.hasNext(doc))
    }

    @Test fun lastPageHasNoNext() {
        assertFalse(LtxJavParser.hasNext(Jsoup.parse("""<a href="/videos?page=134" rel="prev">p</a><span>135</span>""")))
    }

    @Test fun ltxDetail() {
        val d = LtxJavParser.detail(page("video-ssni-737.html"), base)!!
        assertTrue(d.title.startsWith("SSNI-737 Extreme Orgasms"))
        assertEquals("$base/thumbnail/ssni-737/cover.webp", d.poster)
        assertEquals(150, d.minutes) // PT2H29M48S
        assertEquals(listOf("Jun Kakei"), d.idols)
        assertEquals(listOf("Big Tits", "Oil", "Squirt", "Threesome"), d.tags)
        assertEquals("SSNI-737", d.props.first { it.first == "Code" }.second)
        assertEquals("S1 NO.1 STYLE", d.props.first { it.first == "Label" }.second)
        assertEquals("Jasna LTX", d.props.first { it.first == "Restored with" }.second)
        assertTrue(d.related.isNotEmpty())
        val plot = LtxJavParser.plot(d)!!
        assertTrue(plot.contains("Code: SSNI-737"))
        assertFalse(plot.contains("Type:"))
    }

    @Test fun uncensoredDetailHasNoIdolOrTags() {
        val d = LtxJavParser.detail(page("video-carib.html"), base)!!
        assertTrue(d.title.startsWith("CARIB-080426-001 First experience"))
        assertEquals(61, d.minutes) // PT1H1M5S
        assertTrue(d.idols.isEmpty())
        assertTrue(d.tags.isEmpty())
        assertEquals("$base/thumbnail/carib-080426-001.delogo-v1/thumbnail.webp", d.poster)
    }

    @Test fun koreanDetailListsEveryIdolOnce() {
        val d = LtxJavParser.detail(page("video-korean.html"), base)!!
        assertEquals("God of Auction Ep 2 (2025)", d.title)
        assertEquals(listOf("Ga Won", "Sang Woo", "Yoon Jung"), d.idols)
    }

    @Test fun isoDurations() {
        assertEquals(150, LtxJavParser.isoMinutes("PT2H29M48S"))
        assertEquals(1, LtxJavParser.isoMinutes("PT59S"))
        assertEquals(60, LtxJavParser.isoMinutes("PT1H"))
        assertNull(LtxJavParser.isoMinutes("garbage"))
    }

    @Test fun plainStreamUrlIsUnescaped() {
        assertEquals(
            "https://media8.ltxjav.com/videos/ssni-737/playlist.m3u8",
            LtxJavParser.streamUrl(text("embed-ssni-737.html"))
        )
    }

    @Test fun tokenizedStreamUrlKeepsAmpersandsAndEncodedSlashes() {
        val url = LtxJavParser.streamUrl(text("embed-carib.html"))!!
        assertTrue(url.startsWith("https://media6.ltxjav.com/bcdn_token=HS256-"))
        assertTrue("&expires=" in url)
        assertTrue("&token_path=%2Fvideos%2Fcarib-080426-001.delogo-v1%2F/videos/carib-080426-001.delogo-v1/playlist.m3u8" in url)
        assertFalse("u0026" in url)
        assertFalse('\\' in url)
    }

    @Test fun missingFileIsNull() {
        assertNull(LtxJavParser.streamUrl("<html>no player</html>"))
        assertNull(LtxJavParser.streamUrl("""file: "not-a-url""""))
    }

    @Test fun playlistTextIsReadFromTheScriptResult() {
        val result = "\"#EXTM3U\\n#EXTINF:6.0,\\nhttps://media8.ltxjav.com/videos/dass-490/segment_000.ts?v=1-a\\n#EXT-X-ENDLIST\""
        org.junit.Assert.assertTrue(LtxJavPlayer.playlistOf(result)!!.lines()[2].startsWith("https://media8.ltxjav.com/"))
        org.junit.Assert.assertNull(LtxJavPlayer.playlistOf("\"\""))
        org.junit.Assert.assertNull(LtxJavPlayer.playlistOf("null"))
    }
}
