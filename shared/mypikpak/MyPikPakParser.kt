package com.nropvox

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import java.util.Base64

/** Pure logic of the MyPikPak provider: PikPak path ids, file codes, the share catalog and proxy answers. */
object MyPikPakParser {
    /**
     * The current share. The first one (VP7IOyfgYMS2rEYv-U0YAEWko2) was taken down by PikPak on 2026-12-19
     * (SENSITIVE_RESOURCE); this is the re-share of the same tree, so file and folder ids are unchanged and URLs
     * stored from the old share still resolve (the proxy is always called with this id, whatever id a URL carries).
     */
    const val SHARE_ID = "VP924CXFzooeEZNezrk_z1Pho2"
    const val SHARE_HOST = "https://mypikpak.com"

    val mapper = jacksonObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    // ---- PikPak share path segments (port of the share bundle's id obfuscation, mypikpak-recon scripts/path_id.py) ----

    private fun b64(s: String): ByteArray = Base64.getUrlDecoder().decode(s)
    private fun unb64(b: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

    private fun xor(a: String, b: String): String {
        val x = b64(a)
        val y = b64(b)
        require(x.size == y.size) { "xor length mismatch" }
        return unb64(ByteArray(x.size) { (x[it].toInt() xor y[it].toInt()).toByte() })
    }

    /** `https://mypikpak.com/s/<share>/<segment>` segment to the plain id the API takes; a plain id passes through. */
    fun decodeSegment(segment: String, shareId: String = SHARE_ID): String {
        if (segment.isEmpty() || segment.length == shareId.length) return segment
        return xor(segment.dropLast(6), shareId.dropLast(2)) + segment.substring(segment.length - 6, segment.length - 4)
    }

    fun encodeSegment(fileId: String, shareId: String = SHARE_ID): String {
        if (fileId.isEmpty() || fileId.length != shareId.length) return fileId
        return xor(fileId.dropLast(2), shareId.dropLast(2)) + fileId.takeLast(2) + "_" + fileId.take(3)
    }

    /** Plain id of the last folder of a catalog path (`<root seg>/<folder seg>`). */
    fun folderIdFromPath(path: String, shareId: String = SHARE_ID): String =
        decodeSegment(path.split('/').last { it.isNotBlank() }, shareId)

    // ---- Codes in file names (rules of the 98tangPikpak Filter userscript v2.3) ----

    /** Series prefixes the catalog treats as one: `300MIUM-1480` and `MIUM-1480` are the same title. */
    val CODE_ALIASES = mapOf(
        "259LUXU" to "LUXU", "300MIUM" to "MIUM", "336TNB" to "TNB", "107SENN" to "SENN", "116SHH" to "SHH",
        "200GANA" to "GANA", "300MAAN" to "MAAN", "300NTK" to "NTK", "390JAC" to "JAC", "SCUTE" to "CUTE",
        "390JNT" to "JNT", "428SUKE" to "SUKE", "499NDH" to "NDH", "536VOLA" to "VOLA", "292MY" to "MY",
        "550ENE" to "ENE", "406FTHT" to "FTHT",
    )

    private val CODE_RE = Regex("""(?:^|[^A-Z0-9])([A-Z0-9]+-[0-9]+[A-Z0-9]*)(?![A-Z0-9])""")
    private val VIDEO_EXT_RE = Regex("""\.(?:mp4|mkv|avi|wmv|mov|m4v|ts|webm|flv|mpg|mpeg)\s*$""", RegexOption.IGNORE_CASE)
    private val EXT_RE = Regex("""\.[A-Za-z0-9]{2,5}$""")
    /** A `【…】` tag, or an unclosed one running to the end (`STARS-359【LTX_LTX_60FPS.VFI_98T.mp4`). */
    private val TAG_RE = Regex("【[^】]*(?:】|$)")
    private val SPACES_RE = Regex("""\s+""")

    fun isVideo(name: String) = VIDEO_EXT_RE.containsMatchIn(name)

    /** First code in a file name (`STARS-359【LTX_LTX_60FPS…` → `STARS-359`), uppercase, or null. */
    fun extractCode(name: String): String? = CODE_RE.find(name.uppercase())?.groupValues?.get(1)

    fun canonCode(code: String): String {
        val c = code.trim().uppercase()
        val dash = c.indexOf('-')
        if (dash < 0) return c
        val prefix = c.substring(0, dash)
        return (CODE_ALIASES[prefix] ?: prefix) + c.substring(dash)
    }

    private val LOOSE_RE = Regex("""^\d*([A-Z]+)-0*(\d+)""")

    /**
     * Fallback key when [canonCode] finds nothing: label digits before the prefix and letters after the number dropped,
     * so the catalog's `336KBI-019` finds `KBI-019` and `IBW-495` finds the file `IBW-495Z`.
     */
    fun looseCode(code: String): String {
        val m = LOOSE_RE.find(canonCode(code)) ?: return canonCode(code)
        return m.groupValues[1] + "-" + m.groupValues[2]
    }

    /** Files of [items] holding [code]: exact canonical matches, else the [looseCode] ones. */
    fun filesForCode(items: List<ProxyBrowseItem>, code: String): List<ProxyBrowseItem> {
        val videos = items.filter { !it.isFolder && isVideo(it.name) }.mapNotNull { f -> extractCode(f.name)?.let { f to it } }
        val canon = canonCode(code)
        val exact = videos.filter { canonCode(it.second) == canon }
        if (exact.isNotEmpty()) return exact.map { it.first }
        val loose = looseCode(code)
        return videos.filter { looseCode(it.second) == loose }.map { it.first }
    }

    /** Display title of a file: no extension, no `【…】` tags, the code first. */
    fun cleanTitle(fileName: String): String {
        val base = fileName.replace(EXT_RE, "")
        val code = extractCode(base)
        var rest = TAG_RE.replace(base, " ")
        if (code != null) {
            val at = rest.uppercase().indexOf(code)
            if (at >= 0) rest = rest.removeRange(at, at + code.length)
        }
        rest = SPACES_RE.replace(rest, " ").trim().trim('-', '_', '.', ' ')
        return listOfNotNull(code, rest.ifBlank { null }).joinToString(" ").ifBlank { base }
    }

    private val VARIANT_RE = Regex("""60FPS|(?<![A-Z])CD ?\d(?!\d)""")

    /** Short tag telling apart two files of one code in link names, e.g. `60FPS` or `CD2`. */
    fun variantLabel(fileName: String): String? = VARIANT_RE.find(fileName.uppercase())?.value?.replace(" ", "")

    // ---- The catalog file inside the share ----

    private val CATALOG_RE = Regex("""pikpak-catalog-(\d{4}-\d{2}-\d{2})\.json$""", RegexOption.IGNORE_CASE)

    fun isFilterFolder(name: String) = name.contains("TamperMonkey", ignoreCase = true) || name.contains("Filter", ignoreCase = true)

    /** The newest `[V3 - ]pikpak-catalog-YYYY-MM-DD.json` of a folder listing; the file name may carry a prefix. */
    fun latestCatalog(items: List<ProxyBrowseItem>): ProxyBrowseItem? =
        items.filter { !it.isFolder }
            .mapNotNull { item -> CATALOG_RE.find(item.name.trim())?.let { it.groupValues[1] to item } }
            .maxByOrNull { it.first }?.second

    fun parseCatalog(json: String): PikCatalog = mapper.readValue(json)

    fun parseBrowse(json: String): ProxyBrowsePage = mapper.readValue(json)

    fun parsePlay(json: String): ProxyPlay = mapper.readValue(json)

    // ---- URLs stored in Cloudstream (real share URLs, so they open in a browser too) ----

    /** `https://mypikpak.com/s/<share>/<path>[?code=…]`; a movie carries its code, a folder doesn't. */
    fun shareUrl(path: String, code: String? = null, shareId: String = SHARE_ID): String {
        val base = "$SHARE_HOST/s/$shareId/" + path.trim('/')
        return if (code == null) base else "$base?code=$code"
    }

    data class ShareRef(val shareId: String, val segments: List<String>, val code: String?) {
        /** Plain id of the folder the URL points at, or null for the share root. */
        fun folderId(): String? = segments.lastOrNull()?.let { decodeSegment(it, shareId) }
    }

    fun parseShareUrl(url: String): ShareRef? {
        val m = Regex("""/s/([A-Za-z0-9_-]{8,64})((?:/[A-Za-z0-9_-]+)*)/?(?:\?(.*))?$""").find(url) ?: return null
        val code = m.groupValues[3].split('&').firstOrNull { it.startsWith("code=") }?.removePrefix("code=")
            ?.let { java.net.URLDecoder.decode(it, "UTF-8") }?.ifBlank { null }
        return ShareRef(m.groupValues[1], m.groupValues[2].split('/').filter { it.isNotBlank() }, code)
    }

    // ---- Links from a proxy /play answer ----

    /** [rank] is the Cloudstream quality the link is sorted by; [height] the real one when known. */
    data class LinkSpec(val label: String, val url: String, val hls: Boolean, val height: Int?, val rank: Int = height ?: 0)

    private val TIERS = listOf(360, 480, 720, 1080, 1440, 2160)

    /**
     * Original first (progressive, source codec, usually h264), then the HLS transcodes (HEVC) from the highest.
     * The original's height isn't in the answer, so it ranks one tier above the best transcode to be picked first.
     * With [preferHls] the transcodes come first and the original ranks one tier below the lowest of them.
     */
    fun linkSpecs(play: ProxyPlay, preferHls: Boolean = false): List<LinkSpec> = rawSpecs(play).let { specs ->
        val heights = specs.mapNotNull { it.height }
        val below = preferHls && specs.any { it.hls }
        val originalRank = if (below) {
            val worst = heights.minOrNull() ?: 480
            TIERS.lastOrNull { it < worst } ?: (worst - 1)
        } else {
            val best = heights.maxOrNull() ?: 720
            // Strictly above every transcode, even when the best one is already the top tier.
            TIERS.firstOrNull { it > best } ?: (best + 1)
        }
        val ranked = specs.map { if (it.height == null) it.copy(rank = originalRank) else it }
        if (below) ranked.sortedBy { !it.hls } else ranked
    }

    private fun rawSpecs(play: ProxyPlay): List<LinkSpec> {
        val out = play.streams.filter { it.url.startsWith("http") }.map { s ->
            val h = s.quality.toIntOrNull()
            val hls = s.type.equals("hls", ignoreCase = true)
            val label = when {
                s.quality.equals("original", ignoreCase = true) -> "Original"
                h != null -> "${h}p" + if (hls) " HLS" else ""
                else -> s.quality
            }
            LinkSpec(label, s.url, hls, h)
        }
        return out.sortedWith(compareBy<LinkSpec> { it.height != null }.thenByDescending { it.height ?: 0 })
    }

    // ---- Natural order of codes (the userscript's localeCompare(..., {numeric: true})) ----

    private val CHUNK_RE = Regex("""\d+|\D+""")

    val naturalOrder: Comparator<String> = Comparator { a, b ->
        val x = CHUNK_RE.findAll(a).map { it.value }.toList()
        val y = CHUNK_RE.findAll(b).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i]
            val q = y[i]
            val c = if (p[0].isDigit() && q[0].isDigit()) {
                p.trimStart('0').length.compareTo(q.trimStart('0').length).takeIf { it != 0 }
                    ?: p.trimStart('0').compareTo(q.trimStart('0'))
            } else p.compareTo(q, ignoreCase = true)
            if (c != 0) return@Comparator c
        }
        x.size.compareTo(y.size)
    }
}

