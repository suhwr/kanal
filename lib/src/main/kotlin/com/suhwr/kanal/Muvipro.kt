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

    private fun resolveOrNull(base: String, raw: String?): String? {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val abs = Theme.abs(base, clean)
        return abs.ifBlank { null }
    }

    fun cards(doc: Document, base: String): List<MuviproCard> {
        val mainItems = doc.select("main article.item, #main article.item")
        val items = if (mainItems.isNotEmpty()) mainItems else doc.select("article.item")
        return items.mapNotNull { el ->
            val titleLink = el.selectFirst(".entry-title a[href]")
            val thumbLink = el.selectFirst(".content-thumbnail a[href]")
            val anyLink = titleLink ?: thumbLink ?: el.selectFirst("a[href]") ?: return@mapNotNull null
            val url = Theme.abs(base, anyLink.attr("href")).ifBlank { return@mapNotNull null }
            val t1 = if (titleLink != null) titleLink.text().trim() else ""
            val t2 = if (t1.isNotEmpty()) t1 else if (thumbLink != null) thumbLink.attr("title").replace(permalinkPrefix, "").trim() else ""
            val rawTitle = if (t2.isNotEmpty()) t2 else anyLink.attr("title").replace(permalinkPrefix, "").trim()
            val title = TextClean.cleanTitle(rawTitle).ifBlank { return@mapNotNull null }
            val img = el.selectFirst("img")
            val poster = resolveOrNull(base, TextClean.extractImgSrc(img))
            val qualityEl = el.selectFirst(".gmr-quality-item")
            val qualityText = if (qualityEl != null) TextClean.cleanText(qualityEl.text()) else ""
            val quality = qualityText.ifBlank { null }
            val ratingEl = el.selectFirst(".gmr-rating-item")
            val ratingRaw = if (ratingEl != null) ratingEl.text() else ""
            val rating = floatRegex.find(ratingRaw)?.value?.replace(',', '.')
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
        val ogTitleEl = doc.selectFirst("meta[property=og:title]")
        val rawTitleSrc = if (h1 != null) h1.text() else if (ogTitleEl != null) ogTitleEl.attr("content") else ""
        val rawTitle = TextClean.cleanTitle(rawTitleSrc)
        val titleYear = titleYearSuffix.find(rawTitle)?.groupValues?.get(1)?.toIntOrNull()
        val title = rawTitle.ifBlank { "Untitled" }

        val posterEl = doc.selectFirst(".gmr-movie-data img, .gmr-movie-on img")
        val ogImageEl = doc.selectFirst("meta[property=og:image]")
        val poster = resolveOrNull(base, TextClean.extractImgSrc(posterEl))
            ?: resolveOrNull(base, if (ogImageEl != null) ogImageEl.attr("content") else null)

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

        val yearLinkEl = doc.selectFirst(".gmr-moviedata a[href*='/year/']")
        val yearFromLink = if (yearLinkEl != null) yearRegex.find(yearLinkEl.text())?.groupValues?.get(1)?.toIntOrNull() else null
        val yearDataEl = doc.select(".gmr-moviedata").firstOrNull {
            val low = it.text().lowercase()
            "tahun" in low || "year" in low
        }
        val yearFromData = if (yearDataEl != null) yearRegex.find(yearDataEl.text())?.groupValues?.get(1)?.toIntOrNull() else null
        val year = yearFromLink ?: yearFromData ?: titleYear

        val ratingValEl = doc.selectFirst("span[itemprop=ratingValue]")
        val metaRatingEl = doc.selectFirst(".gmr-meta-rating")
        val ratingText = if (ratingValEl != null) ratingValEl.text() else if (metaRatingEl != null) metaRatingEl.text() else ""
        val scoreCandidate = if (ratingText.isBlank()) {
            null
        } else {
            val avg = ratingAverage.find(ratingText)?.groupValues?.get(1)
            if (avg != null) avg.replace(',', '.')
            else if ("tidak ada voting" in ratingText.lowercase()) null
            else floatRegex.find(ratingText)?.value?.replace(',', '.')
        }
        val scoreNum = scoreCandidate?.toDoubleOrNull()
        val score = if (scoreNum != null && scoreNum > 0.0 && scoreNum <= 10.0) scoreCandidate else null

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

    /** Parent `/tv/` series URL linked from an `/eps/` page's `.gmr-listseries` list. */
    fun seriesUrl(doc: Document, base: String, currentUrl: String): String? {
        val current = currentUrl.trimEnd('/')
        for (a in doc.select(".gmr-listseries a[href]")) {
            val abs = Theme.abs(base, a.attr("href"))
            if (abs.isBlank()) continue
            if ("/tv/" in abs && abs.trimEnd('/') != current) return abs
        }
        return null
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
        val rawSrc = listOf("src", "data-src", "data-litespeed-src")
            .map { f.attr(it).trim() }
            .firstOrNull { it.isNotBlank() && !badIframe.containsMatchIn(it) }
            ?: return@mapNotNull null
        val abs = Theme.abs(base, rawSrc)
        if (abs.startsWith("http")) abs else null
    }.distinct()

    /** Inline video iframes on a movie or episode page (skips YouTube trailers and ads). */
    fun iframes(doc: Document, base: String): List<String> =
        extractIframes(doc.select(".gmr-embed-responsive iframe, .player-wrap iframe, #muvipro_player_content_id iframe"), base)

    /** Extracts video iframes from a Muvipro `admin-ajax.php` HTML fragment. */
    fun iframesFromHtml(html: String, base: String): List<String> =
        extractIframes(Jsoup.parseBodyFragment(html, base).select("iframe"), base)
}
