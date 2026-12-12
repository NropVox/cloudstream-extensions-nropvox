package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

/** `pikpak-catalog-YYYY-MM-DD.json`, the 98tang userscript's metadata file kept in the share itself. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class PikCatalog(
    val version: Int = 0,
    /** share id */
    val root: String = "",
    /** path segment of the share's top folder */
    val rootFolder: String = "",
    val actresses: Map<String, PikActress> = emptyMap(),
    val studios: Map<String, PikStudio> = emptyMap(),
    val folders: Map<String, PikFolder> = emptyMap(),
    /** keyed by code, e.g. `300MIUM-1480` */
    val movies: Map<String, PikMovie> = emptyMap(),
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class PikActress(val name: String = "", val jp: String? = null, val i: String? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class PikStudio(val name: String = "", val prefixes: List<String> = emptyList())

/** [path] = `<rootFolder segment>/<folder segment>`; [a] = actress index for actress folders. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class PikFolder(val name: String = "", val path: String = "", val a: Int? = null)

/**
 * [a] actress indexes, [d] date added to the share (not the release date), [f] folder index (null = top folder),
 * [r] javdb rating out of 5 with [v] votes, [n] 1 = flagged new.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
data class PikMovie(
    val a: List<Int> = emptyList(),
    val d: String? = null,
    val f: Int? = null,
    @JsonProperty("cover_url") val coverUrl: String? = null,
    val r: Double? = null,
    val v: Int? = null,
    val n: Int? = null,
)

/** mypikpak-proxy `GET /browse/:share[/:folder]`. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ProxyBrowsePage(
    @JsonProperty("parent_id") val parentId: String = "",
    val items: List<ProxyBrowseItem> = emptyList(),
    @JsonProperty("next_page_token") val nextPageToken: String = "",
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ProxyBrowseItem(
    val id: String = "",
    val name: String = "",
    val kind: String = "",
    val size: Long = 0,
    val duration: Double? = null,
) {
    val isFolder: Boolean get() = kind.contains("folder", ignoreCase = true)
}

/** mypikpak-proxy `GET /play/:share/:id?format=json`. 202 answers carry status `restoring` and no streams. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class ProxyPlay(
    val id: String = "",
    val name: String = "",
    val size: Long = 0,
    val duration: Double? = null,
    val status: String = "",
    val streams: List<ProxyStream> = emptyList(),
    @JsonProperty("retry_after") val retryAfter: Int? = null,
    val error: String? = null,
    val message: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class ProxyStream(
    /** `original`, `1080`, `720`, `480` */
    val quality: String = "",
    /** `progressive` or `hls` */
    val type: String = "",
    val url: String = "",
)

/** Movie/episode data handed to loadLinks: the share and every file to play. */
data class PikPlayData(
    @JsonProperty("share") val share: String = "",
    @JsonProperty("files") val files: List<PikPlayFile> = emptyList(),
)

data class PikPlayFile(
    @JsonProperty("id") val id: String = "",
    @JsonProperty("name") val name: String = "",
)
