package com.suhwr.otakudesu

import com.suhwr.kanal.EpRef
import com.suhwr.kanal.applyMeta
import com.suhwr.kanal.episodesWithMeta
import com.suhwr.kanal.isUnplayableUrl
import com.suhwr.kanal.loadMeta
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.suhwr.kanal.emitLink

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
    private val xhr = mapOf("X-Requested-With" to "XMLHttpRequest")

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
        val meta = loadMeta(d.title)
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
        val links = OtakudesuParser.parseEpisodeLinks(doc, data)
        val mirrors = OtakudesuParser.parseMirrors(doc)
        val actions = OtakudesuParser.ajaxActions(doc)

        // Streaming servers, one per resolution and host.
        val players: List<Pair<String, String?>> = if (mirrors.isNotEmpty() && actions != null) {
            val nonce = runCatching {
                app.post(ajax, data = mapOf("action" to actions.nonce), referer = data, headers = xhr).parsed<AjaxData>().data
            }.getOrNull()
            if (nonce == null) emptyList() else mirrors.amap { m ->
                runCatching {
                    val body = m.payload + mapOf("nonce" to nonce, "action" to actions.mirror)
                    val html = app.post(ajax, data = body, referer = data, headers = xhr).parsed<AjaxData>().data
                    OtakudesuParser.mirrorFrame(html)?.let { it to m.quality }
                }.getOrNull()
            }.filterNotNull()
        } else emptyList()
        val streams = players.ifEmpty { links.players.map { it to null } }
        val all = (streams.map { (u, q) -> Triple(u, "$mainUrl/", q) } +
            links.downloads.map { dl -> Triple(dl.url, data, dl.quality) })
            .filterNot { isUnplayableUrl(it.first) }
            .distinctBy { it.first }

        all.amap { (url, ref, quality) -> runCatching { emitLink(name, url, ref, quality, subtitleCallback, callback) } }
        return all.isNotEmpty()
    }

    data class AjaxData(val data: String = "")
}
