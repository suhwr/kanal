package com.suhwr.kuronime

import com.suhwr.kanal.EpRef
import com.suhwr.kanal.applyMeta
import com.suhwr.kanal.episodesWithMeta
import com.suhwr.kanal.loadMeta
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.suhwr.kanal.Card
import com.suhwr.kanal.emitDirect
import com.suhwr.kanal.emitLink
import java.net.URLDecoder
import java.net.URLEncoder

class Kuronime : MainAPI() {
    override var mainUrl = "https://kuronime.sbs"
    override var name = "Kuronime"
    override var lang = "id"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)
    override val mainPage = mainPageOf(
        "latest" to "Latest Episodes",
        "newRelease" to "New Releases",
        "newAdded" to "Recently Added",
        "justCompleted" to "Just Completed",
    )

    private fun Card.toResponse() = newAnimeSearchResponse(title, url, TvType.Anime) { posterUrl = poster }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val props = KuronimeParser.props(app.get("$mainUrl/", referer = "$mainUrl/").document)
        val items = KuronimeParser.homeSection(mainUrl, props, request.data).map { it.toResponse() }
        return newHomePageResponse(request.name, items, false)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val json = app.get(
            "$mainUrl/api/rs/search?q=${URLEncoder.encode(query.trim(), "UTF-8")}",
            referer = "$mainUrl/",
            headers = mapOf("Accept" to "application/json"),
        ).text
        return KuronimeParser.search(mainUrl, json).map { it.toResponse() }
    }

    override suspend fun load(url: String): LoadResponse {
        val d = KuronimeParser.detail(mainUrl, KuronimeParser.props(app.get(url, referer = "$mainUrl/").document))
            ?: throw ErrorLoadingException("No anime data on $url")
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
                "completed" in statusText -> ShowStatus.Completed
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
        val page = app.get(data, referer = "$mainUrl/").document
        val crypto = KuroCrypto(KuronimeParser.keyNamespace(page))
        val prefix = KuronimeParser.cookiePrefix(page)
        val slug = data.trimEnd('/').substringAfterLast('/')

        // The encrypted API needs the session and XSRF cookies from the token endpoint.
        val cookies = app.get("$mainUrl/api/v1/csrf-token", referer = data, headers = mapOf("Accept" to "application/json")).cookies
        val xsrf = cookies["$prefix-xsrf"]?.let { URLDecoder.decode(it, "UTF-8") } ?: return false
        val headers = mapOf(
            "Accept" to "application/json",
            "X-Requested-With" to "XMLHttpRequest",
            "X-XSRF-TOKEN" to xsrf,
            "Origin" to mainUrl,
        )

        suspend fun call(path: String, purpose: String, body: Map<String, String>): String? {
            val res = app.post("$mainUrl/api/v1/episodes/$slug/$path", json = body + ("k" to crypto.publicKey),
                headers = headers, cookies = cookies, referer = data)
            if (!res.isSuccessful) return null
            return crypto.decrypt(KuronimeParser.mapper.readValue(res.text, Envelope::class.java), purpose)
        }

        val stream = call("stream", "stream", emptyMap())?.let { KuronimeParser.stream(it) } ?: return false
        // The playlist URL has no .m3u8 suffix, so the type is set explicitly.
        stream.hls?.let { emitDirect(name, "Kuronime VIP", it, "$mainUrl/", null, callback, ExtractorLinkType.M3U8) }
        stream.downloads.amap { dl ->
            runCatching {
                val json = call("mirror", "mirror", mapOf("kind" to "download", "host" to dl.host, "label" to dl.label))
                json?.let { KuronimeParser.mirrorUrl(it) }?.let { emitLink(name, it, data, dl.label, subtitleCallback, callback) }
            }
        }
        return stream.hls != null || stream.downloads.isNotEmpty()
    }
}
