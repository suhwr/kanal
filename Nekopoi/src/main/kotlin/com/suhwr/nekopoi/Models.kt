package com.suhwr.nekopoi

data class NekopoiItem(
    val title: String,
    val url: String,
    val poster: String?,
)

data class NekopoiEpisode(
    val name: String,
    val url: String,
    val number: Int?,
    val poster: String?,
)

data class NekopoiSeries(
    val title: String,
    val url: String,
    val poster: String?,
    val synopsis: String?,
    val status: String?,
    val genres: List<String>,
    val score: String?,
    val episodes: List<NekopoiEpisode>,
)

data class NekopoiPost(
    val title: String,
    val url: String,
    val poster: String?,
    val synopsis: String?,
    val genres: List<String>,
)
