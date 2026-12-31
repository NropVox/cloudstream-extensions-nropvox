package com.nropvox

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages fetched from each site on 2026-10-30; SupJav's come from Wayback copies (supjav.com-recon). */
class JavStreamParserTest {
    private fun page(name: String, base: String): Document =
        Jsoup.parse(javaClass.getResource("/javstream/$name")!!.readText(), "$base/")

    @Test fun codesMatchEachSiteSpelling() {
        val fc2 = JavStreamParser.codeRegex("fc2ppv-5000545")!!
        listOf("FC2PPV 5000545", "fc2-ppv-5000545", "FC2-PPV-5000545", "/watch/fc2ppv-5000545.html")
            .forEach { assertTrue(it, fc2.containsMatchIn(it)) }
        val mida = JavStreamParser.codeRegex("mida-605")!!
        listOf("[4K]MIDA-605 Newcomer", "https://javgg.net/jav/mida-605/", "MIDA605")
            .forEach { assertTrue(it, mida.containsMatchIn(it)) }
        listOf("MIDA-6050", "XMIDA-605", "MIDA-605-RM", "mida-605-reduce-mosaic")
            .forEach { assertFalse(it, mida.containsMatchIn(it)) }
        assertNull(JavStreamParser.codeRegex("search"))
    }

    @Test fun fc2CodesAreSearchedByNumber() {
        assertEquals("5000545", JavStreamParser.searchQuery("fc2ppv-5000545"))
        assertEquals("5000545", JavStreamParser.searchQuery("FC2-PPV-5000545"))
        assertEquals("ipzz-979", JavStreamParser.searchQuery("ipzz-979"))
    }

    @Test fun legacyDataWasTheCodeMadeAbsolute() {
        assertEquals(
            JavStreamLinks("https://sextb.net/dldss-560", "dldss-560"),
            JavStreamParser.legacyLinks("https://sextb.net/dldss-560", "https://sextb.net")
        )
        assertEquals(
            JavStreamLinks("https://sextb.net/dldss-560", "dldss-560"),
            JavStreamParser.legacyLinks("dldss-560", "https://sextb.net")
        )
    }

    @Test fun sextbSkipsTheReducingMosaicUpload() {
        val base = "https://sextb.net"
        assertEquals(
            "$base/fvfpmkqz3",
            JavStreamParser.findPage(page("sextb-search-mida-605.html", base), "div.tray-item", "a", "mida-605", base)
        )
    }

    @Test fun javtifulCardTitleCarriesTheCode() {
        val base = "https://javtiful.com"
        assertEquals(
            "$base/video/115024/dldss-560-reducing-mosaic",
            JavStreamParser.findPage(
                page("javtiful-search-dldss-560.html", base),
                "article.video-card:not(.video-card--partner)", "a.video-card__title", "dldss-560", base
            )
        )
    }

    @Test fun missavPicksThePlainUpload() {
        val doc = page("missav-search-dldss-560.html", "https://missav.live")
        assertEquals("https://missav.live/en/dldss-560", JavStreamParser.missavPage(doc, "dldss-560"))
        assertNull(JavStreamParser.missavPage(doc, "ipzz-979"))
    }

    @Test fun javggSearchAndEmbeds() {
        val base = "https://javgg.net"
        assertEquals("$base/jav/mida-605/", JavStreamParser.javggUrl(base, "MIDA-605"))
        assertEquals(
            "$base/jav/mida-605/",
            JavStreamParser.findPage(page("javgg-search-mida-605.html", base), ".result-item", "a[href]", "mida-605", base)
        )
        assertEquals(
            listOf("https://f4jav.xyz/e/4g5hqofv", "https://earnvidjavgg.xyz/embed/t87wvwevuu2r", "https://vidara.so/e/fiNtTPFUaypO"),
            JavStreamParser.javggEmbeds(page("javgg-ipzz-979.html", base))
        )
    }