/** The catalog with the lookups and orders the provider needs, built once per catalog download. */
class PikCatalogIndex(val catalog: PikCatalog) {
    data class Entry(val code: String, val movie: PikMovie)

    data class FolderEntry(val index: Int, val folder: PikFolder, val latest: String?, val cover: String?)

    /** Every catalog movie. Version 2 lists a code once per file, so a code in two folders appears twice here. */
    private val allEntries: List<Entry> = catalog.movies.map { (key, movie) -> Entry(movie.id?.ifBlank { null } ?: key, movie) }

    /** One entry per code (the most recently added copy), for rows, search and lookups. */
    val entries: List<Entry> = allEntries.groupBy { it.code }.values.map { copies -> copies.maxByOrNull { it.movie.d.orEmpty() }!! }

    private val byCanon: Map<String, Entry> = entries.associateBy { MyPikPakParser.canonCode(it.code) }

    private val newestFirst: Comparator<Entry> =
        compareByDescending<Entry> { it.movie.d.orEmpty() }.then { a, b -> MyPikPakParser.naturalOrder.compare(a.code, b.code) }

    val latest: List<Entry> by lazy { entries.sortedWith(newestFirst) }

    val flaggedNew: List<Entry> by lazy { latest.filter { it.movie.n == 1 } }

