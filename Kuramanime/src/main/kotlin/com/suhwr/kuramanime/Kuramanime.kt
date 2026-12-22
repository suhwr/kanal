package com.suhwr.kuramanime

import com.suhwr.kanal.EpRef
import com.suhwr.kanal.applyMeta
import com.suhwr.kanal.episodesWithMeta
import com.suhwr.kanal.loadMeta
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.suhwr.kanal.Card
import com.suhwr.kanal.emitDirect
import com.suhwr.kanal.emitLink
import com.suhwr.kanal.isUnplayableUrl
import java.net.URI
import java.net.URLEncoder

class Kuramanime : MainAPI() {
    override var mainUrl = "https://kuramanime.ing"
    override var name = "Kuramanime"
    override var lang = "id"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)
    override val mainPage = mainPageOf(
        "$mainUrl/quick/ongoing?order_by=updated&page=" to "Ongoing",
        "$mainUrl/quick/finished?order_by=updated&page=" to "Completed",
        "$mainUrl/quick/ongoing?order_by=popular&page=" to "Popular Ongoing",
        "$mainUrl/quick/movie?order_by=updated&page=" to "Movies",
    )

    private fun Card.toResponse() = newAnimeSearchResponse(title, url, TvType.Anime) { posterUrl = poster }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val doc = app.get(request.data + page, referer = "$mainUrl/").document
        return newHomePageResponse(request.name, KuramanimeParser.cards(doc).map { it.toResponse() }, KuramanimeParser.hasNext(doc))
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val doc = app.get("$mainUrl/anime?search=${URLEncoder.encode(query, "UTF-8")}&page=1", referer = "$mainUrl/").document
        return KuramanimeParser.cards(doc).map { it.toResponse() }
    }

    override suspend fun load(url: String): LoadResponse {
        val animeUrl = KuramanimeParser.animeUrl(url)
        val d = KuramanimeParser.detail(app.get(animeUrl, referer = "$mainUrl/").document)
        val typeText = d.type.orEmpty().lowercase()
        val type = when {
            "movie" in typeText -> TvType.AnimeMovie
            Regex("ova|ona|special").containsMatchIn(typeText) -> TvType.OVA
            else -> TvType.Anime
        }
        val statusText = d.status.orEmpty().lowercase()
        val meta = loadMeta(d.title)
        return newAnimeLoadResponse(d.title, animeUrl, type) {
            posterUrl = d.poster
            plot = d.synopsis
            tags = d.genres
            showStatus = when {
                "sedang tayang" in statusText || "ongoing" in statusText -> ShowStatus.Ongoing
                "selesai" in statusText || "completed" in statusText || "finished" in statusText -> ShowStatus.Completed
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
        val first = app.get(data, referer = "$mainUrl/")
        val cookies = first.cookies.toMutableMap()
        val finalEpUrl = first.url.ifBlank { data }
        val doc = first.document
        val origin = KuramanimeParser.origin(finalEpUrl, mainUrl)
        val tokens = KuramanimeParser.tokens(doc) ?: return false

        val mixResp = app.get("$origin/assets/js/${tokens.kk}.js", referer = finalEpUrl, cookies = cookies)
        cookies.putAll(mixResp.cookies)
        val mix = KuramanimeParser.mixConfig(mixResp.text) ?: return false

        val authUrl = "$origin/" + (mix.authRoutePrefix + mix.authRoute).trimStart('/')
        val tokenResp = app.get(
            authUrl,
            referer = finalEpUrl,
            cookies = cookies,
            headers = mapOf(
                "X-Fuck-ID" to "${mix.authKey}:${mix.authToken}",
                "X-Request-ID" to KuramanimeParser.randomRequestId(6),
                "X-Request-Index" to "0",
                "Accept" to "application/json, text/plain, */*",
            ),
        )
        cookies.putAll(tokenResp.cookies)
        val pageToken = KuramanimeParser.pageToken(tokenResp.text) ?: return false

        val checkEpUrl = tokens.checkEpUrl?.let { raw -> runCatching { URI("$origin/").resolve(raw).toString() }.getOrNull() }
        val pageNumber = KuramanimeParser.pageNumber(
            checkEpUrl?.let { url ->
                runCatching {
                    val res = app.get(url, referer = finalEpUrl, cookies = cookies)
                    cookies.putAll(res.cookies)
                    res.text
                }.getOrNull()
            },
        )
        suspend fun player(authorization: String): String {
            val target = "$finalEpUrl?${URLEncoder.encode(mix.pageTokenKey, "UTF-8")}=${URLEncoder.encode(pageToken, "UTF-8")}" +
                "&${URLEncoder.encode(mix.streamServerKey, "UTF-8")}=kuramadrive&page=${URLEncoder.encode(pageNumber, "UTF-8")}"
            return app.post(
                target,
                data = mapOf("authorization" to authorization),
                referer = finalEpUrl,
                cookies = cookies,
                headers = mapOf("X-Requested-With" to "XMLHttpRequest", "X-CSRF-TOKEN" to tokens.csrf, "Origin" to origin),
            ).text
        }

        // A token checked to work on 2026-12-12 first: it is instant. Only when the site rejects it is the
        // site's own token script run (with a time limit), since the token may have changed.
        var html = player(KNOWN_AUTHORIZATION)
        if (KuramanimeParser.isTokenError(html) || KuramanimeParser.player(html, origin).first.isEmpty()) {
            val script = runCatching {
                app.get(URI("$origin/").resolve(tokens.authJsUrl ?: "/storage/leviathan.js").toString(), referer = finalEpUrl, cookies = cookies).text
            }.getOrNull()
            val computed = script?.let { AuthScript.authorization(it) }
            if (computed != null && computed != KNOWN_AUTHORIZATION) html = player(computed)
        }
        val (streams, downloads) = KuramanimeParser.player(html, origin)
        streams.forEach { s -> emitDirect(name, "Kuramadrive", s.url, "$origin/", s.label, callback) }
        // Kuramadrive download pages hold the same files as the streams above.
        downloads.filterNot { "kuramadrive." in it.url || isUnplayableUrl(it.url) }
            .amap { d -> runCatching { emitLink(name, d.url, finalEpUrl, d.label, subtitleCallback, callback) } }
        return streams.isNotEmpty() || downloads.isNotEmpty()
    }

    companion object {
        private const val KNOWN_AUTHORIZATION = "kJuHHkaqcBFXiGMHQf6bJw8YAyDcwGD8Ur"
    }
}