    @Test fun supjavSearchServersAndToken() {
        val base = "https://supjav.com"
        assertEquals(
            "$base/280884.html",
            JavStreamParser.findPage(page("supjav-search-zuko.html", base), "div.post", "a[href]", "zuko-040", base)
        )
        assertNull(JavStreamParser.findPage(page("supjav-search-zuko.html", base), "div.post", "a[href]", "zuko-04", base))
        val servers = JavStreamParser.supjavServers(page("supjav-detail-447006.html", base))
        assertEquals(3, servers.size) // FST, ST, VOE; the dead TV server is dropped
        val voe = page("supjav-player-voe.html", base).html()
        assertEquals(servers.last().reversed(), JavStreamParser.supjavToken(voe))
    }

    @Test fun javfc2WatchPageHasThePlaylist() {
        val base = "https://javfc2.xyz"
        assertEquals("$base/watch/fc2ppv-5000545.html", JavStreamParser.javFc2Url(base, "FC2PPV-5000545"))
        assertEquals(
            "https://stream.javfc2vid.top/hello/getmickey/a4cqormioqp4",
            JavStreamParser.javFc2Stream(page("javfc2-watch-fc2ppv-5000545.html", base))
        )
        assertEquals(
            "$base/watch/fns-269.html",
            JavStreamParser.findPage(
                page("javfc2-search-fns-269.html", base), JavStreamParser.JAVFC2_CARDS, JavStreamParser.JAVFC2_LINK, "fns-269", base
            )
        )
    }

    @Test fun javfc2StreamIsFoundInAnyScriptWithSources() {
        val moved = Jsoup.parse(
            """<script>var a = {src: "https://ads.example/x.js"}</script>
            <div class="modern-player-shell"><script>player.setup({ sources: [{ src : "https:\/\/stream.javfc2vid.top\/a\/b" }] })</script></div>"""
        )
        assertEquals("https://stream.javfc2vid.top/a/b", JavStreamParser.javFc2Stream(moved))
    }

    @Test fun javhdChecksTheCodeOnTheDetailPage() {
        val base = "https://javhdz.tv"
        assertEquals(
            "$base/cap-nhu-hoa-cang-hong-cua-em-idol-sato-meru-4016.html",
            JavStreamParser.javhdResults(page("javhd-search-sone-302.html", base), base).first()
        )
        val detail = page("javhd-detail-sone-302.html", base)
        assertTrue(JavStreamParser.javhdMatches(detail, "sone-302"))
        assertFalse(JavStreamParser.javhdMatches(detail, "sone-301"))
        assertEquals(listOf("4016" to "1", "4016" to "3", "4016" to "4"), JavStreamParser.javhdServers(detail))
        val stream = JavStreamParser.javhdStream(detail.selectFirst("#video")!!.html())
        assertTrue(stream, stream!!.startsWith("https://"))
    }

    @Test fun javhdAjaxPlayerIsAnIframe() {
        val player = """<div class="openload"><iframe src="https://asnwish.com/e/fmr81hu69ih2" scrolling="no"></iframe></div>"""
        assertEquals("https://asnwish.com/e/fmr81hu69ih2", JavStreamParser.iframeSrc(player))
        assertNull(JavStreamParser.javhdStream(player))
    }

    @Test fun catalogTitlesGiveTheCodeOtherSitesUse() {
        mapOf(
            "[4K]MIDA-605 Newcomer, Active College Student" to "MIDA-605",
            "[Reducing Mosaic]ZUKO-040 Manami Rei" to "ZUKO-040",
            "Uncensored - dldss-560 A Secret Encounter" to "DLDSS-560",
            "MIDA-605-RM Newcomer" to "MIDA-605",
            "586HNHU-0214 A Slender, Cute Beauty" to "586HNHU-0214",
            "3DSVR-1539 VR" to "3DSVR-1539",
            "T28-600 Title" to "T28-600",
            "OLM-049r Mother" to "OLM-049R",
            "TSSR-094-08 Title" to "TSSR-094-08",
            "1pondo-060726_001 Title" to "1PONDO-060726_001",
            "FC2PPV 4940812 [Uncensored] An Energetic" to "FC2PPV-4940812",
            "FC2-PPV-5000545 Title" to "FC2PPV-5000545",
            "FC2PPV-5021040" to "FC2PPV-5021040",
            "HEYZO 3819 Title" to "HEYZO-3819",
            "HZ-4016 Title" to "HEYZO-4016",
        ).forEach { (title, code) -> assertEquals(title, code, JavStreamParser.codeOf(title)) }
    }

