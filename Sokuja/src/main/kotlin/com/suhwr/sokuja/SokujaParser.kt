package com.suhwr.sokuja

import com.suhwr.kanal.TextClean
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.jsoup.nodes.Document
import java.net.URI
import java.net.URLEncoder

data class AnimeItem(val title: String, val url: String, val poster: String?, val episodeLabel: String?)
data class EpisodeItem(val name: String, val url: String, val number: Int?)
data class AnimeDetail(
    val title: String,
    val poster: String?,
    val synopsis: String?,
    val type: String?,
    val status: String?,
    val genres: List<String>,
    val score: String?,
    val episodes: List<EpisodeItem>,
)

@JsonIgnoreProperties(ignoreUnknown = true)
data class SearchApiItem(val slug: String? = null, val title: String? = null, val thumbnailUrl: String? = null, val coverUrl: String? = null)

@JsonIgnoreProperties(ignoreUnknown = true)
data class SearchApi(val results: List<SearchApiItem> = emptyList())

@JsonIgnoreProperties(ignoreUnknown = true)
data class Mirror(val serverName: String? = null, val embedUrl: String? = null, val embedType: String? = null, val quality: String? = null) {
    val isDirect: Boolean
        get() {
            val t = embedType.orEmpty().lowercase()
            val u = embedUrl.orEmpty().lowercase()
            return t == "mp4" || t == "mkv" || u.endsWith(".mp4") || u.endsWith(".mkv") || "storages.sokuja" in u
        }
}

@JsonIgnoreProperties(ignoreUnknown = true)
data class MirrorsApi(val mirrors: List<Mirror> = emptyList())

object SokujaParser {
    private val mapper = jacksonObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
    private val epSlug = Regex("(?i)-episode-([0-9]+(?:\\.[0-9]+)?)")
    private val rscEpisode = Regex("""\\"slug\\":\\"([^"\\]+)\\",\\"title\\":\\"((?:[^"\\]|\\+.)*?)\\",\\"episodeNumber\\":([0-9]+(?:\.[0-9]+)?)""")
    private val episodeId = Regex("(?i)episodeId[^\\d]+(\\d+)")
    private val scoreJson = Regex("(?i)\"ratingValue\"\\s*:\\s*([0-9.]+)")
    private val badAnimeHref = Regex("(?i)list-mode|type=|status=|jadwal|genre")
    private const val RSC_KEY = "\\\"episodes\\\":["

    fun searchApiUrl(base: String, query: String) = "$base/api/search?q=${URLEncoder.encode(query.trim(), "UTF-8")}"
    fun mirrorsApiUrl(base: String, id: String) = "$base/api/video-mirrors/?e=$id"

    fun resolve(base: String, ref: String?): String {
        val r = ref?.trim().orEmpty()
        if (r.isEmpty()) return ""
        if (r.startsWith("//")) return "https:$r"
        return runCatching { URI(base).resolve(r).toString() }.getOrDefault(r)
    }

    /** Unwraps the original image URL from a `_next/image?url=...` URL. */
    fun cleanImg(base: String, raw: String?): String? {
        val r = raw?.trim().orEmpty()
        if (r.isEmpty()) return null
        if ("_next/image" in r && "url=" in r) {
            val q = r.substringAfter("url=").substringBefore("&")
            return resolve(base, java.net.URLDecoder.decode(q, "UTF-8"))
        }
        return resolve(base, r)
    }

    /** Anime page URL from an episode slug: `/x-episode-3-subtitle-indonesia/` → `/anime/x-subtitle-indonesia/`. */
    fun animeUrlFromEpisode(base: String, episodeUrl: String): String {
        val slug = episodeUrl.trimEnd('/').substringAfterLast('/').replace(epSlug, "")
        return "$base/anime/$slug/"
    }

    fun parseSearchJson(base: String, json: String): List<AnimeItem> =
        mapper.readValue<SearchApi>(json).results.mapNotNull { it ->
            val slug = it.slug?.trim('/', ' ').orEmpty()
            val title = TextClean.cleanText(it.title)
            if (slug.isEmpty() || title.isEmpty()) null
            else AnimeItem(title, "$base/anime/$slug/", cleanImg(base, it.thumbnailUrl?.ifBlank { null } ?: it.coverUrl), null)
        }.distinctBy { it.url }

    fun parseLatest(base: String, doc: Document): List<AnimeItem> =
        doc.select("a.group, a[href*='-episode-']").mapNotNull { a ->
            val href = a.attr("href")
            if ("-episode-" !in href || "page=" in href.lowercase()) return@mapNotNull null
            val title = TextClean.cleanText(a.selectFirst("h3")?.text())
                .ifBlank { TextClean.cleanText(a.selectFirst("img")?.attr("alt")) }
                .ifBlank { return@mapNotNull null }
            val ep = epSlug.find(href)?.groupValues?.get(1)?.let { "Episode $it" }
            AnimeItem(TextClean.cleanTitle(title), animeUrlFromEpisode(base, resolve(base, href)),
                cleanImg(base, TextClean.extractImgSrc(a.selectFirst("img"))), ep)
        }.distinctBy { it.url }

