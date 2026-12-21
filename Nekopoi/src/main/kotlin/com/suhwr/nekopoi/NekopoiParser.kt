package com.suhwr.nekopoi

import com.suhwr.kanal.TextClean
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder

object NekopoiParser {
    private val bgUrl = Regex("""url\(\s*['"]?([^'")]+)['"]?\s*\)""")
    private val epNum = Regex("""(?i)(?:episode|ep)[\s-]*(\d+)""")
    private val subSuffix = Regex("""(?i)\s+(?:subtitle\s+indonesia|subtitle\s+indo|sub\s+indo)$""")
    private val ignoredIframe = Regex("""(?i)ads|chatango|disqus|facebook|twitter""")

    fun searchUrl(base: String, query: String): String =
        "$base/?s=${URLEncoder.encode(query, "UTF-8")}&post_type=anime"

    private fun Element.href(attr: String = "href"): String =
        absUrl(attr).ifBlank { attr(attr).trim().let { if (it.startsWith("//")) "https:$it" else it } }

    private fun extractBgUrl(el: Element?): String? {
        val style = el?.attr("style") ?: return null
        val url = bgUrl.find(style)?.groupValues?.get(1)?.trim()?.ifBlank { null } ?: return null
        return if (url.startsWith("//")) "https:$url" else url
    }

    private fun cleanPostTitle(raw: String?): String =
        TextClean.cleanText(raw).replace(subSuffix, "").trim(' ', '-', ':', '|')

    fun parseHentaiGrid(doc: Document): List<NekopoiItem> =
        doc.select(".nk-hentai-grid ul li").mapNotNull { li ->
            val a = li.selectFirst("a.nk-series-link") ?: li.selectFirst("a[href]") ?: return@mapNotNull null
            val url = a.href().ifBlank { return@mapNotNull null }
            val title = TextClean.cleanText(li.selectFirst(".title")?.text())
                .ifBlank { TextClean.cleanText(a.text()) }
                .ifBlank { return@mapNotNull null }
            val poster = extractBgUrl(li.selectFirst(".nk-hentai-thumb"))
                ?: TextClean.extractImgSrc(li.selectFirst("img"))
            NekopoiItem(title, url, poster)
        }.distinctBy { it.url }

    fun parseLatestEpisodes(doc: Document): List<NekopoiItem> {
        val container = doc.select(".nk-section-header")
            .firstOrNull { it.text().contains("Episode Terbaru", ignoreCase = true) }
            ?.nextElementSibling()
        val cards = container?.select(".nk-post-card") ?: doc.select(".nk-post-card")
        return cards.mapNotNull { card ->
            val a = card.selectFirst("h2 a") ?: return@mapNotNull null
            val url = a.href().ifBlank { return@mapNotNull null }
            val title = cleanPostTitle(a.text()).ifBlank { return@mapNotNull null }
            val poster = extractBgUrl(card.selectFirst(".nk-thumb-crop"))
                ?: TextClean.extractImgSrc(card.selectFirst("img"))
            NekopoiItem(title, url, poster)
        }.distinctBy { it.url }
    }

    fun parseSearchResults(doc: Document): List<NekopoiItem> =
        doc.select(".nk-search-results ul li a.nk-search-item").mapNotNull { a ->
            val url = a.href().ifBlank { return@mapNotNull null }
            val title = cleanPostTitle(a.selectFirst("h2")?.text()).ifBlank { return@mapNotNull null }
            val poster = extractBgUrl(a.selectFirst(".nk-search-thumb"))
                ?: TextClean.extractImgSrc(a.selectFirst("img"))
            NekopoiItem(title, url, poster)
        }.distinctBy { it.url }

    fun hasNextPage(doc: Document): Boolean =
        doc.selectFirst("a.next.page-numbers, .pagination a.next") != null

    fun isSeriesPage(doc: Document): Boolean =
        doc.selectFirst(".nk-series-info") != null

    fun parseSeries(doc: Document, url: String): NekopoiSeries {
        val title = TextClean.cleanText(doc.selectFirst(".nk-series-synopsis > b")?.text())
            .ifBlank { TextClean.cleanTitle(doc.selectFirst("meta[property=og:title]")?.attr("content")) }
        val poster = extractBgUrl(doc.selectFirst(".nk-series-poster"))
            ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { null }
        val synopsis = doc.select(".nk-series-synopsis p")
            .map { TextClean.cleanText(it.text()) }
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .ifBlank { null }

        val metaItems = doc.select(".nk-series-meta-list ul li")
        fun field(label: String): Element? =
            metaItems.firstOrNull { it.selectFirst("b")?.text()?.contains(label, ignoreCase = true) == true }
        fun value(label: String): String? =
            field(label)?.let { TextClean.labelValue(it.text()) }?.ifBlank { null }

        val genres = field("Genre")?.select("a")
            ?.map { TextClean.cleanText(it.text()) }
            ?.filter { it.isNotBlank() }
            ?: emptyList()

        val episodes = doc.select(".nk-episode-grid ul li a.nk-episode-card").mapNotNull { a ->
            val href = a.href().ifBlank { return@mapNotNull null }
            val badge = a.selectFirst(".nk-episode-badge")?.text()
            val num = epNum.find(badge.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
                ?: epNum.find(href)?.groupValues?.get(1)?.toIntOrNull()
            val rawName = a.selectFirst(".nk-episode-card-title")?.text() ?: a.text()
            val name = TextClean.cleanEpisodeTitle(rawName, title, num)
                .ifBlank { cleanPostTitle(rawName) }
            val epPoster = extractBgUrl(a.selectFirst(".nk-episode-card-thumb"))
            NekopoiEpisode(name, href, num, epPoster)
        }.distinctBy { it.url }.sortedWith(compareBy(nullsLast()) { it.number })

        return NekopoiSeries(
            title = title,
            url = url,
            poster = poster,
            synopsis = synopsis,
            status = value("Status"),
            genres = genres,
            score = value("Skor"),
            episodes = episodes,
        )
    }

    fun parsePost(doc: Document, url: String): NekopoiPost {
        val title = cleanPostTitle(doc.selectFirst(".nk-post-header h1")?.text())
            .ifBlank { cleanPostTitle(doc.selectFirst("meta[property=og:title]")?.attr("content")) }
        val poster = TextClean.extractImgSrc(doc.selectFirst(".nk-featured-img img"))
            ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { null }
        val paragraphs = doc.select(".konten p")
            .map { TextClean.cleanText(it.text()) }
            .filter { it.isNotBlank() }
        val synopsis = paragraphs.joinToString("\n").ifBlank { null }
        val genres = paragraphs
            .firstOrNull { it.startsWith("Genre", ignoreCase = true) }
            ?.let { TextClean.labelValue(it).split(",").map(TextClean::cleanText).filter(String::isNotBlank) }
            ?: emptyList()
        return NekopoiPost(title, url, poster, synopsis, genres)
    }

    fun parseStreamUrls(doc: Document): List<String> =
        doc.select(".nk-player-frame iframe[src], .nk-article iframe[src]").mapNotNull { f ->
            val src = f.attr("src").trim()
            if (src.isEmpty() || ignoredIframe.containsMatchIn(src)) null else f.href("src")
        }.distinct()
}
