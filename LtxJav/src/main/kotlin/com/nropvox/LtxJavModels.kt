package com.nropvox

/** One `a.vid-card` from a list, search, idol or related block. */
data class LtxJavCard(val url: String, val title: String, val poster: String?)

data class LtxJavDetail(
    val title: String,
    val poster: String?,
    val minutes: Int?,
    val idols: List<String>,
    val tags: List<String>,
    /** `Code`, `Label`, `Studio`, `Director`... in page order. */
    val props: List<Pair<String, String>>,
    val related: List<LtxJavCard>,
)
