package com.suhwr.kuramanime

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.suhwr.kanal.Card
import com.suhwr.kanal.Ep
import com.suhwr.kanal.Source
import com.suhwr.kanal.TextClean
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.security.SecureRandom

data class KuraDetail(
    val title: String,
    val poster: String?,
    val synopsis: String?,
    val type: String?,
    val status: String?,
    val genres: List<String>,
    val score: String?,
    val episodes: List<Ep>,
)

/** Values from the episode page that the player request needs. */
data class EpisodeTokens(val csrf: String, val kk: String, val checkEpUrl: String?, val authJsUrl: String?)

/** Keys from the per-episode `assets/js/<kk>.js` config. */
data class MixConfig(
    val authRoutePrefix: String,
    val authRoute: String,
    val authKey: String,
    val authToken: String,
    val pageTokenKey: String,
    val streamServerKey: String,
)

object KuramanimeParser {
    private val epNumber = Regex("/episode/(\\d+)")
    private val episodePath = Regex("/episode/[^/?#]*.*$")
    private val mapper = jacksonObjectMapper()
    private val tokenCharset = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    private val secureRandom = SecureRandom()

    /** Scheme + host from [url], falling back to [fallback] if parsing fails. */
    fun origin(url: String, fallback: String): String =
        runCatching { URI(url).let { u -> if (u.scheme != null && u.host != null) "${u.scheme}://${u.host}" else fallback } }
            .getOrDefault(fallback)

    private fun resolveUrl(origin: String?, raw: String): String =
        if (origin.isNullOrBlank() || raw.startsWith("http://") || raw.startsWith("https://")) raw
        else runCatching { URI("$origin/").resolve(raw).toString() }.getOrDefault(raw)

    fun randomRequestId(length: Int = 6): String =
        buildString(length) { repeat(length) { append(tokenCharset[secureRandom.nextInt(tokenCharset.length)]) } }

    /** Parses the dynamic page token from either JSON (`{"token":"..."}`) or plain quoted text. */
    fun pageToken(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val jsonToken = runCatching {
            val node = mapper.readTree(trimmed)
            if (node.isObject) node.path("token").takeIf { it.isTextual }?.asText()?.trim()?.ifBlank { null } else null
        }.getOrNull()
        if (jsonToken != null) return jsonToken
        return trimmed.trim('"', '\'', ' ').ifBlank { null }
    }

    /** Parses the check-episode page number, defaulting to `"1"` when missing or non-numeric. */
    fun pageNumber(raw: String?): String {
        val trimmed = raw?.trim()?.ifBlank { null } ?: return "1"
        val parsed = runCatching {
            val node = mapper.readTree(trimmed)
            when {
                node.isIntegralNumber -> node.asText()
                node.isTextual -> node.asText().trim()
                else -> trimmed.trim('"', '\'', ' ')
            }
        }.getOrDefault(trimmed.trim('"', '\'', ' '))
        return if (parsed.toIntOrNull() != null) parsed else "1"
    }

    /** True when the player HTML reports a token/load error. */
    fun isTokenError(html: String): Boolean {
        val doc = Jsoup.parse(html)
        val errEl = doc.selectFirst("#tokenErrorText")
        if (errEl != null) {
            val style = errEl.attr("style").lowercase().replace(" ", "")
            if ("display:none" !in style) return true
        }
        return doc.selectFirst("#animeVideoPlayer")?.text()?.contains("Terjadi kesalahan saat mengambil video") == true
    }
    
    /** Series page URL from a card or episode URL (`/anime/<id>/<slug>/episode/<n>` -> `/anime/<id>/<slug>`). */
    fun animeUrl(url: String): String = url.replace(episodePath, "").trimEnd('/')

    private fun bg(el: org.jsoup.nodes.Element?): String? =
        el?.attr("data-setbg")?.ifBlank { null } ?: TextClean.extractImgSrc(el?.selectFirst("img"))

    fun cards(doc: Document): List<Card> = doc.select("div.product__item").mapNotNull { item ->
        // Ongoing cards link to the latest episode; the series page is what CloudStream loads.
        val url = item.selectFirst("a[href]")?.absUrl("href")?.ifBlank { null }?.let { animeUrl(it) } ?: return@mapNotNull null
        val title = TextClean.cleanTitle(item.selectFirst(".product__item__text h5 a, .product__item__text h5")?.text())
            .ifBlank { return@mapNotNull null }
        val label = TextClean.cleanText(item.selectFirst(".product__item__pic .ep")?.text()).ifBlank { null }
        Card(title, url, bg(item.selectFirst(".product__item__pic")), label)
    }.distinctBy { it.url }

    fun hasNext(doc: Document): Boolean = doc.select(".product__pagination a.current-page ~ a.page__link").isNotEmpty()

