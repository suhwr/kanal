package com.suhwr.kanal

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

data class MuviproCard(
    val title: String,
    val url: String,
    val poster: String?,
    val isTv: Boolean,
    val quality: String?,
    val rating: String?,
)

data class MuviproEp(
    val name: String,
    val url: String,
    val season: Int,
    val episode: Int,
)

data class MuviproDetail(
    val title: String,
    val poster: String?,
    val synopsis: String?,
    val genres: List<String>,
    val year: Int?,
    val score: String?,
    val isTv: Boolean,
    val episodes: List<MuviproEp>,
)

/** Parser for WordPress Muvipro movie/series sites (Rebahin, Layarkaca21, Idlix). */
object Muvipro {
    private val permalinkPrefix = Regex("""(?i)^permalink\s+(?:to|ke)\s*:\s*""")
    private val yearRegex = Regex("""\b((?:19|20)\d{2})\b""")
    private val titleYearSuffix = Regex("""\s*\(((?:19|20)\d{2})\)\s*$""")
    private val floatRegex = Regex("""\d+(?:[.,]\d+)?""")
    private val seasonEpUrl = Regex("""(?i)season[-_]?(\d+)[-_]?episode[-_]?(\d+)""")
    private val seasonEpText = Regex("""(?i)\bS(\d+)\s*E(?:ps?|pisode)?\s*(\d+)""")
    private val epOnlyText = Regex("""(?i)(?:eps?|episode)\s*(\d+)""")
    private val badIframe = Regex("""(?i)youtube\.com/embed|youtu\.be|about:blank|ads|banner|facebook|twitter|disqus|recaptcha|challenges\.cloudflare|doubleclick|googlesyndication|googletagmanager""")
    private val ratingAverage = Regex("""(?i)rata-rata\s*(\d+(?:[.,]\d+)?)""")

    fun cards(doc: Document, base: String): List<MuviproCard> {
        val mainItems = doc.select("main article.item, #main article.item")
        val items = if (mainItems.isNotEmpty()) mainItems else doc.select("article.item")
        return items.mapNotNull { el ->
            val titleLink = el.selectFirst(".entry-title a[href]")
            val thumbLink = el.selectFirst(".content-thumbnail a[href]")
            val anyLink = titleLink ?: thumbLink ?: el.selectFirst("a[href]") ?: return@mapNotNull null
            val url = Theme.abs(base, anyLink.attr("href")).ifBlank { return@mapNotNull null }
            val rawTitle = titleLink?.text()?.trim().orEmpty()
                .ifBlank { thumbLink?.attr("title")?.replace(permalinkPrefix, "")?.trim().orEmpty() }
                .ifBlank { anyLink.attr("title").replace(permalinkPrefix, "").trim() }
            val title = TextClean.cleanTitle(rawTitle).ifBlank { return@mapNotNull null }
            val img = el.selectFirst("img")
            val poster = TextClean.extractImgSrc(img)?.let { Theme.abs(base, it).ifBlank { null } }
            val quality = TextClean.cleanText(el.selectFirst(".gmr-quality-item")?.text()).ifBlank { null }
            val rating = el.selectFirst(".gmr-rating-item")?.text()?.let { floatRegex.find(it)?.value?.replace(',', '.') }
            val isTv = "/tv/" in url ||
                el.attr("itemtype").contains("TVSeries", ignoreCase = true) ||
                el.selectFirst(".gmr-numbeps") != null
            MuviproCard(title, url, poster, isTv, quality, rating)
        }.distinctBy { it.url }
    }

    fun hasNext(doc: Document): Boolean =
        doc.selectFirst("a.next.page-numbers, .pagination a.next, a[rel=next]") != null

