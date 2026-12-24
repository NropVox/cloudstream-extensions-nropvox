package com.nropvox

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Markup saved from javtiful.com on 2026-12-24. */
class JavtifulParserTest {
    @Test fun formPaginationHasNextPage() {
        val doc = Jsoup.parse(
            """<nav class="pagination"><span class="pagination__link is-disabled">Previous</span>
            <form class="listing-get" method="get" action="/search"><input type="hidden" name="q" value="yua"><button class="pagination__link is-active">1</button></form>
            <form class="listing-get" method="get" action="/search"><input type="hidden" name="page" value="2"><input type="hidden" name="q" value="yua"><button class="pagination__link">2</button></form></nav>"""
        )
        assertTrue(JavtifulParser.hasNextPage(doc, 1))
        assertFalse(JavtifulParser.hasNextPage(doc, 2))
    }

    @Test fun linkPaginationHasNextPage() {
        val doc = Jsoup.parse("""<nav class="pagination"><a class="pagination__link" href="/videos?page=2">2</a></nav>""")
        assertTrue(JavtifulParser.hasNextPage(doc, 1))
        assertFalse(JavtifulParser.hasNextPage(doc, 2))
        assertFalse(JavtifulParser.hasNextPage(Jsoup.parse("<p>No results</p>"), 1))
    }

    @Test fun tagsIncludeCategoriesAndTagButtons() {
        val doc = Jsoup.parse(
            """<div class="watch-detail"><strong>Categories</strong><div class="watch-link-list"><a href="/category/big-tits" class="watch-link-chip is-category">Big Tits</a></div></div>
            <div class="watch-detail"><strong>Tags</strong><form class="watch-link-list"><button class="watch-link-chip" name="q" value="solowork">solowork</button><button class="watch-link-chip" name="q" value="big tits">big tits</button></form></div>"""
        )
        assertEquals(listOf("Big Tits", "solowork"), JavtifulParser.tags(doc))
    }

    @Test fun runtimeBecomesMinutes() {
        assertEquals(120, JavtifulParser.minutes("Watch DKN-007 at Javtiful · Channel: PRESTIGE · Runtime: 2:00:21"))
        assertEquals(45, JavtifulParser.minutes("Runtime: 45:10"))
        assertNull(JavtifulParser.minutes(null))
    }
}