    fun detail(doc: Document): KuraDetail {
        val title = TextClean.cleanTitle(doc.selectFirst(".anime__details__title h3")?.text())
        val fields = doc.select(".anime__details__text ul li").associate { li ->
            TextClean.cleanText(li.selectFirst(".col-3 span, .col-3")?.text()).lowercase().trimEnd(':') to
                TextClean.cleanText(li.selectFirst(".col-9")?.text())
        }
        fun field(vararg keys: String) = keys.firstNotNullOfOrNull { k -> fields.entries.firstOrNull { it.key.startsWith(k) }?.value?.ifBlank { null } }
        val episodes = episodes(doc)
        return KuraDetail(
            title,
            bg(doc.selectFirst(".anime__details__pic")),
            TextClean.cleanText(doc.selectFirst("#synopsisField")?.text()).ifBlank { null },
            field("tipe", "type"),
            field("status"),
            doc.select(".anime__details__text a[href*='/properties/genre/']").map { TextClean.cleanText(it.text()).trimEnd(',') }.filter { it.isNotBlank() }.distinct(),
            field("skor", "score")?.let { Regex("\\d+(?:\\.\\d+)?").find(it)?.value },
            episodes,
        )
    }

    /**
     * Episodes from the list popover. It shows one page of about 13 episodes, plus "first" and "latest"
     * shortcuts; when there are more pages, every number between first and latest is listed using the same
     * URL pattern, which saves fetching each page.
     */
    fun episodes(doc: Document): List<Ep> {
        val list = doc.selectFirst("#episodeLists")?.attr("data-content").orEmpty()
        val popover = Jsoup.parse(list, doc.location())
        val anchors = popover.select("a[href*='/episode/']").mapNotNull { a ->
            val url = a.absUrl("href").ifBlank { a.attr("href") }.ifBlank { return@mapNotNull null }
            val number = epNumber.find(url)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            number to url
        }.distinctBy { it.second }
        val paged = popover.selectFirst("a.page__link__episode") != null
        val numbered = if (paged && anchors.isNotEmpty()) {
            val first = anchors.minOf { it.first }
            val latest = anchors.maxOf { it.first }
            val sample = anchors.first().second
            (first..latest).map { n -> n to sample.replace(epNumber, "/episode/$n") }
        } else anchors
        return numbered.distinctBy { it.second }.sortedBy { it.first }.map { (n, url) -> Ep("Episode $n", url, n) }
    }

    fun tokens(doc: Document): EpisodeTokens? {
        val kk = doc.selectFirst("[data-kk]")?.attr("data-kk")?.ifBlank { null } ?: return null
        return EpisodeTokens(
            doc.selectFirst("meta[name=csrf-token]")?.attr("content").orEmpty(),
            kk,
            doc.selectFirst("#checkEp")?.attr("value")?.ifBlank { null },
            doc.selectFirst("#tokenAuthJs")?.attr("value")?.ifBlank { null },
        )
    }

    private fun mix(js: String, key: String) = Regex("MIX_$key\\s*:\\s*['\"]([^'\"]+)['\"]").find(js)?.groupValues?.get(1)

    fun mixConfig(js: String): MixConfig? = MixConfig(
        mix(js, "PREFIX_AUTH_ROUTE_PARAM").orEmpty(),
        mix(js, "AUTH_ROUTE_PARAM") ?: return null,
        mix(js, "AUTH_KEY") ?: return null,
        mix(js, "AUTH_TOKEN") ?: return null,
        mix(js, "PAGE_TOKEN_KEY") ?: return null,
        mix(js, "STREAM_SERVER_KEY") ?: "C2XAPerzX1BM7V9",
    )

    /** Removes the anti-tamper calls from the token script so it runs outside a browser. */
    fun untamper(js: String): String = js
        .replace(Regex("_0x951099\\[_0x23ee6d\\([^)]+\\)\\]\\(_0x3466cf\\);"), ";")
        .replace(Regex("_0x951099\\[_0x3165e8\\([^)]+\\)\\]\\(_0x3a2baa\\),"), ";")

    /** Video sources and download links from the player response, with their resolutions. */
    fun player(html: String, origin: String? = null): Pair<List<Source>, List<Source>> {
        val doc = Jsoup.parse(html)
        val streams = doc.select("video#player source[src]").map { s ->
            Source(resolveUrl(origin, s.attr("src")), s.attr("size").ifBlank { null }?.let { "${it}p" })
        } + listOfNotNull(doc.selectFirst("video#player")?.attr("data-hls-src")?.ifBlank { null }?.let { Source(resolveUrl(origin, it), null) }) +
            doc.select("#animeVideoPlayer iframe[src], .video-content iframe[src]").map { Source(resolveUrl(origin, it.attr("src")), null) }
        val downloads = doc.select("#animeDownloadLink h6").flatMap { h6 ->
            val label = TextClean.cleanText(h6.text())
            val links = mutableListOf<Source>()
            var el: Element? = h6.nextElementSibling()
            while (el != null && el.tagName() != "h6") {
                val anchors: List<Element> = if (el.`is`("a[href]")) listOf(el) else el.select("a[href]").toList()
                anchors.forEach { a: Element -> links += Source(resolveUrl(origin, a.attr("href")), label) }
                el = el.nextElementSibling()
            }
            links
        }
        return streams.filter { it.url.startsWith("http") } to downloads.filter { it.url.startsWith("http") }.distinctBy { it.url }
    }
}
