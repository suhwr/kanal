package com.suhwr.kanal

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import org.jsoup.nodes.Document
import java.net.URLEncoder

/** Base for sites on the WordPress anime theme. Home page data URLs use `{page}` as the page number. */
abstract class ThemeProvider : MainAPI() {
    override var lang = "id"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)

    open val requestHeaders: Map<String, String> = emptyMap()
    open val posterHeaders: Map<String, String> = emptyMap()

    protected suspend fun page(url: String): Document = app.get(url, referer = "$mainUrl/", headers = requestHeaders).document

    open fun searchUrl(query: String) = "$mainUrl/?s=${URLEncoder.encode(query, "UTF-8")}"

    private fun Card.toResponse() = newAnimeSearchResponse(title, url, TvType.Anime) {
        posterUrl = poster
        if (this@ThemeProvider.posterHeaders.isNotEmpty()) this.posterHeaders = this@ThemeProvider.posterHeaders
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = page(request.data.replace("{page}", page.toString()))
        return newHomePageResponse(request.name, Theme.cards(doc, mainUrl).map { it.toResponse() }, Theme.hasNext(doc))
    }

    override suspend fun search(query: String): List<SearchResponse> =
        Theme.cards(page(searchUrl(query)), mainUrl).map { it.toResponse() }

    override suspend fun load(url: String): LoadResponse {
        var doc = page(url)
        var pageUrl = url
        var info = Theme.info(doc, mainUrl)
        if (info.episodes.isEmpty()) {
            Theme.seriesLink(doc, mainUrl)?.takeIf { it != url }?.let {
                val series = page(it)
                val seriesInfo = Theme.info(series, mainUrl)
                if (seriesInfo.episodes.isNotEmpty()) { doc = series; pageUrl = it; info = seriesInfo }
            }
        }
        val meta = loadMeta(info.title)
        val refs = when {
            info.episodes.isNotEmpty() -> info.episodes.map { EpRef(it.url, it.name, it.number) }
            else -> {
                val blocks = Theme.downloadBlocks(doc)
                if (blocks.isNotEmpty()) blocks.mapIndexed { i, (title, _) ->
                    EpRef("$pageUrl#$i", title.ifBlank { "Episode ${i + 1}" }, Regex("\\d+").find(title)?.value?.toIntOrNull() ?: (i + 1))
                } else listOf(EpRef(pageUrl, info.title, null))
            }
        }
        val episodes = episodesWithMeta(refs, meta)
        val typeText = info.type.orEmpty().lowercase()
        val type = when {
            "movie" in typeText -> TvType.AnimeMovie
            Regex("ova|ona|special").containsMatchIn(typeText) -> TvType.OVA
            else -> TvType.Anime
        }
        val statusText = info.status.orEmpty().lowercase()
        return newAnimeLoadResponse(info.title, pageUrl, type) {
            posterUrl = info.poster
            if (this@ThemeProvider.posterHeaders.isNotEmpty()) this.posterHeaders = this@ThemeProvider.posterHeaders
            plot = info.synopsis
            tags = info.genres
            showStatus = when {
                "ongoing" in statusText || "airing" in statusText || "sedang tayang" in statusText -> ShowStatus.Ongoing
                "completed" in statusText || "tamat" in statusText || "finished" in statusText || "selesai" in statusText -> ShowStatus.Completed
                else -> null
            }
            score = Score.from10(info.score)
            addEpisodes(DubStatus.Subbed, episodes)
            applyMeta(meta)
        }
    }

    /** Extra sources a site loads outside the page markup. */
    open suspend fun extraSources(doc: Document, episodeUrl: String): List<Source> = emptyList()

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val url = data.substringBefore('#')
        val block = data.substringAfter('#', "").toIntOrNull()
        val doc = page(url)
        val sources = (if (block != null) Theme.downloadBlocks(doc).getOrNull(block)?.second.orEmpty()
        else Theme.sources(doc, mainUrl) + runCatching { extraSources(doc, url) }.getOrDefault(emptyList()))
            .filterNot { isUnplayableUrl(it.url) }
            .distinctBy { it.url }
        sources.amap { s -> runCatching { emitLink(name, s.url, url, s.label, subtitleCallback, callback) } }
        return sources.isNotEmpty()
    }
}
