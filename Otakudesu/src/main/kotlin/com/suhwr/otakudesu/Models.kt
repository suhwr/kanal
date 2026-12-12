package com.suhwr.otakudesu

data class AnimeItem(val title: String, val url: String, val poster: String?, val episodeLabel: String?, val status: String?)

data class EpisodeItem(val name: String, val url: String, val number: Int?)

data class AnimeDetail(
    val title: String,
    val url: String,
    val poster: String?,
    val synopsis: String?,
    val type: String?,
    val status: String?,
    val genres: List<String>,
    val score: String?,
    val episodes: List<EpisodeItem>,
)

data class DownloadItem(val quality: String, val host: String, val url: String)

data class EpisodeLinks(val players: List<String>, val downloads: List<DownloadItem>)

/** One entry of the per-resolution mirror list; [payload] is the JSON the site posts to fetch the player. */
data class MirrorItem(val quality: String, val host: String, val payload: Map<String, String>)

/** The two admin-ajax action names the episode page script uses: one returns a nonce, the other a player. */
data class AjaxActions(val nonce: String, val mirror: String)
