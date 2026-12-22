package com.suhwr.kuronime

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.suhwr.kanal.Card
import com.suhwr.kanal.Ep
import com.suhwr.kanal.TextClean
import org.jsoup.nodes.Document
import java.net.URI
import java.net.URLDecoder

data class KuroDetail(
    val title: String,
    val poster: String?,
    val synopsis: String?,
    val type: String?,
    val status: String?,
    val genres: List<String>,
    val score: String?,
    val episodes: List<Ep>,
)

/** A direct embed or resolved blogger source returned by the stream API. */
data class KuroEmbed(val name: String, val url: String)

/** Blogger resolver config returned by the stream API. */
data class KuroBlogger(val label: String, val endpoint: String, val isEngine: Boolean)

/** A streaming mirror returned by the stream API; its URL is resolved via `/mirror` with `kind = "embed"`. */
data class KuroMirror(val host: String, val name: String, val label: String, val isOnTop: Boolean = false)

/** A download mirror the stream answer lists; its URL is fetched separately by host and resolution. */
data class KuroDownload(val label: String, val host: String, val name: String = host)

/** Planned `/mirror` API call (`embed` or `download`). */
data class KuroMirrorJob(val kind: String, val host: String, val name: String, val label: String)

data class KuroStream(
    val hls: String?,
    val downloads: List<KuroDownload>,
    val vipLabel: String = "Kuronime VIP",
    val embeds: List<KuroEmbed> = emptyList(),
    val mirrors: List<KuroMirror> = emptyList(),
    val blogger: KuroBlogger? = null,
)

/** Kuronime renders with Inertia: every page carries its data as JSON in `script[data-page=app]`. */
object KuronimeParser {
    val mapper = jacksonObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
    private val qualityRegex = Regex("""(\d{3,4})p?""")

    fun props(doc: Document): JsonNode? {
        val script = doc.selectFirst("script[data-page=app]") ?: return null
        val raw = script.data().ifBlank { script.html() }.trim().ifBlank { return null }
        return runCatching { mapper.readTree(raw).path("props") }.getOrNull()
    }

    /** Page settings the encrypted API needs: key namespace and cookie prefix. */
    fun keyNamespace(doc: Document): String = doc.selectFirst("html")?.attr("data-key-namespace")?.ifBlank { null } ?: "web-anime"
    fun cookiePrefix(doc: Document): String = doc.selectFirst("html")?.attr("data-cookie-prefix")?.ifBlank { null } ?: "app"

    private fun JsonNode.str(field: String): String? = path(field).takeIf { it.isTextual || it.isNumber }?.asText()?.trim()?.ifBlank { null }

    fun abs(base: String, href: String?): String = when {
        href.isNullOrBlank() -> ""
        href.startsWith("http") -> href
        else -> base.trimEnd('/') + "/" + href.trimStart('/')
    }

    fun origin(url: String, fallback: String): String =
        runCatching { URI(url).let { u -> if (u.scheme != null && u.host != null) "${u.scheme}://${u.host}" else fallback } }
            .getOrDefault(fallback)

    /** Prefers `props.episode.slug`, falling back to the last path segment of [episodeUrl]. */
    fun episodeSlug(props: JsonNode?, episodeUrl: String): String {
        props?.path("episode")?.str("slug")?.trim('/')?.takeIf { it.isNotBlank() }?.let { return it }
        val path = runCatching { URI(episodeUrl.trim()).path }.getOrNull() ?: episodeUrl.substringBefore('?').substringBefore('#')
        return path.trimEnd('/').substringAfterLast('/').trim('/')
    }