    fun detail(doc: Document, base: String, pageUrl: String): MuviproDetail {
        val h1 = doc.selectFirst("h1.entry-title, h1")
        val ogTitle = doc.selectFirst("meta[property=og:title]")?.attr("content")
        val rawTitle = TextClean.cleanTitle(h1?.text() ?: ogTitle)
        val titleYear = titleYearSuffix.find(rawTitle)?.groupValues?.get(1)?.toIntOrNull()
        val title = rawTitle.ifBlank { "Untitled" }

        val posterEl = doc.selectFirst(".gmr-movie-data img, .gmr-movie-on img")
        val poster = TextClean.extractImgSrc(posterEl)?.let { Theme.abs(base, it).ifBlank { null } }
            ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.trim()?.let { Theme.abs(base, it).ifBlank { null } }

        val synopsis = doc.select(".entry-content p")
            .map { TextClean.cleanText(it.text()) }
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
            .ifBlank { null }

        val genreLinks = doc.select(".gmr-moviedata")
            .filter { el ->
                val text = el.text().lowercase()
                "genre" in text || el.selectFirst("a[href*='/category/'], a[href*='/genre/']") != null
            }
            .flatMap { el -> el.select("a[href]") }
            .filterNot { a ->
                val href = a.attr("href")
                "/author/" in href || "/year/" in href || "/country/" in href ||
                    "/quality/" in href || "/director/" in href || "/cast/" in href || "/network/" in href
            }
            .map { TextClean.cleanText(it.text()) }
            .filter { it.isNotBlank() }
            .distinct()

        val yearText = doc.selectFirst(".gmr-moviedata a[href*='/year/']")?.text()
        val year = yearText?.let { yearRegex.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            ?: doc.select(".gmr-moviedata").firstOrNull { "tahun" in it.text().lowercase() || "year" in it.text().lowercase() }
                ?.text()?.let { yearRegex.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            ?: titleYear

        val ratingText = doc.selectFirst("span[itemprop=ratingValue]")?.text()
            ?: doc.selectFirst(".gmr-meta-rating")?.text()
        val score = ratingText?.let { txt ->
            ratingAverage.find(txt)?.groupValues?.get(1)?.replace(',', '.')
                ?: if ("tidak ada voting" in txt.lowercase()) null else floatRegex.find(txt)?.value?.replace(',', '.')
        }?.takeIf { it.toDoubleOrNull()?.let { v -> v > 0.0 && v <= 10.0 } == true }

        val rawEps = doc.select(".gmr-listseries a[href]").mapNotNull { a ->
            val url = Theme.abs(base, a.attr("href")).ifBlank { return@mapNotNull null }
            val label = TextClean.cleanText(a.text())
            if (url.trimEnd('/') == pageUrl.trimEnd('/')) return@mapNotNull null
            if (label.contains("semua episode", ignoreCase = true) || label.contains("all episode", ignoreCase = true)) return@mapNotNull null
            if (label.contains("pilih episode", ignoreCase = true)) return@mapNotNull null
            val urlMatch = seasonEpUrl.find(url)
            val txtMatch = seasonEpText.find(label)
            val epMatch = epOnlyText.find(label)
            val season = urlMatch?.groupValues?.get(1)?.toIntOrNull()
                ?: txtMatch?.groupValues?.get(1)?.toIntOrNull()
                ?: 1
            val episode = urlMatch?.groupValues?.get(2)?.toIntOrNull()
                ?: txtMatch?.groupValues?.get(2)?.toIntOrNull()
                ?: epMatch?.groupValues?.get(1)?.toIntOrNull()
                ?: 0
            val name = label.ifBlank { "Episode $episode" }
            MuviproEp(name, url, season, episode)
        }.distinctBy { it.url }

        val epsOnly = rawEps.filter { "/eps/" in it.url }.ifEmpty { rawEps }
        val sortedEps = epsOnly.sortedWith(compareBy({ it.season }, { it.episode }, { it.url }))
        val isTv = (sortedEps.isNotEmpty() || "/tv/" in pageUrl) && "/eps/" !in pageUrl

        return MuviproDetail(title, poster, synopsis, genreLinks, year, score, isTv, sortedEps)
    }

    /** WordPress post id for AJAX player loading (`#muvipro_player_content_id[data-id]`). */
    fun playerPostId(doc: Document): String? {
        val el = doc.selectFirst("#muvipro_player_content_id") ?: return null
        return el.attr("data-id").trim().ifBlank { null }
    }

    /** Tab IDs (`p1`, `p2`, ...) declared inside `#muvipro_player_content_id`. */
    fun ajaxTabs(doc: Document): List<String> =
        doc.select("#muvipro_player_content_id .tab-content-ajax[id]")
            .map { it.attr("id").trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .ifEmpty { listOf("p1", "p2", "p3", "p4") }

    /** Alternate server page links (`.muvipro-player-tabs a[href]`) excluding in-page anchors and [currentUrl]. */
    fun playerTabUrls(doc: Document, base: String, currentUrl: String): List<String> =
        doc.select(".muvipro-player-tabs a[href]").mapNotNull { a ->
            val raw = a.attr("href").trim()
            if (raw.isEmpty() || raw.startsWith("#") || raw.startsWith("javascript:", ignoreCase = true)) return@mapNotNull null
            val abs = Theme.abs(base, raw).ifBlank { return@mapNotNull null }
            if (abs.trimEnd('/') == currentUrl.trimEnd('/')) null else abs
        }.distinct()

    private fun extractIframes(elements: List<Element>, base: String): List<String> = elements.mapNotNull { f ->
        listOf("src", "data-src", "data-litespeed-src")
            .map { f.attr(it).trim() }
            .firstOrNull { it.isNotBlank() && !badIframe.containsMatchIn(it) }
            ?.let { Theme.abs(base, it).takeIf { u -> u.startsWith("http") } }
    }.distinct()

    /** Inline video iframes on a movie or episode page (skips YouTube trailers and ads). */
    fun iframes(doc: Document, base: String): List<String> =
        extractIframes(doc.select(".gmr-embed-responsive iframe, .player-wrap iframe, #muvipro_player_content_id iframe"), base)

    /** Extracts video iframes from a Muvipro `admin-ajax.php` HTML fragment. */
    fun iframesFromHtml(html: String, base: String): List<String> =
        extractIframes(Jsoup.parseBodyFragment(html, base).select("iframe"), base)
}
