package com.nropvox

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixtures are trimmed responses saved on 2026-12-25 (pornhoarder.org-recon). */
class PornHoarderParserTest {
    private val base = "https://ww8.pornhoarder.org"

    private fun fixture(name: String): Document =
        Jsoup.parse(javaClass.getResource("/$name")!!.readText())

    @Test
    fun searchCardsAndPager() {
        val doc = fixture("search.html")
        val cards = PornHoarderParser.cards(doc, base)
        assertEquals(2, cards.size)
        assertEquals("Honey Haze Step Sister Deepthroat", cards[0].title)
        assertTrue(cards[0].url.startsWith("$base/video/honey-haze"))
        assertTrue(cards[0].poster!!.matches(Regex("https://pornhoarder\\.pics/img/small/.+_1\\.jpg")))
        // The sample is page 1 of 16.
        assertTrue(PornHoarderParser.hasNextPage(doc, 1))
        assertFalse(PornHoarderParser.hasNextPage(doc, 16))
    }

    @Test
    fun watchPageDetail() {
        val detail = PornHoarderParser.detail(fixture("watch.html"), base)!!
        assertEquals("MommysBoy Mellanie Monroe You re A Catch Honey", detail.title)
        assertEquals("https://pornhoarder.pics/img/large/94/949096b2c136709946_1.jpg", detail.poster)
        assertEquals("MommysBoy Mellanie Monroe You re A Catch Honey", detail.plot)
        assertEquals(listOf("MommysBoy"), detail.tags)
        assertEquals(
            listOf(
                PornHoarderParser.Actor(
                    "Mellanie Monroe",
                    "https://pornhoarder.pics/img/pornstars/mellanie-monroe-t.jpg",
                )
            ),
            detail.actors,
        )
        assertEquals(31, detail.durationMinutes)
        assertEquals(2, detail.similar.size)
    }

    @Test
    fun watchPageServersAndPlayer() {
        val doc = fixture("watch.html")
        assertEquals(
            listOf("$base/video/mommysboy-mellanie-monroe-you-re-a-catch-honey/VHBzQlhiaFNKdlhtdUVOeWFSYmJHamZYd0tBcXYzK2NpQjRIeDgzanRzaz0="),
            PornHoarderParser.alternatePages(doc, base),
        )
        assertEquals(
            "https://pornhoarder.net/player.php?video=dU9rNjViUUh4QU11bCtIWlU2YUdONnFVVk9SSkZ4aVVVdFcreWhSd1JuQT0=",
            PornHoarderParser.playerUrl(doc, base),
        )
    }

    @Test
    fun playerAnswerNamesTheHostEmbed() {
        val player = "https://pornhoarder.net/player.php?video=x"
        assertEquals("https://playmogo.com/e/oqdhpvrw7qbw/", PornHoarderParser.embedUrl(fixture("player.html"), player))
        // Before POST play= the player only holds a play button.
        assertNull(PornHoarderParser.embedUrl(Jsoup.parse("<body><div class='play-button'></div></body>"), player))
    }

    @Test
    fun captchaIsNotMistakenForAnEmbed() {
        val captcha = Jsoup.parse(
            """<body><div class="main-loader captcha"><form method="post">
                <input type="hidden" value="NUtE" name="captcha_id"></form></div></body>"""
        )
        assertTrue(PornHoarderParser.isCaptcha(captcha))
        assertFalse(PornHoarderParser.isCaptcha(fixture("player.html")))
    }

    @Test
    fun missingPartsAreNullOrEmpty() {
        val empty = Jsoup.parse("<html><body></body></html>")
        assertNull(PornHoarderParser.detail(empty, base))
        assertNull(PornHoarderParser.playerUrl(empty, base))
        assertTrue(PornHoarderParser.alternatePages(empty, base).isEmpty())
        assertFalse(PornHoarderParser.hasNextPage(empty, 1))
    }

    @Test
    fun searchFormRepeatsServersAndSkipsDeadOnes() {
        val form = PornHoarderParser.searchForm("honey", sort = 1, date = 0, page = 2)
        assertTrue(form.containsAll(listOf("search" to "honey", "sort" to "1", "page" to "2")))
        val servers = form.filter { it.first == "servers[]" }.map { it.second }
        assertTrue("21" in servers)
        assertTrue(servers.none { it in setOf("35", "40", "44", "47", "48") })
    }

    @Test
    fun durations() {
        assertEquals(10, PornHoarderParser.minutes("10:03"))
        assertEquals(62, PornHoarderParser.minutes("1:02:10"))
        assertEquals(1, PornHoarderParser.minutes("0:42"))
        assertNull(PornHoarderParser.minutes("unknown"))
    }
}
