package com.suhwr.sokuja

import com.suhwr.kanal.EpRef
import com.suhwr.kanal.applyMeta
import com.suhwr.kanal.episodesWithMeta
import com.suhwr.kanal.loadMeta
import com.suhwr.kanal.emitDirect
import com.suhwr.kanal.emitLink
import com.suhwr.kanal.isUnplayableUrl
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink

class Sokuja : MainAPI() {
    override var mainUrl = "https://x6.sokuja.uk"
    override var name = "Sokuja"
    override var lang = "id"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)
    override val mainPage = mainPageOf(
        "$mainUrl/" to "Latest Releases",
        "$mainUrl/anime/?status=ongoing&order=update&page=" to "Ongoing",
        "$mainUrl/anime/?status=completed&order=update&page=" to "Completed",
        "$mainUrl/anime/?order=popular&page=" to "Popular",
        "$mainUrl/anime/?type=movie&order=update&page=" to "Movies",
    )

    private fun AnimeItem.toResponse() = newAnimeSearchResponse(title, url, TvType.Anime) { posterUrl = poster }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        if (!request.data.endsWith("page=")) {
            val doc = app.get(request.data, referer = mainUrl).document
            return newHomePageResponse(request.name, SokujaParser.parseLatest(mainUrl, doc).map { it.toResponse() }, false)
        }
        val doc = app.get(request.data + page, referer = mainUrl).document
        return newHomePageResponse(request.name, SokujaParser.parseList(mainUrl, doc).map { it.toResponse() },
            SokujaParser.hasNextList(doc, page))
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
        val meta = loadMeta(d.title)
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
            addEpisodes(DubStatus.Subbed, episodesWithMeta(d.episodes.map { EpRef(it.url, it.name, it.number) }, meta))
            applyMeta(meta)
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val doc = app.get(data, referer = mainUrl).document
        val mirrors = SokujaParser.parseEpisodeId(doc)?.let { id ->
            runCatching {
                SokujaParser.parseMirrors(
                    app.get(
                        SokujaParser.mirrorsApiUrl(mainUrl, id),
                        referer = data,
                        headers = mapOf("Accept" to "application/json, text/plain, */*"),
                    ).text,
                )
            }.getOrDefault(emptyList())
        }.orEmpty()
        val others = SokujaParser.parsePageLinks(mainUrl, doc).filterNot { isUnplayableUrl(it) }
        val tasks = (mirrors.map { m -> Triple<String, Mirror?, Boolean>(SokujaParser.resolve(mainUrl, m.embedUrl), m, true) } +
            others.map { u -> Triple<String, Mirror?, Boolean>(u, null, false) })
            .filterNot { isUnplayableUrl(it.first) }
            .distinctBy { it.first }
        tasks.amap { (url, mirror, isMirror) ->
            runCatching {
                if (isMirror && mirror != null && mirror.isDirect) {
                    emitDirect(name, mirror.serverName?.ifBlank { null } ?: "SOKUJA", url, "$mainUrl/", mirror.quality, callback)
                } else {
                    emitLink(name, url, data, mirror?.quality, subtitleCallback, callback)
                }
            }
        }
        return tasks.isNotEmpty()
    }
}