    /** Rated titles with enough votes to mean something, best first. */
    val topRated: List<Entry> by lazy {
        entries.filter { (it.movie.r ?: 0.0) > 0 && (it.movie.v ?: 0) >= MIN_VOTES }
            .sortedWith(compareByDescending<Entry> { it.movie.r }.thenByDescending { it.movie.v })
    }

    private val studioByPrefix: Map<String, PikStudio> = buildMap {
        for (s in catalog.studios.values) for (p in s.prefixes) put(MyPikPakParser.canonCode("$p-1").substringBefore('-'), s)
    }

    private val byLoose: Map<String, Entry> by lazy { entries.associateBy { MyPikPakParser.looseCode(it.code) } }

    fun find(code: String): Entry? = byCanon[MyPikPakParser.canonCode(code)] ?: byLoose[MyPikPakParser.looseCode(code)]

    fun studioOf(code: String): PikStudio? = studioByPrefix[MyPikPakParser.canonCode(code).substringBefore('-')]

    fun actressesOf(movie: PikMovie): List<PikActress> = movie.a.mapNotNull { catalog.actresses[it.toString()] }

    /** Catalog path of the folder holding a movie; the top folder when the catalog has none. */
    fun pathOf(movie: PikMovie): String =
        movie.f?.let { catalog.folders[it.toString()]?.path } ?: catalog.rootFolder

