package com.nropvox

internal object MissAVPlayerParser {
    private val playlist = Regex("https?://[^\\s'\"<>\\\\]+\\.m3u8(?:\\?[^\\s'\"<>\\\\]*)?", RegexOption.IGNORE_CASE)
    private val legacyId = Regex("/([a-f0-9-]{36})/", RegexOption.IGNORE_CASE)

    fun playlist(scripts: List<String>): String? {
        val normalized = scripts.map { it.replace("\\/", "/") }
        return normalized.firstNotNullOfOrNull { playlist.find(it)?.value }
            ?: normalized.firstNotNullOfOrNull { legacyId.find(it)?.groupValues?.get(1) }
                ?.let { "https://surrit.com/$it/playlist.m3u8" }
    }
}
