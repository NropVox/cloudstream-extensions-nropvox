package com.nropvox

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages saved from sextb.net on 2026-12-12 (trimmed to the parts the parser reads). */
class SexTBParserTest {
    private val base = "https://sextb.net"

    private fun text(name: String) = javaClass.getResource("/sextb/$name")!!.readText()
    private fun page(name: String): Document = Jsoup.parse(text(name), "$base/")

    @Test fun searchSlugJoinsWordsWithDashes() {
        assertEquals("yua-mikami", SexTBParser.searchSlug("yua mikami"))
        assertEquals("yua-mikami", SexTBParser.searchSlug("  Yua   Mikami ".lowercase()))
        assertEquals("IPX-001", SexTBParser.searchSlug("IPX-001"))
        assertEquals("abc-def-x-y", SexTBParser.searchSlug("abc/def?x#y"))
        assertEquals("fc2ppv-5021040", SexTBParser.searchSlug("fc2ppv-5021040"))
    }

    @Test fun searchUrlPutsThePagerInThePath() {
        assertEquals("$base/search/yua-mikami", SexTBParser.searchUrl(base, "yua mikami", 1))
        assertEquals("$base/search/yua-mikami/pg-3", SexTBParser.searchUrl(base, "yua mikami", 3))
    }

    @Test fun listUrlKeepsTheQueryAfterThePager() {
        val data = "$base/jav-uncensored?genre=all&sort=viewed"
        assertEquals(data, SexTBParser.listUrl(data, 1))
        assertEquals("$base/jav-uncensored/pg-2?genre=all&sort=viewed", SexTBParser.listUrl(data, 2))
        assertEquals("$base/new-releases/pg-4", SexTBParser.listUrl("$base/new-releases/", 4))
    }

    @Test fun menuLinksGiveTheRealListUrls() {
        val menu = Jsoup.parse(
            """<ul class="navbar-submenu"><li><a href="/genre/ltx-encode-s69gd8nr">LTX</a></li>
            <li><a href="/genre/beautiful-girl-gfj6q48a">Beautiful Girl</a></li></ul>
            <a href="https://sextb.net/studio/fc2ppv-o4hnp3df">FC2PPV</a><a href="/genres">All</a><a href="/bony-220">BONY-220</a>"""
        )
        assertEquals(
            mapOf(
                "$base/genre/ltx-encode" to "$base/genre/ltx-encode-s69gd8nr",
                "$base/genre/beautiful-girl" to "$base/genre/beautiful-girl-gfj6q48a",
                "$base/studio/fc2ppv" to "$base/studio/fc2ppv-o4hnp3df",
            ),
            SexTBParser.menuLinks(menu, base)
        )
    }

    @Test fun listCardsSkipTheAdAndKeepCodeQualityAndPoster() {
        val cards = SexTBParser.cards(page("search-page1.html"), base)
        assertEquals(5, cards.size)
        cards.forEach {
            assertTrue(it.url, it.url.startsWith("$base/"))
            assertFalse(it.url, it.url.contains("advertise"))
            assertNotNull(it.poster)
            assertTrue(it.poster!!, it.poster!!.startsWith("https://"))
        }
        assertTrue(cards.all { it.title.isNotBlank() })
        assertTrue(cards.any { it.hd })
    }

    @Test fun fc2CardsCarryTheirCodeInTheTitle() {
        val cards = SexTBParser.cards(page("list-fc2.html"), base)
        assertEquals(4, cards.size)
        cards.forEach { assertTrue(it.title, it.title.contains("FC2PPV-", ignoreCase = true)) }
    }

    @Test fun displayTitleAddsTheCodeOnlyWhenMissing() {
        assertEquals("RKI-632 Title", SexTBParser.displayTitle("RKI-632", "Title"))
        assertEquals("RKI-632-RM [LTX] Title", SexTBParser.displayTitle("RKI-632-RM", "RKI-632-RM [LTX] Title"))
        assertEquals("Title", SexTBParser.displayTitle(null, "Title"))
        assertEquals("Title", SexTBParser.displayTitle("  ", "Title"))
    }

    @Test fun pagerSaysWhetherThereIsANextPage() {
        assertTrue(SexTBParser.hasNext(page("search-page1.html")))
        val last = Jsoup.parse("<ul class='pagination'><li><a href='/x/pg-6'>&lsaquo; Prev</a></li><li><a class='current'>7</a></li></ul>")
        assertFalse(SexTBParser.hasNext(last))
        assertFalse(SexTBParser.hasNext(Jsoup.parse("<div>No pager at all</div>")))
    }

    @Test fun noResultPageIsEmptyEvenThoughItListsOtherCards() {
        val doc = page("search-empty.html")
        assertTrue(doc.select("div.tray-item.movie-card").isNotEmpty())
        assertTrue(SexTBParser.isEmptyResult(doc))
        assertTrue(SexTBParser.cards(doc, base).isEmpty())
        assertFalse(SexTBParser.isEmptyResult(page("search-page1.html")))
        // Even with a pager further down the page, an empty search must not ask for page 2.
        val withPager = Jsoup.parse(text("search-empty.html") + "<ul class='pagination'><li><a href='/x/pg-2'>Next &rsaquo;</a></li></ul>")
        assertFalse(SexTBParser.hasNext(withPager))
    }