    private val moviesByFolder: Map<Int, List<Entry>> by lazy {
        allEntries.sortedWith(newestFirst).filter { it.movie.f != null }.groupBy { it.movie.f!! }
    }

    private val folderEntries: List<FolderEntry> by lazy {
        catalog.folders.mapNotNull { (key, folder) ->
            val idx = key.toIntOrNull() ?: return@mapNotNull null
            val movies = moviesByFolder[idx].orEmpty()
            val avatar = folder.a?.let { catalog.actresses[it.toString()]?.i }?.takeIf { it.startsWith("https://") }
            FolderEntry(idx, folder, movies.firstOrNull()?.movie?.d, avatar ?: movies.firstOrNull { !it.movie.coverUrl.isNullOrBlank() }?.movie?.coverUrl)
        }
    }

    /** Folders of one actress, by name. */
    val actressFolders: List<FolderEntry> by lazy {
        folderEntries.filter { it.folder.a != null }.sortedBy { it.folder.name.lowercase() }
    }

    /** Daily update and other collection folders, the most recently filled first. */
    val collectionFolders: List<FolderEntry> by lazy {
        folderEntries.filter { it.folder.a == null }
            .sortedWith(compareByDescending<FolderEntry> { it.latest.orEmpty() }.thenByDescending { it.folder.name })
    }

    /** The userscript's search: code (aliases folded, `ssis 404` is `ssis-404`), actress latin or Japanese name, studio name. Newest first. */
    fun search(query: String): List<Entry> {
        val q = query.trim().uppercase()
        if (q.isEmpty()) return emptyList()
        val qCanon = MyPikPakParser.canonCode(q.replace(SPACED_CODE_RE, "$1-$2"))
        return latest.filter { e ->
            MyPikPakParser.canonCode(e.code).contains(qCanon) ||
                actressesOf(e.movie).any { it.name.uppercase().contains(q) || it.jp.orEmpty().uppercase().contains(q) } ||
                studioOf(e.code)?.name?.uppercase()?.contains(q) == true
        }
    }

    fun searchFolders(query: String): List<FolderEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return (actressFolders + collectionFolders).filter { it.folder.name.lowercase().contains(q) }
    }

    companion object {
        const val MIN_VOTES = 50

        /** A whole query that is a code typed with a space: a prefix with a letter in it, then the number. */
        private val SPACED_CODE_RE = Regex("""^([A-Z0-9]*[A-Z][A-Z0-9]*)\s+(\d+[A-Z]*)$""")
    }
}
