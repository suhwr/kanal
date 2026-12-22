package com.suhwr.kuronime

import com.suhwr.kanal.Card
import com.suhwr.kanal.EpRef
import com.suhwr.kanal.Quality
import com.suhwr.kanal.applyMeta
import com.suhwr.kanal.emitDirect
import com.suhwr.kanal.emitLink
import com.suhwr.kanal.episodesWithMeta
import com.suhwr.kanal.loadMeta
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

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
        suspend fun fetchDetail(target: String): Pair<String, KuroDetail?> {
            val res = runCatching { app.get(target, referer = "$mainUrl/") }.getOrNull() ?: return target to null
            val pageUrl = res.url.ifBlank { target }
            val origin = KuronimeParser.origin(pageUrl, mainUrl)
            val doc = res.document
            val parsed = KuronimeParser.detail(origin, KuronimeParser.props(doc))
                ?: KuronimeParser.detailFromHtml(origin, doc)
            return pageUrl to parsed
        }

        var (resolvedUrl, d) = fetchDetail(url)
        // Ongoing (`latest`) cards may carry a slug that doesn't match `/anime/<slug>` on the live site;
        // recover by trying the bare slug path (episode/Show also carries `props.anime`) and the search API.
        if (d == null && "/anime/" in url) {
            val slug = url.trimEnd('/').substringAfterLast('/').substringBefore('?')
            val cleanSlug = slug.replace(Regex("(?i)-episode-\\d+.*$"), "")
            if (cleanSlug != slug && cleanSlug.isNotBlank()) {
                val (u, retry) = fetchDetail("$mainUrl/anime/$cleanSlug")
                if (retry != null) { resolvedUrl = u; d = retry }
            }
            if (d == null && slug.isNotBlank()) {
                val (u, retry) = fetchDetail("$mainUrl/$slug")
                if (retry != null) { resolvedUrl = u; d = retry }
            }
            if (d == null && cleanSlug.isNotBlank()) {
                val query = cleanSlug.replace('-', ' ').trim()
                val matched = runCatching {
                    val json = app.get(
                        "$mainUrl/api/rs/search?q=${URLEncoder.encode(query, "UTF-8")}",
                        referer = "$mainUrl/",
                        headers = mapOf("Accept" to "application/json"),
                    ).text
                    KuronimeParser.matchSearchUrl(mainUrl, json, cleanSlug)
                }.getOrNull()
                if (matched != null && matched != url) {
                    val (u, retry) = fetchDetail(matched)
                    if (retry != null) { resolvedUrl = u; d = retry }
                }
            }
        }
        val detail = d ?: throw ErrorLoadingException("No anime data on $url")
        val typeText = detail.type.orEmpty().lowercase()
        val type = when {
            "movie" in typeText -> TvType.AnimeMovie
            Regex("ova|ona|special").containsMatchIn(typeText) -> TvType.OVA
            else -> TvType.Anime
        }
        val statusText = detail.status.orEmpty().lowercase()
        val meta = loadMeta(detail.title)
        return newAnimeLoadResponse(detail.title, resolvedUrl, type) {
            posterUrl = detail.poster
            plot = detail.synopsis
            tags = detail.genres
            showStatus = when {
                "ongoing" in statusText -> ShowStatus.Ongoing
                "completed" in statusText -> ShowStatus.Completed
                else -> null
            }
            score = Score.from10(detail.score)
            addEpisodes(DubStatus.Subbed, episodesWithMeta(detail.episodes.map { EpRef(it.url, it.name, it.number) }, meta))
            applyMeta(meta)
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val epRes = app.get(data, referer = "$mainUrl/")
        val epUrl = epRes.url.ifBlank { data }
        val origin = KuronimeParser.origin(epUrl, mainUrl)
        val page = epRes.document
        val props = KuronimeParser.props(page)
        val namespace = KuronimeParser.keyNamespace(page)
        val prefix = KuronimeParser.cookiePrefix(page)
        val slug = KuronimeParser.episodeSlug(props, epUrl).ifBlank { return false }
        val encodedSlug = URLEncoder.encode(slug, "UTF-8").replace("+", "%20")

        // Keep session and XSRF cookies across the CSRF, stream, blogger, and mirror calls.
        val cookies = ConcurrentHashMap<String, String>().apply { putAll(epRes.cookies) }
        val xsrfToken = AtomicReference<String?>(KuronimeParser.findXsrf(cookies, prefix))

        suspend fun ensureCsrf(force: Boolean): String? {
            if (!force) {
                xsrfToken.get()?.let { return it }
                KuronimeParser.findXsrf(cookies, prefix)?.let {
                    xsrfToken.set(it)
                    return it
                }
            }
            val res = runCatching {
                app.get(
                    "$origin/api/v1/csrf-token",
                    referer = epUrl,
                    headers = mapOf("Accept" to "application/json"),
                    cookies = cookies.toMap(),
                )
            }.getOrNull() ?: return null
            cookies.putAll(res.cookies)
            if (res.code !in 200..399) return null
            val fresh = KuronimeParser.findXsrf(cookies, prefix) ?: return null
            xsrfToken.set(fresh)
            return fresh
        }

        suspend fun sealedPost(
            endpoint: String,
            purpose: String,
            body: Map<String, String>,
            allowRetry419: Boolean = true,
        ): Pair<Int, String?> {
            val maxAttempts = if (allowRetry419) 1 else 0
            for (attempt in 0..maxAttempts) {
                val xsrf = ensureCsrf(force = attempt > 0) ?: return 0 to null
                val crypto = KuroCrypto(namespace)
                val headers = mapOf(
                    "Accept" to "application/json",
                    "X-Requested-With" to "XMLHttpRequest",
                    "X-XSRF-TOKEN" to xsrf,
                    "Origin" to origin,
                )
                val res = runCatching {
                    app.post(
                        "$origin$endpoint",
                        json = body + ("k" to crypto.publicKey),
                        headers = headers,
                        cookies = cookies.toMap(),
                        referer = epUrl,
                    )
                }.getOrNull() ?: return 0 to null
                cookies.putAll(res.cookies)
                if (res.code == 419 && allowRetry419 && attempt == 0) continue
                if (res.code !in 200..299) return res.code to null
                val text = runCatching { crypto.decryptOrPlain(res.text, purpose) }.getOrNull()
                return res.code to text
            }
            return 419 to null
        }

        suspend fun sealedGet(rawUrl: String, purpose: String): Pair<Int, String?> {
            val crypto = KuroCrypto(namespace)
            val sep = if ('?' in rawUrl) "&" else "?"
            val target = "$rawUrl${sep}k=${URLEncoder.encode(crypto.publicKey, "UTF-8")}"
            val res = runCatching {
                app.get(
                    target,
                    referer = epUrl,
                    headers = mapOf("Accept" to "application/json"),
                    cookies = cookies.toMap(),
                )
            }.getOrNull() ?: return 0 to null
            cookies.putAll(res.cookies)
            if (res.code !in 200..299) return res.code to null
            val text = runCatching { crypto.decryptOrPlain(res.text, purpose) }.getOrNull()
            return res.code to text
        }

        val (_, streamJson) = sealedPost("/api/v1/episodes/$encodedSlug/stream", "stream", emptyMap())
        val stream = streamJson?.let { runCatching { KuronimeParser.stream(it) }.getOrNull() } ?: return false

        val emitted = AtomicBoolean(false)
        // The playlist URL may have no .m3u8 suffix, so the type is set explicitly.
        stream.hls?.let {
            emitDirect(name, stream.vipLabel, it, "$origin/", null, callback, ExtractorLinkType.M3U8)
            emitted.set(true)
        }
        stream.embeds.amap { emb ->
            val resolved = KuronimeParser.abs(origin, emb.url)
            if (resolved.isNotBlank() && runCatching { emitLink(name, resolved, epUrl, emb.name, subtitleCallback, callback) }.getOrDefault(false)) {
                emitted.set(true)
            }
        }
        stream.blogger?.let { blogger ->
            val (_, bJson) = if (blogger.isEngine) {
                sealedGet(KuronimeParser.abs(origin, blogger.endpoint), "blogger")
            } else {
                sealedPost("/api/v1/episodes/$encodedSlug/blogger", "blogger", emptyMap())
            }
            val sources = bJson?.let { runCatching { KuronimeParser.bloggerSources(it, blogger.label) }.getOrNull() }.orEmpty()
            sources.amap { src ->
                if (Quality.isDirectVideo(src.url)) {
                    emitDirect(name, src.name, src.url, "$origin/", src.name, callback)
                    emitted.set(true)
                } else if (runCatching { emitLink(name, src.url, epUrl, src.name, subtitleCallback, callback) }.getOrDefault(false)) {
                    emitted.set(true)
                }
            }
        }

        // Resolve prioritized embeds and downloads in batches of 3 within Kuronime's ~15-request mirror window.
        val jobs = KuronimeParser.planMirrorJobs(stream.mirrors, stream.downloads, MAX_MIRROR_CALLS)
        val halted = AtomicBoolean(false)
        val retry419 = ConcurrentLinkedQueue<KuroMirrorJob>()
        val resolvedUrls = mutableListOf<Pair<KuroMirrorJob, String>>()
        for (chunk in jobs.chunked(MIRROR_CONCURRENCY)) {
            if (halted.get()) break
            val chunkResults = chunk.amap { job ->
                if (halted.get()) return@amap null
                val (status, json) = sealedPost(
                    "/api/v1/episodes/$encodedSlug/mirror",
                    "mirror",
                    mapOf("kind" to job.kind, "host" to job.host, "label" to job.label),
                    allowRetry419 = false,
                )
                if (status == 419) {
                    retry419.add(job)
                    return@amap null
                }
                if (status == 428 || status == 429) {
                    halted.set(true)
                    return@amap null
                }
                if (status !in 200..299 || json == null) return@amap null
                val url = runCatching { KuronimeParser.mirrorUrl(json) }.getOrNull() ?: return@amap null
                job to url
            }.filterNotNull()
            resolvedUrls.addAll(chunkResults)
        }
        if (!halted.get() && retry419.isNotEmpty() && ensureCsrf(force = true) != null) {
            for (job in retry419) {
                if (halted.get()) break
                val (status, json) = sealedPost(
                    "/api/v1/episodes/$encodedSlug/mirror",
                    "mirror",
                    mapOf("kind" to job.kind, "host" to job.host, "label" to job.label),
                    allowRetry419 = false,
                )
                if (status == 428 || status == 429) {
                    halted.set(true)
                    break
                }
                if (status !in 200..299 || json == null) continue
                val url = runCatching { KuronimeParser.mirrorUrl(json) }.getOrNull() ?: continue
                resolvedUrls.add(job to url)
            }
        }
        resolvedUrls.amap { (job, url) ->
            if (runCatching { emitLink(name, url, epUrl, job.label, subtitleCallback, callback) }.getOrDefault(false)) {
                emitted.set(true)
            }
        }
        return emitted.get()
    }

    companion object {
        private const val MAX_MIRROR_CALLS = 15
        private const val MIRROR_CONCURRENCY = 3
    }
}