    /** Series cards on the `/anime/` catalog pages. */
    fun parseList(base: String, doc: Document): List<AnimeItem> =
        doc.select("a[href*='/anime/']").mapNotNull { a ->
            val href = a.attr("href")
            if (badAnimeHref.containsMatchIn(href)) return@mapNotNull null
            val title = TextClean.cleanTitle(a.selectFirst("h3")?.text()).ifBlank { return@mapNotNull null }
            AnimeItem(title, resolve(base, href), cleanImg(base, TextClean.extractImgSrc(a.selectFirst("img"))), null)
        }.distinctBy { it.url }

    fun hasNextList(doc: Document, page: Int): Boolean = doc.select("a[href*='page=${page + 1}']").isNotEmpty()

    /** Link to the series page from an episode page. */
    fun seriesLink(base: String, doc: Document): String? =
        doc.select("a[href*='/anime/']").map { it.attr("href") }.firstOrNull { !badAnimeHref.containsMatchIn(it) }
            ?.let { resolve(base, it) }

    private fun toEpisodeNumber(s: String?): Int? =
        s?.toDoubleOrNull()?.let { if (it % 1.0 == 0.0) it.toInt() else null }

    fun parseDetail(base: String, doc: Document): AnimeDetail {
        val title = TextClean.cleanTitle(doc.selectFirst("h1")?.text())
            .ifBlank { TextClean.cleanTitle(doc.selectFirst("meta[property=og:title]")?.attr("content")) }
        val poster = cleanImg(base, TextClean.extractImgSrc(doc.selectFirst("div.relative img, .poster img, div.thumb img")))
            ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { null }
        val synopsis = doc.select("div.prose p, div.prose, p.leading-relaxed, div.text-gray-300 p")
            .map { TextClean.cleanText(it.text()) }.firstOrNull { it.length > 20 }
        val html = doc.html()
        val score = scoreJson.find(html)?.groupValues?.get(1)
        val genres = doc.select("a[href*='/genre/']").map { TextClean.cleanText(it.text()) }.filter { it.isNotBlank() }.distinct()
        var status: String? = null
        var type: String? = null
        doc.select("div.flex.gap-3, dl div").forEach { d ->
            val label = d.selectFirst("dt")?.text().orEmpty().lowercase()
            val v = TextClean.cleanText(d.selectFirst("dd")?.text()).ifBlank { return@forEach }
            if ("status" in label && status == null) status = v
            else if (("tipe" in label || "type" in label) && type == null) type = v
        }

        var episodes = parseRscEpisodes(base, doc, title)
        if (episodes.isEmpty()) {
            episodes = doc.select("a[href*='-episode-']").filter { it.closest("#komentar") == null }.map { a ->
                val num = toEpisodeNumber(epSlug.find(a.attr("href"))?.groupValues?.get(1))
                val raw = a.selectFirst("span")?.text() ?: a.text()
                EpisodeItem(TextClean.cleanEpisodeTitle(raw, title, num).ifBlank { TextClean.cleanText(raw) }, resolve(base, a.attr("href")), num)
            }
        }
        episodes = episodes.distinctBy { it.url }.reversed().sortedWith(compareBy(nullsLast()) { it.number })
        return AnimeDetail(title, poster, synopsis, type, status, genres, score, episodes)
    }

    private fun parseRscEpisodes(base: String, doc: Document, animeTitle: String): List<EpisodeItem> {
        for (script in doc.select("script")) {
            val txt = script.data()
            val idx = txt.indexOf(RSC_KEY)
            if (idx < 0) continue
            var arr = txt.substring(idx + RSC_KEY.length - 1)
            var depth = 0
            for (i in arr.indices) {
                if (arr[i] == '[') depth++
                if (arr[i] == ']' && --depth == 0) { arr = arr.substring(0, i + 1); break }
            }
            val eps = rscEpisode.findAll(arr).map { m ->
                val (slug, rawTitle, num) = m.destructured
                val n = toEpisodeNumber(num)
                EpisodeItem(TextClean.cleanEpisodeTitle(rawTitle, animeTitle, n).ifBlank { "Episode $num" }, "$base/$slug/", n)
            }.toList()
            if (eps.isNotEmpty()) return eps
        }
        return emptyList()
    }

    fun parseEpisodeId(doc: Document): String? = episodeId.find(doc.html())?.groupValues?.get(1)

    fun parseMirrors(json: String): List<Mirror> =
        mapper.readValue<MirrorsApi>(json).mirrors.filter { !it.embedUrl.isNullOrBlank() }

    /** Player iframes (ads skipped) plus download links to hosts with built-in extractors. */
    fun parsePageLinks(base: String, doc: Document): List<String> {
        val frames = doc.select("iframe[src], embed[src]").map { it.attr("src") }
            .filter { it.isNotBlank() && "ads" !in it && "banner" !in it }
        val dl = doc.select(
            "a[href*='drive.google'], a[href*='mediafire'], a[href*='mega.nz'], a[href*='pixeldrain'], " +
                "a[href*='gofile'], a[href*='krakenfiles'], a[href*='acefile'], a[href*='filedon'], " +
                "a[href*='mp4upload'], a[href*='yourupload'], a[href*='streamtape'], a[href*='mixdrop'], a[href*='dood']",
        )
            .map { it.attr("href") }
            .filter { it.isNotBlank() && it != "#" && "sokuja.id/x.php" !in it && "sokuja.id/blog" !in it }
        return (frames + dl).map { resolve(base, it) }.distinct()
    }
}
