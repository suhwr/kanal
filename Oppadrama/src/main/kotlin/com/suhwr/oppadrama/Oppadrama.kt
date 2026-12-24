package com.suhwr.oppadrama

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.suhwr.kanal.Card
import com.suhwr.kanal.Theme
import com.suhwr.kanal.emitLink
import com.suhwr.kanal.isUnplayableUrl
import org.jsoup.nodes.Document

class Oppadrama : MainAPI() {
    override var mainUrl = "https://v3.oppadrama.cc"
    override var name = "Oppadrama"
    override var lang = "id"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.AsianDrama, TvType.Movie, TvType.TvSeries)

    override val mainPage = mainPageOf(
        "$mainUrl/page/{page}/" to "Terbaru",
        "$mainUrl/series/?status=Ongoing&type=&order=update&page={page}" to "Ongoing",
        "$mainUrl/series/?status=Completed&type=Drama&order=update&page={page}" to "Completed",
        "$mainUrl/series/?country%5B%5D=south-korea&status=&type=Drama&order=update&page={page}" to "Drama Korea",
        "$mainUrl/series/?country%5B%5D=china&status=&type=Drama&order=update&page={page}" to "Drama China",
        "$mainUrl/series/?country%5B%5D=thailand&status=&type=Drama&order=update&page={page}" to "Drama Thailand",
        "$mainUrl/series/?country%5B%5D=japan&status=&type=Drama&order=update&page={page}" to "Drama Jepang",
        "$mainUrl/series/?type=Movie&order=update&page={page}" to "Movies",
    )

    private suspend fun page(url: String): Document = app.get(url, referer = "$mainUrl/").document

    private fun Card.toResponse(): SearchResponse =
        if ("/movie-" in url) newMovieSearchResponse(title, url, TvType.Movie) { posterUrl = poster }
        else newTvSeriesSearchResponse(title, url, TvType.AsianDrama) { posterUrl = poster }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = page(OppadramaParser.pageUrl(request.data, page))
        return newHomePageResponse(
            request.name,
            Theme.cards(doc, mainUrl).map { it.toResponse() },
            Theme.hasNext(doc),
        )
    }

    override suspend fun search(query: String): List<SearchResponse> =
        Theme.cards(page(OppadramaParser.searchUrl(mainUrl, query)), mainUrl).map { it.toResponse() }

    override suspend fun load(url: String): LoadResponse {
        var doc = page(url)
        var pageUrl = url
        var info = Theme.info(doc, mainUrl)
        if (info.episodes.isEmpty()) {
            Theme.seriesLink(doc, mainUrl)?.takeIf { it != url }?.let { seriesUrl ->
                val seriesDoc = page(seriesUrl)
                val seriesInfo = Theme.info(seriesDoc, mainUrl)
                if (seriesInfo.episodes.isNotEmpty()) {
                    doc = seriesDoc
                    pageUrl = seriesUrl
                    info = seriesInfo
                }
            }
        }
        val statusText = info.status.orEmpty().lowercase()
        val status = when {
            "ongoing" in statusText || "airing" in statusText -> ShowStatus.Ongoing
            "completed" in statusText || "tamat" in statusText || "finished" in statusText -> ShowStatus.Completed
            else -> null
        }
        if (OppadramaParser.isMovieDetail(info, pageUrl)) {
            val dataUrl = info.episodes.firstOrNull()?.url ?: url
            return newMovieLoadResponse(info.title, pageUrl, TvType.Movie, dataUrl) {
                posterUrl = info.poster
                plot = info.synopsis
                tags = info.genres
                score = Score.from10(info.score)
            }
        }
        val episodes = info.episodes.map { ep ->
            newEpisode(ep.url) {
                name = ep.name
                episode = ep.number
            }
        }
        return newTvSeriesLoadResponse(info.title, pageUrl, TvType.AsianDrama, episodes) {
            posterUrl = info.poster
            plot = info.synopsis
            tags = info.genres
            showStatus = status
            score = Score.from10(info.score)
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val doc = page(data)
        val sources = Theme.sources(doc, mainUrl)
            .filterNot { isUnplayableUrl(it.url) }
            .distinctBy { it.url }
        sources.amap { s -> runCatching { emitLink(name, s.url, data, s.label, subtitleCallback, callback) } }
        return sources.isNotEmpty()
    }
}
