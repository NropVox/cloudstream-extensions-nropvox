package com.nropvox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MissAVPlayerParserTest {
    @Test fun usesTheActualPlaylistAndPreservesItsQuery() {
        assertEquals(
            "https://media.example/abc/playlist.m3u8?token=123&expires=456",
            MissAVPlayerParser.playlist(listOf("unrelated", "source='https:\\/\\/media.example\\/abc\\/playlist.m3u8?token=123&expires=456'"))
        )
    }

    @Test fun supportsLegacyPlayerIds() {
        val id = "01234567-89ab-cdef-0123-456789abcdef"
        assertEquals("https://surrit.com/$id/playlist.m3u8", MissAVPlayerParser.playlist(listOf("https://surrit.com/$id/")))
        assertNull(MissAVPlayerParser.playlist(listOf("no player")))
    }
}
