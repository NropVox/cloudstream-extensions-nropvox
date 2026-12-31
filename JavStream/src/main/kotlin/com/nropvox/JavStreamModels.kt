package com.nropvox

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Movie `data`: the catalog page the title was opened from, its code (blank when the title has none), which the sites
 * are searched by, and the catalog provider's own `data`, which plays that page itself.
 */
data class JavStreamLinks(
    @JsonProperty("url") val url: String = "",
    @JsonProperty("code") val code: String = "",
    @JsonProperty("data") val data: String = "",
)

/** JavHD's `/ajax` answer for one server: the player HTML (its own jwplayer, or a host iframe). */
data class JavStreamHdPlayer(
    @JsonProperty("player") val player: String? = null,
)
