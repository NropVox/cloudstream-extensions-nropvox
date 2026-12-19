package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Samples saved 2026-12-19 from the share VP8AIzvhVRmeWTumcg_T8JFQo2 ("JAV-LTX合集") via mypikpak-proxy, and its JAV-LTX-汇总.xlsx. */
class MyPikPakLtxParserTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private fun bytes(name: String) = javaClass.classLoader!!.getResource(name)!!.readBytes()

    private val root by lazy { MyPikPakParser.parseBrowse(res("browse_root_slice.json")) }
    private val folders by lazy { root.items.map { MyPikPakLtxParser.parseFolder(it.id, it.name) } }
    private fun folder(key: String) = folders.first { it.key == key }

    @Test fun theLinkSegmentIsTheWrapperFolder() {
        // https://mypikpak.com/s/VP8AIzvhVRmeWTumcg_T8JFQo2/AAAAIGdOLsCDt8c5q3wmDJC0o2_VP8 is the "JAV-LTX合集" folder.
        val id = MyPikPakParser.decodeSegment("AAAAIGdOLsCDt8c5q3wmDJC0o2_VP8", MyPikPakLtxParser.SHARE_ID)
        assertEquals("VP8AA1yve9kd7vyf2XP1_AHko2", id)
        assertEquals("AAAAIGdOLsCDt8c5q3wmDJC0o2_VP8", MyPikPakParser.encodeSegment(id, MyPikPakLtxParser.SHARE_ID))
    }

    @Test fun shareUrlsRoundTripThroughTheLtxShare() {
        val url = MyPikPakParser.shareUrl(
            MyPikPakParser.encodeSegment("VP89p-GHRBNTsgNibL7zpVQ3o2", MyPikPakLtxParser.SHARE_ID), shareId = MyPikPakLtxParser.SHARE_ID,
        )
        assertTrue(url, url.startsWith("https://mypikpak.com/s/VP8AIzvhVRmeWTumcg_T8JFQo2/"))
        val ref = MyPikPakParser.parseShareUrl(url)!!
        assertEquals(MyPikPakLtxParser.SHARE_ID, ref.shareId)
        assertEquals("VP89p-GHRBNTsgNibL7zpVQ3o2", ref.folderId())
        // A plain id (what the app makes of a bare slug) passes through.
        assertEquals("VP89p-GHRBNTsgNibL7zpVQ3o2", MyPikPakParser.parseShareUrl("https://mypikpak.com/s/VP8AIzvhVRmeWTumcg_T8JFQo2/VP89p-GHRBNTsgNibL7zpVQ3o2")!!.folderId())
    }

    // ---- folders ----

    @Test fun actressFolderNamesSplitIntoNameJapaneseNameAndCount() {
        val sora = folder("S-34")
        assertEquals("Sora Aoi", sora.name)
        assertEquals("蒼井そら", sora.jp)
        assertEquals(16, sora.videos)
        assertEquals("S-34 Sora Aoi【蒼井そら - LTX - 16V】", sora.raw)
        assertEquals(87, folder("Y-08").videos)
        assertEquals("三上悠亞", folder("Y-08").jp)
    }

    @Test fun foldersWithoutAJapaneseNameOrWithAnOddShapeStillParse() {
        val unpai = folder("U-06")
        assertEquals("Unpai", unpai.name)
        assertNull(unpai.jp)
        assertEquals(14, unpai.videos)
        val collection = folder("C-02")
        assertEquals("Colap-Big Orgy", collection.name)
        assertNull(collection.jp)
        assertEquals(45, collection.videos)
        // `【三佳詩-LTX】` carries no count.
        val uta = folder("U-07")
        assertEquals("Uta Miyoshi", uta.name)
        assertEquals("三佳詩", uta.jp)
        assertNull(uta.videos)
        // No 【】 tag at all: the whole name after the key.
        assertEquals("Luxury TV (ラグジュTV)", folder("L-02").name)
        assertNull(folder("L-02").videos)
        assertEquals("Haruka Kasumi 香澄はるか - LIMITED EDITION", folder("H-07").name)
        assertEquals("First Gravure - Haruka Kasumi 香澄はるか", folder("F-01").name)
        assertEquals(16, folders.size)
        assertTrue(folders.all { it.key != null })
    }

    @Test fun aNameWithoutAKeyIsKeptWhole() {
        val f = MyPikPakLtxParser.parseFolder("x", "Some Folder【LTX - 3V】")
        assertNull(f.key)
        assertEquals("Some Folder", f.name)
        assertEquals(3, f.videos)
    }

    @Test fun foldersKeepTheSharesLetterNumberOrder() {
        val ordered = folders.sortedWith(MyPikPakLtxParser.folderOrder).map { it.key }
        assertEquals(listOf("A-34", "A-35", "C-02", "F-01", "H-07", "K-26", "L-02", "M-29", "M-34", "M-49", "R-05", "S-34", "S-44", "U-06", "U-07", "Y-08"), ordered)
        val keyless = MyPikPakLtxParser.parseFolder("k", "Zzz")
        assertEquals("Zzz", (folders + keyless).sortedWith(MyPikPakLtxParser.folderOrder).last().name)
    }

    @Test fun folderSearchMatchesLatinAndJapaneseNamesInAnyWordOrder() {
        fun hits(q: String) = MyPikPakLtxParser.searchFolders(folders, q).mapNotNull { it.key }
        assertEquals(listOf("S-34"), hits("sora aoi"))
        assertEquals(listOf("S-34"), hits("aoi sora"))
        assertEquals(listOf("S-34"), hits("蒼井"))
        assertEquals(listOf("Y-08"), hits("mikami"))
        assertEquals(listOf("H-07", "F-01"), hits("haruka kasumi"))
        assertTrue(hits("nobody here").isEmpty())
        assertTrue(hits("   ").isEmpty())
    }

    // ---- videos ----

    @Test fun everyVideoOfAnActressFolderIsListedAndThePortraitIsNot() {
        val items = MyPikPakParser.parseBrowse(res("browse_actress_folder.json")).items
        assertEquals(18, items.size)
        assertTrue(items.any { it.name.endsWith(".jpg") })
        val videos = MyPikPakLtxParser.videosOf(items)
        assertEquals(17, videos.size)
        assertTrue(videos.none { it.name.endsWith(".jpg") })
        assertTrue(videos.all { MyPikPakParser.extractCode(it.name) != null })
    }

    @Test fun videosAreOrderedByCodeNaturally() {
        val items = MyPikPakParser.parseBrowse(res("browse_actress_folder.json")).items
        val codes = MyPikPakLtxParser.videosOf(items).map { MyPikPakParser.extractCode(it.name)!! }
        assertEquals(codes.sortedWith(MyPikPakParser.naturalOrder), codes)
        assertEquals("ONED-293", codes.first())
        assertEquals("SOE-616", codes.last())
        assertTrue(codes.indexOf("ONED-927") > codes.indexOf("ONED-730"))
    }

    @Test fun videosWithoutAnExtensionAreKept() {
        val items = MyPikPakParser.parseBrowse(res("browse_collection_folder.json")).items
        assertEquals(45, items.size)
        val bare = items.first { it.name.startsWith("IPZZ-081") }
        assertFalse(MyPikPakParser.isVideo(bare.name))
        assertTrue(MyPikPakLtxParser.isVideoItem(bare))
        assertTrue(MyPikPakLtxParser.isVideoItem(items.first { it.name.startsWith("SDDE-607") }))
        val videos = MyPikPakLtxParser.videosOf(items)
        assertEquals(45, videos.size)
        assertEquals("SDDE-607 Kanna Misaki, Renon Kanae, Shizuka Sugisaki, Reira Hazuki", MyPikPakParser.cleanTitle(items.first { it.name.startsWith("SDDE-607") }.name))
    }

    @Test fun aBigFileWithNoDurationOrExtensionStillCountsButAnImageOrDocumentDoesNot() {
        fun item(name: String, size: Long, duration: Double? = null) = ProxyBrowseItem("i", name, "drive#file", size, duration)
        assertTrue(MyPikPakLtxParser.isVideoItem(item("ABC-123【LTX】Title", 9_000_000_000)))
        assertTrue(MyPikPakLtxParser.isVideoItem(item("ABC-123【LTX】Title", 10_000, 7200.0)))
        assertFalse(MyPikPakLtxParser.isVideoItem(item("ABC-123 cover", 300_000)))
        assertFalse(MyPikPakLtxParser.isVideoItem(item("Sora Aoi (蒼井そら).jpg", 1_206_751)))
        assertFalse(MyPikPakLtxParser.isVideoItem(item("JAV-LTX-汇总.xlsx", 1_132_185)))
        assertFalse(MyPikPakLtxParser.isVideoItem(item("huge.jpg", 900_000_000)))
        assertFalse(MyPikPakLtxParser.isVideoItem(ProxyBrowseItem("f", "Folder", "drive#folder", 0, null)))
    }

    @Test fun theSameVideoTwiceIsListedOnce() {
        val items = MyPikPakParser.parseBrowse(res("browse_dupes_folder.json")).items
        assertEquals(16, items.size)
        assertEquals(2, items.count { it.name.startsWith("MIDA-042") })
        val videos = MyPikPakLtxParser.videosOf(items)
        assertEquals(15, videos.size)
        val kept = videos.single { it.name.startsWith("MIDA-042") }
        assertTrue(kept.name, MyPikPakParser.isVideo(kept.name))
        // Same code at different sizes is a different file (a 60FPS or CD2 copy), so it is kept.
        val a = ProxyBrowseItem("a", "ABC-123【LTX】x.mp4", "drive#file", 5_000_000_000, 5000.0)
        val b = ProxyBrowseItem("b", "ABC-123【LTX_60FPS】x.mp4", "drive#file", 9_000_000_000, 5000.0)
        assertEquals(2, MyPikPakLtxParser.videosOf(listOf(a, b)).size)
    }

    @Test fun aCodeRepeatedAfterTheTagIsShownOnce() {
        assertEquals("MIRD-131 女教師大乱交4時間SPECIAL 椎名ゆな 波多野結衣 稲川なつめ 工藤美紗",
            MyPikPakLtxParser.episodeTitle("MIRD-131【MOODYZ-LTX】MIRD-131 女教師大乱交4時間SPECIAL 椎名ゆな 波多野結衣 稲川なつめ 工藤美紗.mp4"))
        assertEquals("PFES-081 被美脚姐姐们的紧身裤夹击不能动弹射精的我",
            MyPikPakLtxParser.episodeTitle("PFES-081【Idea Pocket-LTX】PFES-081 被美脚姐姐们的紧身裤夹击不能动弹射精的我.mp4"))
        // A longer code that merely starts with the same letters is not a repeat.
        assertEquals("ABC-12 ABC-123 x", MyPikPakLtxParser.episodeTitle("ABC-12【LTX】ABC-123 x.mp4"))
        // No repeat, no code: unchanged from cleanTitle.
        assertEquals("SSIS-144 Gorgeous", MyPikPakLtxParser.episodeTitle("SSIS-144【Yua Mikami-S1 NO.1 STYLE-LTX】Gorgeous.mp4"))
        assertEquals("Unpai", MyPikPakLtxParser.episodeTitle("Unpai.mp4"))
    }

    @Test fun studioComesFromTheTagWhenItIsNotJustTheActress() {
        assertEquals("S1 NO.1 STYLE", MyPikPakLtxParser.studioOf("ONED-927【Sora Aoi-S1 NO.1 STYLE-LTX】Barely.mp4", "Sora Aoi"))
        assertEquals("MOODYZ", MyPikPakLtxParser.studioOf("MIDA-829【Unpai-MOODYZ-LTX】Jerk Off.mp4", "Unpai"))
        assertEquals("MOODYZ", MyPikPakLtxParser.studioOf("MIDA-042【MOODYZ-LTX】Unpai", "Unpai"))
        assertEquals("Idea Pocket", MyPikPakLtxParser.studioOf("IPZZ-081【Idea Pocket-LTX】Karen Kaede", "Colap-Big Orgy"))
        // Her own name, in either order, is not a studio.
        assertNull(MyPikPakLtxParser.studioOf("TEK-067【Mikami Yua-LTX】Princess Peach", "Yua Mikami"))
        assertNull(MyPikPakLtxParser.studioOf("SGKI-122【LTX】【破解 ED2K】 釈アリス", "Alice"))
        assertNull(MyPikPakLtxParser.studioOf("no tag at all.mp4", "Alice"))
    }

    // ---- the xlsx index ----

    private val index by lazy { MyPikPakLtxParser.parseIndexXlsx(bytes("index_slice.xlsx")) }

    @Test fun theIndexHoldsTheVideoNamesOfEveryActressSheetAndSkipsTheOverviewSheets() {
        assertEquals(setOf("A-01", "S-34", "U-06", "C-02"), index.videosByKey.keys)
        assertEquals(4, index.videosByKey.getValue("A-01").size)
        val sora = index.videosByKey.getValue("S-34")
        assertTrue(sora.isNotEmpty())
        assertTrue(sora.all { MyPikPakParser.extractCode(it) != null })
        assertFalse(sora.any { it == "视频名称" })
        assertTrue(index.videoCount > 20)
    }

    @Test fun xmlEntitiesInVideoNamesAreDecoded() {
        val all = index.videosByKey.values.flatten()
        assertTrue(all.none { it.contains("&amp;") || it.contains("&#") || it.contains("&lt;") })
    }

    @Test fun aCodeFindsItsFolderHoweverItIsTyped() {
        val code = MyPikPakParser.extractCode(index.videosByKey.getValue("S-34").first())!!
        val typed = listOf(code, code.lowercase(), code.replace("-", ""), code.replace("-", " "))
        for (q in typed) assertEquals(q, listOf("S-34"), index.keysFor(q))
        assertTrue(index.keysFor("ZZZZ-999").isEmpty())
        assertTrue(index.keysFor("a").isEmpty())
    }

    @Test fun aCodeShapedQueryIsNormalised() {
        assertEquals("SSNI-388", MyPikPakLtxParser.codeQuery("ssni388"))
        assertEquals("SSNI-388", MyPikPakLtxParser.codeQuery("SSNI 388"))
        assertEquals("SSNI-388", MyPikPakLtxParser.codeQuery(" ssni-388 "))
        assertEquals("MIUM-761", MyPikPakLtxParser.codeQuery("300mium-761"))
        assertNull(MyPikPakLtxParser.codeQuery("sora aoi"))
        assertNull(MyPikPakLtxParser.codeQuery("12345"))
    }

    @Test fun aTitleWordIsSearchedWhenTheQueryIsNotACode() {
        val name = index.videosByKey.getValue("S-34").first { it.contains("Mosaic", ignoreCase = true) }
        assertNotNull(name)
        val keys = index.keysFor("risky mosaic")
        assertTrue(keys.toString(), "S-34" in keys)
    }
}
