package com.nropvox

import org.jsoup.nodes.Element

/** Pure page parsing, kept apart from [Javtiful] so it can be unit tested without the app. */
object JavtifulParser {
    private val pageParam = Regex("""[?&]page=(\d+)""")
    private val runtime = Regex("""Runtime:\s*(?:(\d+):)?(\d+):(\d+)""")

    /** Plain lists paginate with links; search and the popular sorts use one GET form per page, with a hidden `page` input. */
    fun hasNextPage(root: Element, page: Int): Boolean {
        val links = root.select("nav.pagination a.pagination__link:not(.is-disabled)")
            .mapNotNull { pageParam.find(it.attr("href"))?.groupValues?.get(1)?.toIntOrNull() }
        val forms = root.select("nav.pagination form input[name=page]").mapNotNull { it.attr("value").toIntOrNull() }
        return (links + forms).any { it > page }
    }

    /** Categories are links, tags are search buttons. */
    fun tags(root: Element): List<String> =
        root.select("div.watch-detail:contains(Categories) .watch-link-chip, div.watch-detail:contains(Tags) .watch-link-chip")
            .map { it.text().trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    /** `… · Runtime: 2:00:21` in the description, to minutes. */
    fun minutes(description: String?): Int? = runtime.find(description.orEmpty())?.let { match ->
        val (hours, minutes, _) = match.destructured
        ((hours.toIntOrNull() ?: 0) * 60 + minutes.toInt()).takeIf { it > 0 }
    }
}
