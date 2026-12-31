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

    private fun json(name: String): String = javaClass.getResource("/javstream/$name")!!.readText()

    private fun code(externalId: String, url: String? = null) =
        JavStreamParser.tpdbCode(TpdbTitle(id = "x", externalId = externalId, url = url))

    @Test fun tpdbExternalIdsBecomeTheCodesOtherSitesUse() {
        val r18 = "https://r18.dev/videos/vod/movies/detail/-/id="
        assertEquals("MIDA-605", code("mida-605"))
        assertEquals("DHT-1384", code("dht-01384"))
        assertEquals("HOD-014", code("hod-00014"))
        assertEquals("XV-316", code("xv-000316"))
        assertEquals("JDXO-55431", code("jdxo-00055431"))
        assertEquals("VRKM-1950", code("vrkm-0195-0", "${r18}vrkm01950"))
        assertEquals("DHT-1380", code("dht-0138-0", "${r18}dht01380/"))
        assertEquals("MIDV-366", code("4midv-366"))
        assertEquals("HEYZO-3819", code("hz-3819"))
    }

    @Test fun tpdbCodesThatAreRightAlreadyStay() {
        listOf("MIDA-005", "TSM-54", "MGOD-0001", "522DHT-0303", "300MIUM-1408", "3DSVR-1539", "CR-081014", "1P-060726", "TSSR-094-08")
            .forEach { assertEquals(it, code(it.lowercase())) }
        assertEquals("", JavStreamParser.tpdbCode(TpdbTitle(id = "x")))
    }

    @Test fun tpdbSearchKeepsOneCardPerCode() {
        val list = JavStreamParser.tpdbList(json("tpdb-search-midv-366.json"))
        assertEquals(listOf("midv-366", "4midv-366"), list.data.take(2).map { it.externalId })
        val cards = JavStreamParser.tpdbCards(list.data)
        assertEquals(1, cards.count { JavStreamParser.tpdbCode(it) == "MIDV-366" })
        assertEquals(list.data.size - 1, cards.size)
        assertTrue(cards.all { JavStreamParser.tpdbCover(it)!!.startsWith("https://cdn.theporndb.net/") })
    }

    @Test fun tpdbPagesUntilThereIsNoNextLink() {
        assertEquals("x", JavStreamParser.tpdbList("""{"data":[],"links":{"next":"x"},"meta":{}}""").links?.next)
        assertNull(JavStreamParser.tpdbList("""{"data":[],"links":{"next":null}}""").links?.next)
        assertNull(JavStreamParser.tpdbList("""{"data":[]}""").links) // `/similar` has no paging
    }

    @Test fun tpdbNamesStartWithTheCode() {
        fun name(id: String, title: String) = JavStreamParser.tpdbName(TpdbTitle(id = "x", externalId = id, title = title))
        assertEquals("DHT-1384 Married Woman's Affair", name("dht-01384", "DHT-01384: Married Woman's Affair"))
        assertEquals("MIDV-366 Rookie", name("4midv-366", "4Midv-366 - Rookie"))
        assertEquals("100TV-302 The Younger Sister!", name("100tv-302", "The Younger Sister!"))
    }

    @Test fun tpdbDetail() {
        val title = JavStreamParser.tpdbTitle(json("tpdb-detail-mida-605.json"))!!
        assertEquals("MIDA-605", JavStreamParser.tpdbCode(title))
        assertEquals("MIDA-605 Newcomer, H-Cup College Student, Chiharu Okui Av Debut!", JavStreamParser.tpdbName(title))
        assertEquals("2026-04-21", title.date)
        assertEquals(11400, title.duration)
        assertTrue(title.tags!!.any { it.name == "Big Tits" })
        assertEquals(listOf("Haru Okuichi"), JavStreamParser.tpdbActors(title).map { it.first })
        assertTrue(title.background!!.large!!.startsWith("https://cdn.theporndb.net/"))
        assertEquals(title.background!!.medium, JavStreamParser.tpdbCover(title))
        assertEquals("p", JavStreamParser.tpdbCover(TpdbTitle(id = "x", poster = "p")))
    }

    @Test fun tpdbPagesAndQueries() {
        val base = "https://theporndb.net"
        assertEquals("9433e244-8cdb", JavStreamParser.tpdbId("$base/jav/9433e244-8cdb", base))
        assertNull(JavStreamParser.tpdbId("https://javdb.com/v/1AWpaY", base))
        assertEquals("mida-605", JavStreamParser.tpdbQuery(" mida605 "))
        assertEquals("mida 605", JavStreamParser.tpdbQuery("mida 605"))
        assertEquals("chiharu okui", JavStreamParser.tpdbQuery("chiharu okui"))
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
