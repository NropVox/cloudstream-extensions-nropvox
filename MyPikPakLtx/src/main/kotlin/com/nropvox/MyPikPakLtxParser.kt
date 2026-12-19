package com.nropvox

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * Pure logic of the MyPikPak LTX provider: the "JAV-LTX合集" share, a plain tree of ~300 actress folders with no catalog
 * JSON. Folder names, video file names and the share's own `JAV-LTX-汇总.xlsx` index are all it has to go on; the file
 * and URL helpers shared with the MyPikPak provider (codes, titles, share URLs) stay in [MyPikPakParser].
 */
object MyPikPakLtxParser {
    const val SHARE_ID = "VP8AIzvhVRmeWTumcg_T8JFQo2"

    /** A folder with at least this many sub-folders is the actress list (the share has ~300, its wrappers 1 or 2). */
    const val MIN_CATALOG_FOLDERS = 20

    // ---- Folders ----

    /**
     * One actress or collection folder, from names like `Y-08 Yui Hatano【波多野結衣 - LTX - 21V】`.
     * [key] (`Y-08`) is the share's own letter-number index: it survives the video count changing in the name, so it is
     * what ties a live folder to its sheet in the xlsx index.
     */
    data class LtxFolder(val id: String, val key: String?, val name: String, val jp: String?, val videos: Int?, val raw: String) {
        /** Lowercase text a search matches against. */
        val haystack: String = listOfNotNull(name, jp, raw).joinToString(" ").lowercase()
    }

    private val KEY_RE = Regex("""^([A-Za-z])-(\d+)\b""")
    private val TAG_RE = Regex("【([^】]*)】?")
    private val COUNT_RE = Regex("""(\d+)\s*V""", RegexOption.IGNORE_CASE)
    private val DASH_RE = Regex("""\s*-\s*""")

    private fun keyOf(text: String): String? = KEY_RE.find(text)?.let { "${it.groupValues[1].uppercase()}-${it.groupValues[2]}" }

    fun parseFolder(id: String, raw: String): LtxFolder {
        val keyMatch = KEY_RE.find(raw)
        val rest = (if (keyMatch != null) raw.substring(keyMatch.value.length) else raw).trim()
        val tag = TAG_RE.find(rest)
        val parts = tag?.groupValues?.get(1).orEmpty().split(DASH_RE).map { it.trim() }.filter { it.isNotEmpty() }
        val count = parts.firstNotNullOfOrNull { p -> COUNT_RE.matchEntire(p)?.groupValues?.get(1)?.toIntOrNull() }
        val jp = parts.firstOrNull { !it.equals("LTX", ignoreCase = true) && !COUNT_RE.matches(it) }
        val name = (if (tag != null) rest.removeRange(tag.range) else rest).trim().ifBlank { rest.ifBlank { raw } }
        return LtxFolder(id, keyOf(raw), name, jp, count, raw)
    }

    /** Share order: by letter, then number (`A-05` before `A-12`); folders without a key go last, by name. */
    val folderOrder: Comparator<LtxFolder> = Comparator { a, b ->
        val ka = a.key
        val kb = b.key
        when {
            ka != null && kb != null -> MyPikPakParser.naturalOrder.compare(ka, kb)
            ka != null -> -1
            kb != null -> 1
            else -> a.raw.compareTo(b.raw)
        }
    }

    // ---- Videos ----

    private val NOT_VIDEO_RE = Regex(
        """\.(?:jpe?g|png|webp|gif|bmp|txt|nfo|url|xlsx?|json|srt|ass|vtt|docx?|pdf|zip|rar|7z)\s*$""", RegexOption.IGNORE_CASE,
    )
    private const val BIG_FILE_BYTES = 200L * 1024 * 1024

    /**
     * Some videos in the share carry no extension (`IPZZ-081【Idea Pocket-LTX】Karen Kaede, …`), so a name check alone
     * would drop them. Anything that isn't an image/document and has a video extension, a duration or a big size counts.
     */
    fun isVideoItem(item: ProxyBrowseItem): Boolean =
        !item.isFolder && !NOT_VIDEO_RE.containsMatchIn(item.name) &&
            (MyPikPakParser.isVideo(item.name) || (item.duration ?: 0.0) > 0.0 || item.size >= BIG_FILE_BYTES)

    /**
     * The videos of a folder listing, one per (code, size): the share holds some files twice, once with `.mp4` and once
     * without (`MIDA-042` in Unpai's folder). The copy with an extension wins. Ordered by code, naturally.
     */
    fun videosOf(items: List<ProxyBrowseItem>): List<ProxyBrowseItem> {
        val unique = items.filter { isVideoItem(it) }
            .groupBy { (MyPikPakParser.extractCode(it.name)?.let { c -> MyPikPakParser.canonCode(c) } ?: it.name) to it.size }
            .values.map { copies -> copies.firstOrNull { MyPikPakParser.isVideo(it.name) } ?: copies.first() }
        return unique.sortedWith(Comparator { a, b ->
            val ca = MyPikPakParser.extractCode(a.name)
            val cb = MyPikPakParser.extractCode(b.name)
            when {
                ca != null && cb != null -> MyPikPakParser.naturalOrder.compare(ca, cb).takeIf { it != 0 } ?: a.name.compareTo(b.name)
                ca != null -> -1
                cb != null -> 1
                else -> a.name.compareTo(b.name)
            }
        })
    }

