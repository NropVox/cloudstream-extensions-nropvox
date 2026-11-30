package com.nropvox

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleCatParserTest {
    @Test
    fun normalizesVideoCodesFromProviderInputs() {
        assertEquals("ssis-001", SubtitleCatParser.query("SSIS-001"))
        assertEquals("230oreco-513", SubtitleCatParser.query("230oreco-513"))
        assertEquals("fc2-ppv-2629619", SubtitleCatParser.query("fc2ppv-2629619"))
        assertEquals("fc2-ppv-2629619", SubtitleCatParser.query("FC2-PPV-2629619"))
        assertEquals(
            "fc2-ppv-2629619",
            SubtitleCatParser.query("https://subtitlecat.com/?query=FC2PPV%202629619&other=1"),
        )
        assertNull(SubtitleCatParser.query("https://subtitlecat.com/?query=unknown"))
    }

    @Test
    fun matchesTheFullCodeInSubtitleFilenames() {
        val document = Jsoup.parse(
            """
            <table class="sub-table"><tr><td>
                <a href="subs/1617/FC2-PPV-26296190.html">Different number</a>
                <a href="subs/1617/FC2-PPV-2629619%20FC2-PPV.ja.whisperjav.html">Match</a>
                <a href="/subs/1617/FC2-PPV-2629619%20FC2-PPV.ja.whisperjav.html">Duplicate</a>
                <a href="subs/1610/FC2PPV_2629619.html">Alternate spelling</a>
            </td></tr></table>
            """.trimIndent(),
            "https://subtitlecat.com/index.php?search=fc2-ppv-2629619",
        )
        assertEquals(
            listOf(
                "https://subtitlecat.com/subs/1617/FC2-PPV-2629619%20FC2-PPV.ja.whisperjav.html",
                "https://subtitlecat.com/subs/1610/FC2PPV_2629619.html",
            ),
            SubtitleCatParser.resultPages(document, "fc2-ppv-2629619"),
        )
    }

    @Test
    fun resolvesEnglishDownloadsWithSpacesAndExistingUrlEncoding() {
        val document = Jsoup.parse(
            """<a id="download_en" href="FC2-PPV-2629619 字幕 %28English%29-en.srt">Download</a>""",
            "https://subtitlecat.com/subs/1617/FC2-PPV-2629619.html",
        )
        assertEquals(
            "https://subtitlecat.com/subs/1617/FC2-PPV-2629619%20%E5%AD%97%E5%B9%95%20%28English%29-en.srt",
            SubtitleCatParser.englishDownload(document),
        )
        document.getElementById("download_en")!!.attr("href", "#")
        assertNull(SubtitleCatParser.englishDownload(document))
        document.getElementById("download_en")!!.remove()
        assertNull(SubtitleCatParser.englishDownload(document))
    }
}