    @Test fun titlesWithoutACodeGiveNone() {
        listOf("A J-cup Beauty", "18-year-old Student", "Picked Up SSIS-144", "060726_001 Title", "")
            .forEach { assertEquals(it, "", JavStreamParser.codeOf(it)) }
    }

    @Test fun urlsAndRowsNameTheirCatalog() {
        assertEquals(JavStreamCatalog.MISSAV, JavStreamCatalog.ofUrl("https://missav.live/en/dldss-560"))
        assertNull(JavStreamCatalog.ofUrl("https://theporndb.net/jav/9433e244-8cdb"))
        assertNull(JavStreamCatalog.ofUrl("https://sextb.net.example/x"))
        assertEquals(JavStreamCatalog.SUPJAV, JavStreamCatalog.ofRow("category/censored-jav"))
        assertEquals(JavStreamCatalog.JAVTIFUL, JavStreamCatalog.ofRow("https://javtiful.com/videos?sort=most_viewed"))
        assertEquals(JavStreamCatalog.SEXTB, JavStreamCatalog.of(null))
        assertEquals(JavStreamCatalog.SUPJAV, JavStreamCatalog.of("SUPJAV"))
    }

    @Test fun ltxjavSearchFindsTheCardByCodeAndTheEmbedHasThePlaylist() {
        val base = "https://ltxjav.com"
        val search = page("ltxjav-search-kakei.html", base)
        val cards = "a.vid-card[href^=/video/]"
        assertEquals("$base/video/ssni-737", JavStreamParser.findPage(search, cards, "a.vid-card", "SSNI-737", base))
        assertNull(JavStreamParser.findPage(search, cards, "a.vid-card", "SSNI-73", base))
        assertEquals("ssni-737", JavStreamParser.ltxjavSlug("$base/video/ssni-737"))
        val embed = javaClass.getResource("/javstream/ltxjav-embed-ssni-737.html")!!.readText()
        assertEquals("https://media8.ltxjav.com/videos/ssni-737/playlist.m3u8", JavStreamParser.ltxjavStream(embed))
        assertEquals("https://x.test/a?b=1&c=2", JavStreamParser.ltxjavStream("""file: "https:\/\/x.test\/a?b=1\u0026c=2","""))
        assertNull(JavStreamParser.ltxjavStream("no player here"))
    }

    @Test fun pikpakCatalogFindsCodesAndTheirFiles() {
        val index = PikCatalogIndex(MyPikPakParser.parseCatalog(javaClass.getResource("/javstream/pikpak-catalog-slice.json")!!.readText()))
        // Written `MIUM-1480` elsewhere, the share keeps `300MIUM-1480`.
        assertEquals("300MIUM-1480", index.find("MIUM-1480")?.code)
        assertNull(index.find("MIDA-605"))
        val folder = MyPikPakParser.folderIdFromPath(index.pathOf(index.find("MIUM-1480")!!.movie))
        assertTrue(folder.isNotBlank())
        val files = listOf(
            ProxyBrowseItem("1", "300MIUM-1480【LTX_60FPS】.mp4", "drive#file"),
            ProxyBrowseItem("2", "NOTHING-1.mp4", "drive#file"),
        )
        assertEquals(listOf("1"), MyPikPakParser.filesForCode(files, "MIUM-1480").map { it.id })
    }
}
