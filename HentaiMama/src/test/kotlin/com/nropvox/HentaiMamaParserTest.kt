package com.nropvox

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HentaiMamaParserTest {
    private val base = "https://hentaimama.io"
    private val cards = HentaiMamaParser.cards(
        Jsoup.parse(javaClass.getResource("/hentaimama/cards.html")!!.readText(), "$base/")
    )

    @Test fun theAdvertCardIsLeftOut() {
        assertEquals(3, cards.size)
        cards.forEach { assertTrue(it.url, it.url.startsWith("$base/tvshows/") || it.url.startsWith("$base/episodes/")) }
        cards.forEach { assertTrue("${it.poster}", it.poster!!.startsWith("https://")) }
    }

    @Test fun sourcesComeOutAsJson() {
        val embed = """jwplayer("p").setup({ sources: [{"file":"https://gdvid.info/a/1080p.mp4","label":"1080p","type":"mp4"},
            {"file":"https://gdvid.info/a/720p.mp4","label":"720p","type":"mp4"}], image: "x" })"""
        val json = HentaiMamaParser.sourcesJson(embed)!!
        assertTrue(json, json.startsWith("[{") && json.endsWith("}]") && "720p" in json)
        assertNull(HentaiMamaParser.sourcesJson("<html>no player</html>"))
    }
}
