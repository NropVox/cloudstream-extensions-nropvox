package com.nropvox

/** Pure helpers, kept apart from [Hanime] so they can be unit tested without the app. */
object HanimeParser {
    private val pixeldrainPage = Regex("""^(https?://[^/]+)/(u|d)/([^/?#]+)""")

    /**
     * The file behind a Pixeldrain page. `/u/<id>` pages are single uploads served by `/api/file/`;
     * `/d/<id>` pages are filesystem shares, which 404 there and are served by `/api/filesystem/`.
     */
    fun pixeldrainFile(url: String): String? {
        val (host, kind, id) = pixeldrainPage.find(url.trim())?.destructured ?: return null
        return "$host/api/${if (kind == "u") "file" else "filesystem"}/$id"
    }
}
