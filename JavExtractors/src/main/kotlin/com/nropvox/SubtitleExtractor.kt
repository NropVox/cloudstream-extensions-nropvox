package com.nropvox

import com.lagradost.api.Log
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newSubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorApi
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import java.util.concurrent.ConcurrentHashMap

class SubtitleCat : ExtractorApi() {
    override val name = "SubtitleCat"
    override val mainUrl = "https://subtitlecat.com"
    override val requiresReferer = false

    override suspend fun getUrl(
        url: String,
        referer: String?,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ) {
        val query = SubtitleCatParser.query(url) ?: return
        val subtitles = try {
            subtitleUrls(query)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(name, "Subtitle search failed for $query: ${e.message}")
            return
        }
        subtitles.forEach { subtitleCallback(newSubtitleFile("English", it)) }
    }

    // JavStream looks a code up directly and through its page extractors. Share overlapping requests.
    private suspend fun subtitleUrls(query: String): List<String> {
        val pending = CompletableDeferred<List<String>>()
        lookups.putIfAbsent(query, pending)?.let { return it.await() }
        return try {
            findSubtitleUrls(query).also { pending.complete(it) }
        } catch (e: Throwable) {
            pending.completeExceptionally(e)
            throw e
        } finally {
            lookups.remove(query, pending)
        }
    }

    private suspend fun findSubtitleUrls(query: String): List<String> {
        val queryUrl = "$mainUrl/index.php?search=$query"
        val pages = SubtitleCatParser.resultPages(getDocument(queryUrl), query)
        val subtitles = linkedSetOf<String>()

        // Some matching pages have no English download. Keep looking until we have three links.
        for (batch in pages.chunked(MAX_SUBTITLES)) {
            subtitles += coroutineScope {
                batch.map { page -> async { englishDownload(page) } }.awaitAll().filterNotNull()
            }
            if (subtitles.size >= MAX_SUBTITLES) break
        }
        return subtitles.take(MAX_SUBTITLES)
    }

    private suspend fun englishDownload(url: String): String? = try {
        SubtitleCatParser.englishDownload(getDocument(url))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(name, "Subtitle page request failed for $url: ${e.message}")
        null
    }

    private suspend fun getDocument(url: String): Document {
        val response = app.get(url)
        check(response.code in 200..299) { "HTTP ${response.code}" }
        return response.document.apply { setBaseUri(response.url) }
    }

    companion object {
        private const val MAX_SUBTITLES = 3
        private val lookups = ConcurrentHashMap<String, Deferred<List<String>>>()
    }
}

internal object SubtitleCatParser {
    private val code = Regex(
        """(?<![a-z0-9])(fc2[-_ ]*ppv|[0-9]*[a-z]+)[-_ ]*([0-9]+)""",
        RegexOption.IGNORE_CASE,
    )

    fun query(input: String): String? {
        val url = input.toHttpUrlOrNull()
        val value = url?.queryParameter("query") ?: url?.queryParameter("search") ?: input
        return code.find(value.substringAfterLast('/'))?.let(::canonicalCode)
    }

    fun resultPages(document: Document, query: String): List<String> {
        val base = document.baseUri().toHttpUrl()
        return document.select(".sub-table a[href]").mapNotNull { link ->
            val url = base.resolve(link.attr("href")) ?: return@mapNotNull null
            if (url.host != base.host || url.pathSegments.firstOrNull() != "subs") return@mapNotNull null
            if (code.findAll(url.pathSegments.last()).none { canonicalCode(it) == query }) return@mapNotNull null
            url.toString()
        }.distinct()
    }

    fun englishDownload(document: Document): String? {
        val href = document.selectFirst("a#download_en[href]")?.attr("href")?.trim()
        if (href.isNullOrEmpty()) return null
        return document.baseUri().toHttpUrl().resolve(href)
            ?.takeIf { it.pathSegments.last().endsWith(".srt", ignoreCase = true) }
            ?.toString()
    }

    private fun canonicalCode(match: MatchResult): String {
        val (prefix, number) = match.destructured
        val studio = prefix.lowercase().filter(Char::isLetterOrDigit)
        return "${if (studio == "fc2ppv") "fc2-ppv" else studio}-$number"
    }
}
