package com.suhwr.otakudesu

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor
import java.net.URI

class Otakudesu : MainAPI() {
    override var mainUrl = "https://otakudesu.blog"
    override var name = "Otakudesu"
    override var lang = "id"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)
    override val mainPage = mainPageOf("$mainUrl/ongoing-anime/page/" to "Sedang Tayang")

    private val redirectHosts = Regex("desustream|desudrive|link\\.|safelink", RegexOption.IGNORE_CASE)
    private val finalHosts = Regex("pixeldrain|gofile|mediafire|mega\\.nz|drive\\.google|krakenfiles|hxfile", RegexOption.IGNORE_CASE)

    private fun AnimeItem.toResponse() = newAnimeSearchResponse(title, url, TvType.Anime) { posterUrl = poster }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = app.get("${request.data}$page/", referer = mainUrl).document
        return newHomePageResponse(
            request.name,
            OtakudesuParser.parseOngoing(doc).map { it.toResponse() },
            OtakudesuParser.hasNextPage(doc),
        )
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val doc = app.get(OtakudesuParser.searchUrl(mainUrl, query), referer = mainUrl).document
        return OtakudesuParser.parseSearch(doc).map { it.toResponse() }
    }

    override suspend fun load(url: String): LoadResponse {
        val d = OtakudesuParser.parseDetail(app.get(url, referer = mainUrl).document, url)
        val typeText = d.type.orEmpty().lowercase()
        val type = when {
            "movie" in typeText -> TvType.AnimeMovie
            Regex("ova|ona|special").containsMatchIn(typeText) -> TvType.OVA
            else -> TvType.Anime
        }
        val statusText = d.status.orEmpty().lowercase()
        return newAnimeLoadResponse(d.title, url, type) {
            posterUrl = d.poster
            plot = d.synopsis
            tags = d.genres
            showStatus = when {
                "ongoing" in statusText -> ShowStatus.Ongoing
                "completed" in statusText || "tamat" in statusText -> ShowStatus.Completed
                else -> null
            }
            score = Score.from10(d.score)
            addEpisodes(DubStatus.Subbed, d.episodes.map { e ->
                newEpisode(e.url) {
                    name = e.name
                    episode = e.number
                }
            })
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val links = OtakudesuParser.parseEpisodeLinks(app.get(data, referer = mainUrl).document, data)
        val urls = links.players + links.downloads.map { it.url }
        urls.amap { u ->
            runCatching { loadExtractor(resolveRedirect(u), data, subtitleCallback, callback) }
        }
        return urls.isNotEmpty()
    }

    private suspend fun resolveRedirect(url: String): String {
        if (!redirectHosts.containsMatchIn(url)) return url
        var current = url
        repeat(5) {
            val location = runCatching {
                app.get(current, referer = mainUrl, allowRedirects = false).headers["location"]
            }.getOrNull() ?: return current
            current = runCatching { URI(current).resolve(location).toString() }.getOrDefault(location)
            if (finalHosts.containsMatchIn(current)) return current
        }
        return current
    }
}
