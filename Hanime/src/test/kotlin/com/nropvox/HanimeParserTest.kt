package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Both link shapes returned by get_download_links on 2026-12-24. */
class HanimeParserTest {
    @Test fun uploadsUseTheFileApi() {
        assertEquals("https://pixeldrain.com/api/file/iYpXJaMg", HanimeParser.pixeldrainFile("https://pixeldrain.com/u/iYpXJaMg"))
        assertEquals("https://pixeldrain.com/api/file/iYpXJaMg", HanimeParser.pixeldrainFile("https://pixeldrain.com/u/iYpXJaMg?embed"))
    }

    @Test fun sharesUseTheFilesystemApi() {
        assertEquals("https://pixeldrain.com/api/filesystem/whpZ1mcG", HanimeParser.pixeldrainFile("https://pixeldrain.com/d/whpZ1mcG"))
    }

    @Test fun otherPagesAreIgnored() {
        assertNull(HanimeParser.pixeldrainFile("https://pixeldrain.com/l/abc"))
        assertNull(HanimeParser.pixeldrainFile("https://pixeldrain.com/u/"))
        assertNull(HanimeParser.pixeldrainFile(""))
    }
}
