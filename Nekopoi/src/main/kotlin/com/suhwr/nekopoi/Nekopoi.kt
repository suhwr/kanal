package com.suhwr.nekopoi

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.suhwr.kanal.emitLink
import com.suhwr.kanal.isUnplayableUrl

class Nekopoi : MainAPI() {
    override var mainUrl = "https://nekopoi.care"
    override var name = "NekoPoi"
    override var lang = "id"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.NSFW)
    override val mainPage = mainPageOf(
        "$mainUrl/hentai-terbaru" to "Hentai Terbaru",
        "$mainUrl/page/" to "Episode Terbaru",
        "$mainUrl/category/hentai/page/" to "Hentai",
        "$mainUrl/category/2d-animation/page/" to "2D Animation",
        "$mainUrl/category/3d-hentai/page/" to "3D Hentai",
        "$mainUrl/category/jav/page/" to "JAV",
        "$mainUrl/category/jav-cosplay/page/" to "JAV Cosplay",
    )

    private fun NekopoiItem.toResponse() = newAnimeSearchResponse(title, url, TvType.NSFW) {
        posterUrl = poster
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        if (request.data.endsWith("/hentai-terbaru")) {
            if (page > 1) return newHomePageResponse(request.name, emptyList(), false)
            val doc = app.get("$mainUrl/", referer = mainUrl).document
            return newHomePageResponse(
                request.name,
                NekopoiParser.parseHentaiGrid(doc).map { it.toResponse() },
                false,
            )
        }
        val isLatest = request.data == "$mainUrl/page/"
        val url = if (isLatest && page == 1) "$mainUrl/" else "${request.data}$page/"
        val doc = app.get(url, referer = mainUrl).document
        val items = if (isLatest) NekopoiParser.parseLatestEpisodes(doc) else NekopoiParser.parseSearchResults(doc)
        return newHomePageResponse(
            request.name,
            items.map { it.toResponse() },
            NekopoiParser.hasNextPage(doc),
        )
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val doc = app.get(NekopoiParser.searchUrl(mainUrl, query), referer = mainUrl).document
        return NekopoiParser.parseSearchResults(doc).map { it.toResponse() }
    }

    override suspend fun load(url: String): LoadResponse {
        val doc = app.get(url, referer = mainUrl).document
        if (NekopoiParser.isSeriesPage(doc)) {
            val s = NekopoiParser.parseSeries(doc, url)
            val statusText = s.status.orEmpty().lowercase()
            return newAnimeLoadResponse(s.title, url, TvType.NSFW) {
                posterUrl = s.poster
                plot = s.synopsis
                tags = s.genres
                showStatus = when {
                    "ongoing" in statusText -> ShowStatus.Ongoing
                    "completed" in statusText || "tamat" in statusText -> ShowStatus.Completed
                    else -> null
                }
                score = Score.from10(s.score)
                addEpisodes(
                    DubStatus.Subbed,
                    s.episodes.map { ep ->
                        newEpisode(ep.url) {
                            name = ep.name
                            episode = ep.number
                            posterUrl = ep.poster
                        }
                    },
                )
            }
        }
        val p = NekopoiParser.parsePost(doc, url)
        return newMovieLoadResponse(p.title, url, TvType.NSFW, url) {
            posterUrl = p.poster
            plot = p.synopsis
            tags = p.genres
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val doc = app.get(data, referer = mainUrl).document
        val streams = NekopoiParser.parseStreamUrls(doc).filterNot { isUnplayableUrl(it) }
        streams.amap { url ->
            runCatching { emitLink(name, url, "$mainUrl/", null, subtitleCallback, callback) }
        }
        return streams.isNotEmpty()
    }
}