    /** Finds the XSRF token cookie matching [prefix]-xsrf, falling back to any *-xsrf or XSRF-TOKEN cookie. */
    fun findXsrf(cookies: Map<String, String>, prefix: String): String? {
        val raw = cookies["$prefix-xsrf"]
            ?: cookies.entries.firstOrNull { it.key.endsWith("-xsrf") || it.key == "XSRF-TOKEN" }?.value
            ?: return null
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw).ifBlank { null }
    }

    fun isIpLockedGoogleVideo(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        if (!host.contains("googlevideo.com")) return false
        val query = uri.rawQuery.orEmpty()
        return query.split('&').any { param ->
            val key = param.substringBefore('=')
            val value = param.substringAfter('=', "")
            key == "ip" && value.isNotBlank()
        }
    }

    private fun qualityScore(label: String): Int =
        qualityRegex.find(label.lowercase())?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun hostPriority(host: String): Int = when (host.trim().lowercase()) {
        "gofile" -> 0
        "pixeldrain" -> 1
        "nova" -> 2
        "filelions" -> 3
        "mp4upload" -> 4
        "doodstream" -> 5
        else -> 6
    }

    private val episodeSlugSuffix = Regex("(?i)-episode-\\d+.*$")

    fun cards(base: String, list: JsonNode?): List<Card> = list?.mapNotNull { c ->
        val title = TextClean.cleanText(c.str("title")).ifBlank { return@mapNotNull null }
        val animeHref = c.str("animeHref")
        val href = c.str("href")
        val rawSlug = c.str("animeSlug")?.trim('/')
            ?: c.str("slug")?.trim('/')?.replace(episodeSlugSuffix, "")?.ifBlank { null }
        // Latest-episode cards link to the episode; prefer the series page URL when available.
        val url = when {
            !animeHref.isNullOrBlank() -> abs(base, animeHref)
            href != null && href.startsWith("/anime/") -> abs(base, href)
            rawSlug != null -> abs(base, "/anime/$rawSlug")
            else -> abs(base, href)
        }.ifBlank { return@mapNotNull null }
        val episode = c.path("episode").takeIf { it.isNumber }?.asInt()
            ?: c.path("episodes").path("released").takeIf { it.isNumber }?.asInt()
        Card(title, url, c.str("poster") ?: c.str("thumbnail"), episode?.let { "Episode $it" })
    }?.distinctBy { it.url } ?: emptyList()

    /** Recovers a canonical series URL from search results when an ongoing card's `/anime/<slug>` page has no data. */
    fun matchSearchUrl(base: String, json: String, targetSlug: String): String? {
        val list = runCatching { mapper.readTree(json).path("anime") }.getOrNull() ?: return null
        val want = targetSlug.lowercase().replace(episodeSlugSuffix, "").trim('/')
        val cards = cards(base, list)
        if (cards.isEmpty()) return null
        return cards.firstOrNull { it.url.trimEnd('/').substringAfterLast('/').lowercase() == want }?.url
            ?: cards.firstOrNull { want.isNotBlank() && it.url.lowercase().contains(want) }?.url
            ?: cards.firstOrNull()?.url
    }

    /** HTML fallback when an Inertia page has no `props.anime` payload. */
    fun detailFromHtml(base: String, doc: Document): KuroDetail? {
        val title = TextClean.cleanTitle(
            doc.selectFirst("h1.entry-title, .infox h1, main h1, h1")?.text()
                ?: doc.selectFirst("meta[property=og:title]")?.attr("content"),
        ).ifBlank { return null }
        val episodes = doc.select("a[href*='-episode-']").mapNotNull { a ->
            val href = abs(base, a.attr("href")).ifBlank { return@mapNotNull null }
            val num = Regex("(?i)-episode-(\\d+)").find(href)?.groupValues?.get(1)?.toIntOrNull()
            val name = TextClean.cleanEpisodeTitle(a.text(), title, num).ifBlank { num?.let { "Episode $it" } ?: return@mapNotNull null }
            Ep(name, href, num)
        }.distinctBy { it.url }.sortedWith(compareBy(nullsLast()) { it.number })
        if (episodes.isEmpty()) return null
        val poster = TextClean.extractImgSrc(doc.selectFirst("div.thumb img, .poster img, main img"))
            ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { null }
        val synopsis = doc.select("div.entry-content p, div.sinopsis p, main p")
            .map { TextClean.cleanText(it.text()) }.firstOrNull { it.length > 30 }
        return KuroDetail(title, poster, synopsis, null, null, emptyList(), null, episodes)
    }

    /** Home sections: `latest` uses `latest.all`, the others are plain lists. */
    fun homeSection(base: String, props: JsonNode?, key: String): List<Card> {
        val node = props?.path(key) ?: return emptyList()
        return cards(base, if (node.isObject) node.path("all") else node)
    }

    fun search(base: String, json: String): List<Card> = cards(base, mapper.readTree(json).path("anime"))

    fun detail(base: String, props: JsonNode?): KuroDetail? {
        val anime = props?.path("anime")?.takeIf { it.isObject } ?: return null
        val title = TextClean.cleanTitle(anime.str("title"))
        val episodes = props.path("episodes").mapNotNull { e ->
            val url = abs(base, e.str("href")).ifBlank { return@mapNotNull null }
            val number = e.path("number").takeIf { it.isNumber }?.asDouble()?.takeIf { it % 1.0 == 0.0 }?.toInt()
            Ep(TextClean.cleanEpisodeTitle(e.str("title"), title, number).ifBlank { "Episode ${e.str("number")}" }, url, number)
        }.distinctBy { it.url }.sortedWith(compareBy(nullsLast()) { it.number })
        val score = anime.str("score")?.takeIf { it != "0" }
        return KuroDetail(
            title,
            anime.str("poster") ?: anime.str("banner"),
            TextClean.cleanText(anime.str("description")).ifBlank { null },
            anime.str("type"),
            anime.str("status"),
            anime.path("genres").mapNotNull { it.str("label") },
            score,
            episodes,
        )
    }

    fun stream(json: String): KuroStream {
        val node = mapper.readTree(json)
        val isWaiting = node.path("isWaiting").asBoolean(false)
        val rawHls = node.str("url")?.takeIf { !isWaiting && it.startsWith("http") }
        val vipLabel = TextClean.cleanText(node.path("player").str("vipLabel")).ifBlank { "Kuronime VIP" }
        val embeds = node.path("embeds").mapNotNull { emb ->
            val rawUrl = emb.str("url") ?: emb.str("src") ?: return@mapNotNull null
            val name = TextClean.cleanText(emb.str("label") ?: emb.str("name")).ifBlank { "Kuronime Player" }
            KuroEmbed(name, rawUrl)
        }
        val mirrors = node.path("mirrors").mapNotNull { m ->
            val host = m.str("host") ?: return@mapNotNull null
            val bestLabel = m.path("sources")
                .mapNotNull { it.str("label") }
                .maxByOrNull { qualityScore(it) }
                ?: return@mapNotNull null
            val name = TextClean.cleanText(m.str("name")).ifBlank { host }
            KuroMirror(host, name, bestLabel, m.path("isOnTop").asBoolean(false))
        }
        val downloads = node.path("downloads").flatMap { group ->
            val label = group.str("label") ?: return@flatMap emptyList()
            group.path("links").mapNotNull { l ->
                val host = l.str("host") ?: return@mapNotNull null
                val name = TextClean.cleanText(l.str("name")).ifBlank { host }
                KuroDownload(label, host, name)
            }
        }
        val bloggerNode = node.path("blogger")
        val blogger = bloggerNode.takeIf { it.isObject }?.str("endpoint")?.let { endpoint ->
            val label = TextClean.cleanText(bloggerNode.str("label")).ifBlank { "Blogger" }
            KuroBlogger(label, endpoint, bloggerNode.path("isEngine").asBoolean(false))
        }
        return KuroStream(rawHls, downloads, vipLabel, embeds, mirrors, blogger)
    }

    fun bloggerSources(json: String, baseLabel: String): List<KuroEmbed> {
        val node = mapper.readTree(json)
        if (!node.path("success").asBoolean(false)) return emptyList()
        return node.path("sources").mapNotNull { src ->
            val link = src.str("link")?.takeIf { it.startsWith("http") && !isIpLockedGoogleVideo(it) }
                ?: return@mapNotNull null
            val q = TextClean.cleanText(src.str("label")).ifBlank { null }
            val name = if (q != null) "$baseLabel ($q)" else baseLabel
            KuroEmbed(name, link)
        }
    }

    /**
     * Orders `/mirror` calls to fit Kuronime's ~15-request rate-limit window:
     * 1. One embed per streaming mirror (pinned mirrors first, then host priority).
     * 2. Downloads round-robined across quality tiers (highest quality first) and host priority.
     */
    fun planMirrorJobs(
        mirrors: List<KuroMirror>,
        downloads: List<KuroDownload>,
        maxCalls: Int = 15,
    ): List<KuroMirrorJob> {
        if (maxCalls <= 0) return emptyList()
        val jobs = mutableListOf<KuroMirrorJob>()

        val sortedMirrors = mirrors.sortedWith(
            compareByDescending<KuroMirror> { it.isOnTop }.thenBy { hostPriority(it.host) },
        )
        for (m in sortedMirrors) {
            if (jobs.size >= maxCalls) break
            jobs += KuroMirrorJob("embed", m.host, m.name, m.label)
        }

        val groups = downloads
            .groupBy { it.label }
            .entries
            .sortedByDescending { qualityScore(it.key) }
            .map { (label, links) -> label to links.sortedBy { hostPriority(it.host) } }
        val maxLinks = groups.maxOfOrNull { it.second.size } ?: 0
        for (rank in 0 until maxLinks) {
            if (jobs.size >= maxCalls) break
            for ((label, links) in groups) {
                if (jobs.size >= maxCalls) break
                val link = links.getOrNull(rank) ?: continue
                jobs += KuroMirrorJob("download", link.host, link.name, label)
            }
        }
        return jobs
    }

    fun mirrorUrl(json: String): String? =
        mapper.readTree(json).str("url")?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
}
