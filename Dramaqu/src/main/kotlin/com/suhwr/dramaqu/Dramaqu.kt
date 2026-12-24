package com.suhwr.dramaqu

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.suhwr.kanal.emitLink
import com.suhwr.kanal.isUnplayableUrl
import org.jsoup.nodes.Document

class Dramaqu : MainAPI() {
    override var mainUrl = "https://dramaqu.pro"
    override var name = "DramaQu"
    override var lang = "id"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.AsianDrama, TvType.TvSeries, TvType.Movie)

    override val mainPage = mainPageOf(
        "$mainUrl/page/{page}/" to "Terbaru",
        "$mainUrl/series/page/{page}/" to "TV Series",
        "$mainUrl/genre/drama/page/{page}/" to "Drama",
        "$mainUrl/genre/komedi/page/{page}/" to "Komedi",
        "$mainUrl/genre/misteri/page/{page}/" to "Misteri",
        "$mainUrl/genre/kriminal/page/{page}/" to "Kriminal",
        "$mainUrl/genre/keluarga/page/{page}/" to "Keluarga",
    )

    private suspend fun page(url: String): Document = app.get(url, referer = "$mainUrl/").document

    private fun DramaquCard.toResponse(): SearchResponse =
        newTvSeriesSearchResponse(title, url, TvType.AsianDrama) { posterUrl = poster }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = page(DramaquParser.pageUrl(request.data, page))
        return newHomePageResponse(
            request.name,
            DramaquParser.cards(doc, mainUrl).map { it.toResponse() },
            DramaquParser.hasNext(doc),
        )
    }

    override suspend fun search(query: String): List<SearchResponse> =
        DramaquParser.cards(page(DramaquParser.searchUrl(mainUrl, query)), mainUrl).map { it.toResponse() }

    override suspend fun load(url: String): LoadResponse {
        val doc = page(url)
        val info = DramaquParser.detail(doc, mainUrl)
        if (info.episodes.isEmpty()) {
            return newMovieLoadResponse(info.title, url, TvType.Movie, url) {
                posterUrl = info.poster
                plot = info.synopsis
                tags = info.genres
                year = info.year
                score = Score.from10(info.score)
            }
        }
        val episodes = info.episodes.map { ep ->
            newEpisode(ep.url) {
                name = ep.name
                season = ep.season
                episode = if (ep.episode > 0) ep.episode else null
            }
        }
        return newTvSeriesLoadResponse(info.title, url, TvType.AsianDrama, episodes) {
            posterUrl = info.poster
            plot = info.synopsis
            tags = info.genres
            year = info.year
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
        val embeds = DramaquParser.embeds(doc, mainUrl)
            .filterNot { isUnplayableUrl(it) }
            .distinct()
        embeds.amap { embedUrl ->
            runCatching { emitLink(name, embedUrl, data, null, subtitleCallback, callback) }
        }
        return embeds.isNotEmpty()
    }
}
