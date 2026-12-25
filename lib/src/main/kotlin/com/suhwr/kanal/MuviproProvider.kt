package com.suhwr.kanal

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import org.jsoup.nodes.Document
import java.net.URLEncoder

/** Base provider for WordPress Muvipro movie/series sites. Home data URLs use `{page}` as the page number. */
abstract class MuviproProvider : MainAPI() {
    override var lang = "id"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.AsianDrama)

    open val requestHeaders: Map<String, String> = emptyMap()

    protected suspend fun page(url: String): Document =
        app.get(url, referer = "$mainUrl/", headers = requestHeaders).document

    open fun pageUrl(template: String, page: Int): String {
        val raw = template.replace("{page}", page.toString())
        return if (page == 1) raw.replace(Regex("/page/1/?$"), "/") else raw
    }

    open fun searchUrl(query: String): String =
        "$mainUrl/?s=${URLEncoder.encode(query, "UTF-8")}&post_type[]=post&post_type[]=tv"

    private fun MuviproCard.toResponse(): SearchResponse {
        val cardQuality = getQualityFromString(quality)
        return if (isTv) {
            newTvSeriesSearchResponse(title, url, TvType.TvSeries) {
                posterUrl = poster
                this.quality = cardQuality
            }
        } else {
            newMovieSearchResponse(title, url, TvType.Movie) {
                posterUrl = poster
                this.quality = cardQuality
            }
        }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = page(pageUrl(request.data, page))
        return newHomePageResponse(
            request.name,
            Muvipro.cards(doc, mainUrl).map { it.toResponse() },
            Muvipro.hasNext(doc),
        )
    }

    override suspend fun search(query: String): List<SearchResponse> =
        Muvipro.cards(page(searchUrl(query)), mainUrl).map { it.toResponse() }

    override suspend fun load(url: String): LoadResponse {
        var pageUrl = url
        var doc = page(url)
        if ("/eps/" in url) {
            val parentUrl = Muvipro.seriesUrl(doc, mainUrl, url)
            if (parentUrl != null && parentUrl != url) {
                val parentDoc = runCatching { page(parentUrl) }.getOrNull()
                if (parentDoc != null) {
                    pageUrl = parentUrl
                    doc = parentDoc
                }
            }
        }
        val info = Muvipro.detail(doc, mainUrl, pageUrl)
        if (info.isTv) {
            val episodes = info.episodes.map { ep ->
                newEpisode(ep.url) {
                    name = ep.name
                    season = ep.season
                    episode = if (ep.episode > 0) ep.episode else null
                }
            }
            return newTvSeriesLoadResponse(info.title, pageUrl, TvType.TvSeries, episodes) {
                posterUrl = info.poster
                plot = info.synopsis
                tags = info.genres
                year = info.year
                score = Score.from10(info.score)
            }
        }
        return newMovieLoadResponse(info.title, pageUrl, TvType.Movie, pageUrl) {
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
        val inline = Muvipro.iframes(doc, mainUrl)
        val postId = Muvipro.playerPostId(doc)
        val ajaxEmbeds = if (postId != null) {
            val ajaxUrl = "$mainUrl/wp-admin/admin-ajax.php"
            val headers = requestHeaders + mapOf("X-Requested-With" to "XMLHttpRequest", "Origin" to mainUrl)
            Muvipro.ajaxTabs(doc).amap { tab ->
                runCatching {
                    val html = app.post(
                        ajaxUrl,
                        data = mapOf("action" to "muvipro_player_content", "tab" to tab, "post_id" to postId),
                        referer = data,
                        headers = headers,
                    ).text
                    Muvipro.iframesFromHtml(html, mainUrl)
                }.getOrDefault(emptyList())
            }.flatten()
        } else emptyList()

        val tabEmbeds = Muvipro.playerTabUrls(doc, mainUrl, data).amap { tabUrl ->
            runCatching { Muvipro.iframes(page(tabUrl), mainUrl) }.getOrDefault(emptyList())
        }.flatten()

        val embeds = (inline + ajaxEmbeds + tabEmbeds)
            .filterNot { isUnplayableUrl(it) }
            .distinct()

        embeds.amap { embedUrl ->
            runCatching { emitLink(name, embedUrl, data, null, subtitleCallback, callback) }
        }
        return embeds.isNotEmpty()
    }
}