    /**
     * Episode title: [MyPikPakParser.cleanTitle], minus the second copy of the code that many file names of this share
     * repeat after the tag (`MIRD-131【MOODYZ-LTX】MIRD-131 女教師…`).
     */
    fun episodeTitle(fileName: String): String {
        val title = MyPikPakParser.cleanTitle(fileName)
        val code = MyPikPakParser.extractCode(fileName) ?: return title
        return Regex("""^(${Regex.escape(code)})\s+${Regex.escape(code)}(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE).replace(title, "$1")
    }

    /** The `【Actress-Studio-LTX】` tag's studio (`S1 NO.1 STYLE`), or null when the tag only names the actress. */
    fun studioOf(fileName: String, actress: String?): String? {
        val tag = TAG_RE.find(fileName)?.groupValues?.get(1) ?: return null
        val parts = tag.split(DASH_RE).map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("LTX", ignoreCase = true) }
        // The first part is the actress when a studio follows her; a lone part is a studio unless it is her name.
        val candidate = (if (parts.size >= 2) parts.last() else parts.firstOrNull()) ?: return null
        val actressWords = actress.orEmpty().lowercase().split(' ').filter { it.isNotBlank() }.toSet()
        val words = candidate.lowercase().split(' ').filter { it.isNotBlank() }
        if (words.isNotEmpty() && words.all { it in actressWords }) return null
        return candidate
    }

    // ---- The xlsx index (JAV-LTX-汇总.xlsx) ----

    /** Names of the videos in each actress folder, by folder key. */
    class SheetIndex(val videosByKey: Map<String, List<String>>) {
        private val codesByKey: Map<String, Set<String>> = videosByKey.mapValues { (_, names) ->
            names.mapNotNull { n -> MyPikPakParser.extractCode(n)?.let { MyPikPakParser.canonCode(it) } }.toSet()
        }
        private val lowerNames: Map<String, List<String>> = videosByKey.mapValues { (_, names) -> names.map { it.lowercase() } }

        val videoCount: Int get() = videosByKey.values.sumOf { it.size }

        /** Folder keys holding a video whose code (or, for a query that isn't a code, title) contains [query], most hits first. */
        fun keysFor(query: String): List<String> {
            val q = query.trim()
            if (q.length < 2) return emptyList()
            val code = codeQuery(q)
            val hits: Map<String, Int> = if (code != null) {
                codesByKey.mapNotNull { (key, codes) -> codes.count { it.contains(code) }.takeIf { it > 0 }?.let { key to it } }.toMap()
            } else {
                val lower = q.lowercase()
                lowerNames.mapNotNull { (key, names) -> names.count { it.contains(lower) }.takeIf { it > 0 }?.let { key to it } }.toMap()
            }
            return hits.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }
        }
    }

    private val CODE_QUERY_RE = Regex("""^(\d{0,3}[A-Za-z]{2,8})[\s_-]?(\d{2,5})$""")

    /**
     * `ssni388`, `SSNI 388` and `ssni-388` all mean `SSNI-388`, and a label prefix as in the file names (`300MIUM-761`)
     * folds like the catalog does; null when the query isn't shaped like a code.
     */
    fun codeQuery(query: String): String? =
        CODE_QUERY_RE.matchEntire(query.trim())?.let { MyPikPakParser.canonCode("${it.groupValues[1]}-${it.groupValues[2]}") }

    private val SHEET_ENTRY_RE = Regex("""^xl/worksheets/sheet\d+\.xml$""")
    private val B_CELL_RE = Regex("""<c r="B(\d+)"[^>]*>\s*<is>\s*<t[^>]*>(.*?)</t>\s*</is>\s*</c>""", RegexOption.DOT_MATCHES_ALL)
    private val ENTITY_RE = Regex("""&(#x[0-9A-Fa-f]+|#\d+|amp|lt|gt|quot|apos);""")

    private fun unescapeXml(s: String): String = if ('&' !in s) s else ENTITY_RE.replace(s) { m ->
        when (val e = m.groupValues[1]) {
            "amp" -> "&"
            "lt" -> "<"
            "gt" -> ">"
            "quot" -> "\""
            "apos" -> "'"
            else -> (if (e[1] == 'x') e.substring(2).toIntOrNull(16) else e.substring(1).toIntOrNull())
                ?.let { String(Character.toChars(it)) } ?: m.value
        }
    }

    /**
     * Reads the actress sheets of the index workbook (written by openpyxl: inline strings, no sharedStrings part).
     * An actress sheet has its folder name in `B1` (key first, `A-01 Adachi Yuri【…】`) and the video names down column
     * B from row 4. The overview and "更新" sheets don't have a key there and are skipped. A key that appears on two
     * sheets (a renamed actress) has its videos merged.
     */
    fun parseIndexXlsx(bytes: ByteArray): SheetIndex {
        val out = LinkedHashMap<String, MutableList<String>>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!SHEET_ENTRY_RE.matches(entry.name)) continue
                val cells = B_CELL_RE.findAll(zip.readBytes().toString(Charsets.UTF_8))
                    .map { it.groupValues[1].toInt() to unescapeXml(it.groupValues[2]) }.toList()
                val title = cells.firstOrNull { it.first == 1 }?.second ?: continue
                val key = keyOf(title) ?: continue
                out.getOrPut(key) { ArrayList() } += cells.filter { it.first >= 4 }.map { it.second.trim() }.filter { it.isNotEmpty() }
            }
        }
        return SheetIndex(out)
    }

    // ---- Search ----

    private val WORD_SPLIT_RE = Regex("""\s+""")

    /** Folders whose name (latin, Japanese or the raw folder name) holds every word of [query], in any order. */
    fun searchFolders(folders: List<LtxFolder>, query: String): List<LtxFolder> {
        val words = query.trim().lowercase().split(WORD_SPLIT_RE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return folders.filter { f -> words.all { it in f.haystack } }
    }
}
