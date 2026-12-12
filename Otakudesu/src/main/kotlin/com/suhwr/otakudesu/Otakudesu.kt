package com.suhwr.otakudesu

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.suhwr.kanal.emitDirect
import com.suhwr.kanal.emitLink
import java.net.URI

class Otakudesu : MainAPI() {
    override var mainUrl = "https://otakudesu.blog"
    override var name = "Otakudesu"
    override var lang = "id"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)
    override val mainPage = mainPageOf(
        "$mainUrl/ongoing-anime/page/" to "Ongoing",
        "$mainUrl/complete-anime/page/" to "Completed",
    )

    private val ajax get() = "$mainUrl/wp-admin/admin-ajax.php"
    private val redirectHosts = Regex("desustream|desudrive|link\\.|safelink", RegexOption.IGNORE_CASE)
    private val finalHosts = Regex("pixeldrain|gofile|mediafire|mega\\.nz|drive\\.google|krakenfiles|hxfile|acefile|odfiles", RegexOption.IGNORE_CASE)
    private val desuPlayer = Regex("desustream\\.[a-z]+/dstream/", RegexOption.IGNORE_CASE)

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
        val doc = app.get(data, referer = mainUrl).document
        val links = OtakudesuParser.parseEpisodeLinks(doc, data)
        val mirrors = OtakudesuParser.parseMirrors(doc)
        val actions = OtakudesuParser.ajaxActions(doc)

        // Streaming servers, one per resolution and host.
        val players: List<Pair<String, String?>> = if (mirrors.isNotEmpty() && actions != null) {
            val nonce = runCatching {
                app.post(ajax, data = mapOf("action" to actions.nonce), referer = data).parsed<AjaxData>().data
            }.getOrNull()
            if (nonce == null) emptyList() else mirrors.amap { m ->
                runCatching {
                    val body = m.payload + mapOf("nonce" to nonce, "action" to actions.mirror)
                    val html = app.post(ajax, data = body, referer = data).parsed<AjaxData>().data
                    OtakudesuParser.mirrorFrame(html)?.let { it to m.quality }
                }.getOrNull()
            }.filterNotNull()
        } else emptyList()
        val streams = players.ifEmpty { links.players.map { it to null } }

        streams.amap { (url, quality) ->
            runCatching {
                if (desuPlayer.containsMatchIn(url)) {
                    val video = OtakudesuParser.desuVideo(app.get(url, referer = "$mainUrl/").text)
                    if (video != null) emitDirect(name, "Desustream", video, "$mainUrl/", quality, callback)
                } else {
                    emitLink(name, url, data, quality, subtitleCallback, callback)
                }
            }
        }
        links.downloads.amap { dl ->
            runCatching { emitLink(name, resolveRedirect(dl.url), data, dl.quality, subtitleCallback, callback) }
        }
        return streams.isNotEmpty() || links.downloads.isNotEmpty()
    }

    data class AjaxData(val data: String = "")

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
