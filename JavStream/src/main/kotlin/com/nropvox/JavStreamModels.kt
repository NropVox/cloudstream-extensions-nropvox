package com.nropvox

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty

/** Movie `data`: the page the title was opened from and its code, which the other sites are searched by. */
data class JavStreamLinks(
    @JsonProperty("url") val url: String = "",
    @JsonProperty("code") val code: String = "",
)

/** JavHD's `/ajax` answer for one server: the player HTML (its own jwplayer, or a host iframe). */
data class JavStreamHdPlayer(
    @JsonProperty("player") val player: String? = null,
)

/** A page of `api.theporndb.net/jav`; `links.next` is null on the last one. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class TpdbList(
    @JsonProperty("data") val data: List<TpdbTitle> = emptyList(),
    @JsonProperty("links") val links: TpdbPageLinks? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TpdbPageLinks(
    @JsonProperty("next") val next: String? = null,
)

/** `/jav/{id}`. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class TpdbDetail(
    @JsonProperty("data") val data: TpdbTitle? = null,
)

/** One JAV title. [url] is the page TPDB took it from, usually r18.dev's `…/id={DMM content id}`; [duration] is in seconds. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class TpdbTitle(
    @JsonProperty("id") val id: String = "",
    @JsonProperty("title") val title: String? = null,
    @JsonProperty("external_id") val externalId: String? = null,
    @JsonProperty("description") val description: String? = null,
    @JsonProperty("date") val date: String? = null,
    @JsonProperty("url") val url: String? = null,
    @JsonProperty("poster") val poster: String? = null,
    @JsonProperty("background") val background: TpdbImage? = null,
    @JsonProperty("duration") val duration: Int? = null,
    @JsonProperty("performers") val performers: List<TpdbPerformer>? = null,
    @JsonProperty("tags") val tags: List<TpdbTag>? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TpdbImage(
    @JsonProperty("medium") val medium: String? = null,
    @JsonProperty("large") val large: String? = null,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class TpdbTag(
    @JsonProperty("name") val name: String? = null,
)

/** A performer as one site credits them; [parent] is the person's own TPDB entry, which has the picture. */
@JsonIgnoreProperties(ignoreUnknown = true)
data class TpdbPerformer(
    @JsonProperty("name") val name: String? = null,
    @JsonProperty("face") val face: String? = null,
    @JsonProperty("parent") val parent: TpdbPerformer? = null,
)
