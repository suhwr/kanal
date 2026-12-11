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
