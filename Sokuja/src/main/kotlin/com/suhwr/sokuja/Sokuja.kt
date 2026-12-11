package com.suhwr.sokuja

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.getQualityFromName
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink

class Sokuja : MainAPI() {
    override var mainUrl = "https://x6.sokuja.uk"
    override var name = "Sokuja"
    override var lang = "id"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)
    override val mainPage = mainPageOf("$mainUrl/" to "Rilisan Terbaru")

    private fun AnimeItem.toResponse() = newAnimeSearchResponse(title, url, TvType.Anime) { posterUrl = poster }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = app.get(request.data, referer = mainUrl).document
        return newHomePageResponse(request.name, SokujaParser.parseLatest(mainUrl, doc).map { it.toResponse() }, false)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val json = app.get(SokujaParser.searchApiUrl(mainUrl, query), referer = "$mainUrl/",
            headers = mapOf("Accept" to "application/json, text/plain, */*")).text
        return SokujaParser.parseSearchJson(mainUrl, json).map { it.toResponse() }
    }

    override suspend fun load(url: String): LoadResponse {
        var doc = app.get(url, referer = mainUrl).document
        var pageUrl = url
        if ("-episode-" in url) {
            SokujaParser.seriesLink(mainUrl, doc)?.let { pageUrl = it; doc = app.get(it, referer = mainUrl).document }
        }
        val d = SokujaParser.parseDetail(mainUrl, doc)
        val typeText = d.type.orEmpty().lowercase()
        val type = when {
            "movie" in typeText -> TvType.AnimeMovie
            Regex("ova|ona|special").containsMatchIn(typeText) -> TvType.OVA
            else -> TvType.Anime
        }
        val statusText = d.status.orEmpty().lowercase()
        return newAnimeLoadResponse(d.title, pageUrl, type) {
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
        val doc = app.get(data, referer = mainUrl).document
        var found = false
        SokujaParser.parseEpisodeId(doc)?.let { id ->
            val mirrors = runCatching {
                SokujaParser.parseMirrors(app.get(SokujaParser.mirrorsApiUrl(mainUrl, id), referer = data,
                    headers = mapOf("Accept" to "application/json, text/plain, */*")).text)
            }.getOrDefault(emptyList())
            mirrors.amap { m ->
                val url = SokujaParser.resolve(mainUrl, m.embedUrl)
                found = true
                runCatching {
                    if (m.isDirect) {
                        val server = m.serverName?.ifBlank { null } ?: "SOKUJA"
                        callback(newExtractorLink(name, "$server ${m.quality.orEmpty()}".trim(), url, ExtractorLinkType.VIDEO) {
                            referer = "$mainUrl/"
                            quality = getQualityFromName(m.quality)
                        })
                    } else {
                        loadExtractor(url, data, subtitleCallback, callback)
                    }
                }
            }
        }
        val others = SokujaParser.parsePageLinks(mainUrl, doc)
        others.amap { u -> runCatching { loadExtractor(u, data, subtitleCallback, callback) } }
        return found || others.isNotEmpty()
    }
}
