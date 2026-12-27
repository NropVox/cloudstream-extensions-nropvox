package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Samples saved 2026-12-12 from the first share VP7IOyfgYMS2rEYv-U0YAEWko2 via mypikpak-proxy (and its pikpak-catalog-2026-12-12.json); the v311 listing is from the re-share VP924CXFzooeEZNezrk_z1Pho2, 2026-12-19. */
class MyPikPakParserTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()

    private val catalog by lazy { PikCatalogIndex(MyPikPakParser.parseCatalog(res("catalog_slice.json"))) }

    @Test fun pathSegmentsDecodeToPlainIds() {
        // Pairs checked against the recon's path_id.py and the ids the proxy listed for the first share (the segments
        // are obfuscated with that share's id, so they decode with it, not with the current SHARE_ID).
        val old = "VP7IOyfgYMS2rEYv-U0YAEWko2"
        assertEquals("VP8_0N5o8LvKwKIibkc-dbvuo2", MyPikPakParser.decodeSegment("AAH36_mIkH98bOQNlwomdf5Ko2_VP8", old))
        assertEquals("VP6KMuCRsV8nHIdKmWWo7Rn7o2", MyPikPakParser.decodeSegment("AABCCcdx0ZuRsMFlYCiw7Vxfo2_VP6", old))
        assertEquals("VP8XVzR9CjoQoPpJkrto911bo2", MyPikPakParser.decodeSegment("AAHfbBOdav6mDLxma_Zw9xj_o2_VP8", old))
        assertEquals("VP8XVzR9CjoQoPpJkrto911bo2", MyPikPakParser.decodeSegment("VP8XVzR9CjoQoPpJkrto911bo2", old))
        assertEquals("AAHfbBOdav6mDLxma_Zw9xj_o2_VP8", MyPikPakParser.encodeSegment("VP8XVzR9CjoQoPpJkrto911bo2", old))
        assertEquals(
            "VP8XVzR9CjoQoPpJkrto911bo2",
            MyPikPakParser.folderIdFromPath("AABCCcdx0ZuRsMFlYCiw7Vxfo2_VP6/AAHfbBOdav6mDLxma_Zw9xj_o2_VP8", old),
        )
        // Plain ids (what catalog v2 stores) pass through whichever share is given.
        assertEquals("VP8XVzR9CjoQoPpJkrto911bo2", MyPikPakParser.decodeSegment("VP8XVzR9CjoQoPpJkrto911bo2"))
    }

    @Test fun codesComeOutOfFileNames() {
        assertEquals("STARS-359", MyPikPakParser.extractCode("STARS-359【LTX_LTX_60FPS.VFI_98T.mp4"))
        assertEquals("300MIUM-1480", MyPikPakParser.extractCode("300MIUM-1480【LTX】こんなパッツパツの尻と乳.mp4"))
        assertEquals("NHDTC-278", MyPikPakParser.extractCode("NHDTC-278【Natural High-LTX】マジックミラー号逆NTR.mp4"))
        assertNull(MyPikPakParser.extractCode("screen-1.jpg".replace("-1", "")))
        assertEquals("MIUM-1480", MyPikPakParser.canonCode("300mium-1480"))
        assertEquals("LUXU-1901", MyPikPakParser.canonCode("259LUXU-1901"))
        assertEquals("STARS-359", MyPikPakParser.canonCode("STARS-359"))
        assertTrue(MyPikPakParser.isVideo("a.MKV"))
        assertFalse(MyPikPakParser.isVideo("pikpak-catalog-2026-12-12.json"))
    }

    @Test fun everyListedVideoHasACode() {
        val page = MyPikPakParser.parseBrowse(res("browse_update_folder.json"))
        assertEquals(25, page.items.size)
        assertTrue(page.nextPageToken.isNotEmpty())
        val videos = page.items.filter { !it.isFolder && MyPikPakParser.isVideo(it.name) }
        assertEquals(25, videos.size)
        assertTrue(videos.all { MyPikPakParser.extractCode(it.name) != null })
        assertEquals(5200.0, page.items[1].duration!!, 0.0)
        assertEquals(14718529269L, page.items[3].size)
    }

    @Test fun titlesDropTagsAndExtension() {
        assertEquals("YMDS-304 マチアプ生ナカちゃん！", MyPikPakParser.cleanTitle("YMDS-304【LTX】マチアプ生ナカちゃん！.mp4"))
        assertEquals(
            "SGKI-122 釈アリス TBS系美女",
            MyPikPakParser.cleanTitle("SGKI-122【LTX】【破解 ED2K JASNA0.13 LTX】 釈アリス TBS系美女 【1V 7.6G 135分 1K】.mp4"),
        )
        assertEquals("STARS-359", MyPikPakParser.cleanTitle("STARS-359【LTX_LTX_60FPS.VFI_98T.mp4"))
        assertEquals("60FPS", MyPikPakParser.variantLabel("STARS-359【LTX_LTX_60FPS.VFI_98T.mp4"))
        assertEquals("CD2", MyPikPakParser.variantLabel("ABP-123-CD2【LTX】.mp4"))
        assertNull(MyPikPakParser.variantLabel("SVVRT-091【LTX】素人バラエティ.mp4"))
    }

    @Test fun newestCatalogFileIsPicked() {
        val items = MyPikPakParser.parseBrowse(res("browse_filter_folder.json")).items
        val latest = MyPikPakParser.latestCatalog(items)!!
        assertEquals("pikpak-catalog-2026-12-12.json", latest.name)
        assertEquals("VP8dB4VNolDMYtJSaIAzbT2Eo2", latest.id)
        assertTrue(MyPikPakParser.isFilterFolder("1. TamperMonkey Filter V2.3"))
        assertFalse(MyPikPakParser.isFilterFolder("2. Update 12-12【LTX - 216V】"))
    }

    @Test fun catalogRowsAndLookups() {
        val idx = catalog
        assertEquals(listOf("259LUXU-1024", "300NTK-300", "390JAC-102"), idx.flaggedNew.map { it.code })
        assertEquals("2026-12-12", idx.latest.first().movie.d)
        // Fewer than MIN_VOTES votes (YMDS-304: 8, 200GANA-3477: 32) keeps a title out of Top rated.
        assertFalse(idx.topRated.any { it.code == "YMDS-304" || it.code == "200GANA-3477" })
        assertEquals("200GANA-3497", idx.topRated.first().code)
        assertEquals("300MIUM-1480", idx.find("MIUM-1480")!!.code)
        val entry = idx.find("107SENN-006")!!
        assertEquals(listOf("Kirishima Reona"), idx.actressesOf(entry.movie).map { it.name })
        assertEquals("AABCCcdx0ZuRsMFlYCiw7Vxfo2_VP6/AAAIALoZd2Z775loWCN3VILvo2_VP7", idx.pathOf(entry.movie))
        assertEquals("Tsuno Miho【通野未帆 - LTX - 14V】", idx.actressFolders.single().folder.name)
        assertEquals("2. Update 12-12【LTX - 216V】", idx.collectionFolders.first().folder.name)
        assertEquals("https://c0.jdbstatic.com/covers/wr/WrQ8p.jpg", idx.collectionFolders.last().cover)
    }

    @Test fun catalogFileWithVersionPrefixIsPicked() {
        // 2026-12-14: V3 of the share renamed the file to "V3 - pikpak-catalog-<date>.json".
        val items = MyPikPakParser.parseBrowse(res("browse_filter_folder_v3.json")).items
        val latest = MyPikPakParser.latestCatalog(items)!!
        assertEquals("V3 - pikpak-catalog-2026-12-14.json", latest.name)
        assertEquals("VP8npqdGqWkYl8iPoBZM6bTCo2", latest.id)
        assertTrue(MyPikPakParser.isFilterFolder("1. TamperMonkey Filter V3.1"))
    }

    @Test fun catalogV2KeysMoviesByFileIdAndUsesPlainFolderIds() {
        val idx = PikCatalogIndex(MyPikPakParser.parseCatalog(res("catalog_v2_slice.json")))
        // BEB-076 sits in two folders as two files; it is listed once, as the newest copy.
        assertEquals(5, idx.entries.size)
        val beb = idx.find("BEB-076")!!
        assertEquals("2026-12-08", beb.movie.d)
        assertEquals("https://c0.jdbstatic.com/covers/ne/neBAm.jpg", beb.movie.coverUrl)
        assertEquals("VP8DaM4kcuDJCiTc0bkdVLndo2", idx.pathOf(beb.movie))
        assertEquals("300MIUM-1480", idx.find("MIUM-1480")!!.code)
        assertEquals(1, idx.latest.count { it.code == "BEB-076" })
        // A movie with no cover in the catalog has none rather than an empty string.
        assertNull(idx.find("259LUXU-1904")!!.movie.coverUrl)
        // Folder rows still count every copy, so the Update folder of the older BEB-076 file keeps its cover.
        assertEquals("https://c0.jdbstatic.com/covers/ne/neBAm.jpg", idx.collectionFolders.first { it.folder.name.contains("12-07") }.cover)
        // Plain ids in share URLs pass through to the folder id.
        val url = MyPikPakParser.shareUrl(idx.pathOf(beb.movie), beb.code)
        assertEquals("VP8DaM4kcuDJCiTc0bkdVLndo2", MyPikPakParser.parseShareUrl(url)!!.folderId())
    }

    @Test fun codeWithLetterSuffixFindsItsFile() {
        // Catalog BEB-076, file "BEB-076A【LTX】….mp4" in the folder listing.
        val files = MyPikPakParser.filesForCode(
            listOf(ProxyBrowseItem("VP8D53AtFostK15aQor6OC1Xo2", "BEB-076A【LTX】Arisa Aizawa.mp4", "drive#file", 1)),
            "BEB-076",
        )
        assertEquals(1, files.size)
    }

    @Test fun searchMatchesCodesAliasesAndActresses() {
        val idx = catalog
        assertEquals(listOf("300MIUM-1480"), idx.search("mium-1480").map { it.code })
        assertEquals(listOf("300MIUM-1480"), idx.search("300MIUM-1480").map { it.code })
        assertEquals(listOf("300MIUM-1480"), idx.search("mium 1480").map { it.code })
        assertEquals(listOf("300MIUM-1480"), idx.search(" 300mium  1480 ").map { it.code })
        assertEquals(listOf("107SENN-006"), idx.search("kirishima").map { it.code })
        assertEquals(3, idx.search("GANA").size)
        assertEquals(1, idx.searchFolders("tsuno").size)
        assertTrue(idx.search("  ").isEmpty())
    }

    @Test fun shareUrlsRoundTrip() {
        val url = MyPikPakParser.shareUrl("VP6KMuCRsV8nHIdKmWWo7Rn7o2/VP8XVzR9CjoQoPpJkrto911bo2", "300MIUM-1480")
        assertEquals(
            "https://mypikpak.com/s/VP924CXFzooeEZNezrk_z1Pho2/VP6KMuCRsV8nHIdKmWWo7Rn7o2/VP8XVzR9CjoQoPpJkrto911bo2?code=300MIUM-1480",
            url,
        )
        val ref = MyPikPakParser.parseShareUrl(url)!!
        assertEquals("VP924CXFzooeEZNezrk_z1Pho2", ref.shareId)
        assertEquals("300MIUM-1480", ref.code)
        assertEquals("VP8XVzR9CjoQoPpJkrto911bo2", ref.folderId())
        assertNull(MyPikPakParser.parseShareUrl("https://mypikpak.com/s/VP924CXFzooeEZNezrk_z1Pho2")!!.folderId())
    }

    @Test fun shareLinkOfTheCurrentShareDecodesToItsRootFolder() {
        // The link the share was re-published with on 2026-12-19; the segment is the root folder obfuscated with this share's id.
        val root = MyPikPakParser.parseShareUrl("https://mypikpak.com/s/VP924CXFzooeEZNezrk_z1Pho2/AAH80sVUf9U5DRQUV9yXIkoao2_VP6")!!
        assertEquals("VP924CXFzooeEZNezrk_z1Pho2", MyPikPakParser.SHARE_ID)
        assertEquals("VP6KMuCRsV8nHIdKmWWo7Rn7o2", root.folderId())
    }

    @Test fun urlsStoredFromTheDeadShareStillDecodeToTheSameIds() {
        // The first share (VP7IOyf...) is gone, but the re-share keeps every file/folder id, and the plugin calls the
        // proxy with SHARE_ID whatever id the stored URL carries, so bookmarks keep working.
        val old = MyPikPakParser.parseShareUrl(
            "https://mypikpak.com/s/VP7IOyfgYMS2rEYv-U0YAEWko2/AABCCcdx0ZuRsMFlYCiw7Vxfo2_VP6/AAHfbBOdav6mDLxma_Zw9xj_o2_VP8?code=300MIUM-1480",
        )!!
        assertEquals("VP7IOyfgYMS2rEYv-U0YAEWko2", old.shareId)
        assertEquals("VP8XVzR9CjoQoPpJkrto911bo2", old.folderId())
        assertEquals("VP6KMuCRsV8nHIdKmWWo7Rn7o2", MyPikPakParser.parseShareUrl("https://mypikpak.com/s/VP7IOyfgYMS2rEYv-U0YAEWko2/AABCCcdx0ZuRsMFlYCiw7Vxfo2_VP6")!!.folderId())
    }

    @Test fun filterFolderAtTheShareRootIsFoundAndItsCatalogPicked() {
        // Listing saved 2026-12-19 from the re-shared share: the filter folder is a root folder, not nested in a wrapper.
        val root = listOf(
            ProxyBrowseItem(id = "VP9BBGzw6XkMZ5fngEa4HT7Go2", name = "2. Update 12-19【LTX - 195V】", kind = "drive#folder"),
            ProxyBrowseItem(id = "VP6hPEulWCyqJbicfQFMMQ2vo2", name = "1. TamperMonkey Filter V3.1.1", kind = "drive#folder"),
            ProxyBrowseItem(id = "VP6KMuChsV8nHIdKmWWo7RyYo2", name = "Miu Shiramine【白峰ミウ - LTX - 89V】", kind = "drive#folder"),
        )
        assertEquals(listOf("1. TamperMonkey Filter V3.1.1"), root.filter { it.isFolder && MyPikPakParser.isFilterFolder(it.name) }.map { it.name })
        val catalog = MyPikPakParser.latestCatalog(MyPikPakParser.parseBrowse(res("browse_filter_folder_v311.json")).items)!!
        assertEquals("pikpak-catalog-2026-12-19.json", catalog.name)
        assertEquals("VP9Bqf2GNEyTJRVX-uXcfWAso2", catalog.id)
    }

    @Test fun preferHlsPutsTheOriginalBelowEveryTranscode() {
        val specs = MyPikPakParser.linkSpecs(MyPikPakParser.parsePlay(res("play_json.json")), preferHls = true)
        assertEquals(listOf("720p HLS", "480p HLS", "Original"), specs.map { it.label })
        assertEquals(listOf(720, 480, 360), specs.map { it.rank })
    }

    @Test fun playAnswerBecomesOriginalThenHls() {
        val specs = MyPikPakParser.linkSpecs(MyPikPakParser.parsePlay(res("play_json.json")))
        assertEquals(listOf("Original", "720p HLS", "480p HLS"), specs.map { it.label })
        assertFalse(specs[0].hls)
        assertNull(specs[0].height)
        assertTrue(specs[1].hls)
        assertEquals(720, specs[1].height)
        // Original must outrank every transcode so the player starts on it.
        assertEquals(listOf(1080, 720, 480), specs.map { it.rank })
        val restoring = MyPikPakParser.parsePlay(res("play_restoring.json"))
        assertEquals("restoring", restoring.status)
        assertEquals(3, restoring.retryAfter)
        assertTrue(MyPikPakParser.linkSpecs(restoring).isEmpty())
    }

    @Test fun looseMatchFindsSuffixedAndUnprefixedFiles() {
        // Real misses of the exact match on 2026-12-12: catalog code -> file name in its folder.
        fun item(name: String) = ProxyBrowseItem(id = name, name = name, kind = "drive#file")
        val items = listOf(
            item("KBI-019【Yonekura Honoka-LTX】KANBi Exclusive.mp4"),
            item("IBW-495Z【Ienergy-LTX】.mp4"),
            item("OLM-332E【Rei Akane-LTX】【破解 ED2K】.mp4"),
            item("OLM-3320【LTX】.mp4"),
            item("300MIUM-1480【LTX】.mp4"),
        )
        assertEquals(listOf(items[0]), MyPikPakParser.filesForCode(items, "336KBI-019"))
        assertEquals(listOf(items[1]), MyPikPakParser.filesForCode(items, "IBW-495"))
        assertEquals(listOf(items[2]), MyPikPakParser.filesForCode(items, "OLM-332"))
        assertEquals(listOf(items[4]), MyPikPakParser.filesForCode(items, "MIUM-1480"))
        assertTrue(MyPikPakParser.filesForCode(items, "LUXU-593").isEmpty())
        // An exact hit wins over loose ones.
        assertEquals(listOf(items[3]), MyPikPakParser.filesForCode(items, "OLM-3320"))
    }

    @Test fun naturalOrderSortsNumbersByValue() {
        val sorted = listOf("GANA-2184", "GANA-873", "GANA-10").sortedWith(MyPikPakParser.naturalOrder)
        assertEquals(listOf("GANA-10", "GANA-873", "GANA-2184"), sorted)
    }
}