    @Test fun relatedJsonBecomesCardsLinkedByGuidOrCode() {
        val cards = SexTBParser.related(text("related.json"), base)
        assertEquals(12, cards.size)
        assertEquals("$base/cr-112026-001", cards[0].url)
        assertEquals("CR-112026-001 A specialized housekeeping service that the wealthy are flocking to hire", cards[0].title)
        assertTrue(cards[0].poster!!.startsWith("https://cdn001.imggle.net/"))
        // HTML entities in the JSON names are decoded.
        val lewd = cards.first { it.url.endsWith("/fsdss-375-rm") }
        assertTrue(lewd.title, lewd.title.contains("Rin Natsuki's"))
        assertFalse(lewd.title.contains("&#39;"))
    }

    @Test fun relatedJunkIsEmpty() {
        assertTrue(SexTBParser.related("<html>404</html>", base).isEmpty())
        assertTrue(SexTBParser.related("[]", base).isEmpty())
    }

    @Test fun recommendationHtmlUsesTheListCards() {
        val cards = SexTBParser.cards(page("recommend.html"), base)
        assertEquals(3, cards.size)
        assertEquals("$base/2sw9h2i0", cards[0].url)
    }

    @Test fun headingSplitsCodeEnglishAndJapanese() {
        val h1 = page("watch-ltx.html").selectFirst("h1.film-info-title")!!
        val (code, english, japanese) = SexTBParser.splitHeading(h1)
        assertEquals("RKI-632-RM", code)
        assertTrue(english, english.startsWith("[LTX] [Reducing Mosaic] One Day Suddenly"))
        assertTrue(english, english.endsWith("Akari Minase"))
        assertFalse(english.contains("RKI"))
        assertEquals("ある日突然、俺専属奴●になりたい女「ご主人様今日もいっぱいしゃぶらせて頂き有り難うございました」 皆瀬あかり", japanese)
    }

    @Test fun headingWithoutJapaneseLine() {
        val h1 = Jsoup.parse("""<h1 class="film-info-title"><strong><a href="/search/x-1">X-1</a> Plain title</strong></h1>""")
            .selectFirst("h1")!!
        val (code, english, japanese) = SexTBParser.splitHeading(h1)
        assertEquals("X-1", code)
        assertEquals("Plain title", english)
        assertNull(japanese)
    }

    @Test fun watchPageDetail() {
        val d = SexTBParser.detail(page("watch-ltx.html"), base)!!
        assertEquals("RKI-632-RM", d.code)
        assertTrue(d.title, d.title.startsWith("RKI-632-RM [LTX] [Reducing Mosaic]"))
        assertNotNull(d.japaneseTitle)
        assertEquals("https://pics.dmm.co.jp/mono/movie/adult/rki632/rki632pl.jpg", d.poster)
        assertEquals(2022, d.year)
        assertEquals(130, d.durationMinutes)
        assertEquals(listOf("Creampie", "Beautiful Girl", "Masturbation", "Deep Throat", "Reducing Mosaic", "LTX Decensored"), d.genres)
        assertEquals(listOf("Rookie"), d.studio)
        assertTrue("label repeats the studio", d.labels.isEmpty())
        assertEquals(listOf("Akari Kaise", "Akari Minase"), d.cast)
        assertEquals(listOf("Aron ★ Mask"), d.directors)
        assertEquals("One day, suddenly, a woman who wants to become my exclusive slave", d.series)
        assertTrue(d.hd)
        assertEquals("https://f4scdn.com/e/mc8z95xf", d.trailer)
        assertTrue(d.hasPlayers)
        assertTrue(d.plot!!, d.plot!!.startsWith("This woman is an underground idol"))
        assertFalse(d.plot!!.contains("Rate and discuss"))
        assertFalse(d.plot!!.contains("Genre:"))
    }

    @Test fun otherVersionsAreListedFromThePage() {
        val v = SexTBParser.versions(page("watch-ltx.html"), base)
        assertEquals(listOf("$base/rki-632"), v.map { it.url })
    }

    @Test fun filmIdComesFromTheScriptOrTheServerButtons() {
        assertEquals("16837387", SexTBParser.filmId("<script> var filmId = 16837387; window.__pt = 'x'; </script>"))
        assertEquals("16837387", SexTBParser.filmId("no script", Jsoup.parse("""<div class="episode-list"><button class="btn-player" data-source="16837387" data-id="1">F4</button></div>""")))
        assertNull(SexTBParser.filmId("nothing"))
    }

    @Test fun synopsisKeepsOnlyTheStory() {
        val raw = "A-1 - Title. This movie release date Nov. 08, 2022 is about A quiet town. Then a stranger arrives. Genre: drama, thriller. Rate and discuss this video with other people. LTX version."
        assertEquals("A quiet town. Then a stranger arrives.", SexTBParser.synopsis(raw))
        assertNull(SexTBParser.synopsis("A-1 - Title. Rate and discuss this video with other people."))
        assertNull(SexTBParser.synopsis(null))
        assertNull(SexTBParser.synopsis("  "))
    }
}
