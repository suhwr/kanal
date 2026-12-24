package com.suhwr.dramaqu

import com.suhwr.kanal.TextClean
import com.suhwr.kanal.Theme
import org.jsoup.nodes.Document
import java.net.URLEncoder

data class DramaquCard(
    val title: String,
    val url: String,
    val poster: String?,
    val score: String?,
)

data class DramaquEp(
    val name: String,
    val url: String,
    val season: Int,
    val episode: Int,
)

data class DramaquDetail(
    val title: String,
    val poster: String?,
    val synopsis: String?,
    val genres: List<String>,
    val year: Int?,
    val score: String?,
    val episodes: List<DramaquEp>,
)

/** Pure JSoup parser for DramaQu (`dramaqu.pro`). */
object DramaquParser {
    private val titlePrefix = Regex("""(?i)^drama\s+""")
    private val titleSuffix = Regex("""(?i)\s+subtitle\s+indonesia\s*$""")
    private val floatRegex = Regex("""\d+(?:[.,]\d+)?""")
    private val yearRegex = Regex("""\b((?:19|20)\d{2})\b""")
    private val sxeRegex = Regex("""(?i)s(\d+)e(\d+)""")
    private val epNumRegex = Regex("""(?i)(?:eps?|episode)\s*(\d+)""")
    private val ldEmbedUrl = Regex(""""embedUrl"\s*:\s*"([^"]+)"""")

    private fun resolveOrNull(base: String, raw: String?): String? {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val abs = Theme.abs(base, clean)
        return abs.ifBlank { null }
    }

    fun searchUrl(base: String, query: String): String =
        "${base.trimEnd('/')}/?s=${URLEncoder.encode(query, "UTF-8")}"

    fun pageUrl(template: String, page: Int): String {
        val raw = template.replace("{page}", page.toString())
        return if (page == 1) raw.replace(Regex("/page/1/?$"), "/") else raw
    }

    fun cards(doc: Document, base: String): List<DramaquCard> {
        val grid = doc.select(".dqu-kartu").mapNotNull { card ->
            val link = card.selectFirst("a.dqu-pos[href], a.dqu-jd[href], a[href]") ?: return@mapNotNull null
            val url = Theme.abs(base, link.attr("href")).ifBlank { return@mapNotNull null }
            val titleEl = card.selectFirst("a.dqu-jd")
            val t1 = if (titleEl != null) TextClean.cleanTitle(titleEl.text()) else ""
            val title = if (t1.isNotEmpty()) t1 else TextClean.cleanTitle(link.attr("title")).ifBlank { return@mapNotNull null }
            val poster = resolveOrNull(base, TextClean.extractImgSrc(card.selectFirst("img")))
            val scoreEl = card.selectFirst(".dqu-nilai")
            val score = if (scoreEl != null) floatRegex.find(scoreEl.text())?.value?.replace(',', '.') else null
            DramaquCard(title, url, poster, score)
        }
        if (grid.isNotEmpty()) return grid.distinctBy { it.url }

        return doc.select("a.dqu-kor-i[href]").mapNotNull { a ->
            val url = Theme.abs(base, a.attr("href")).ifBlank { return@mapNotNull null }
            val titleEl = a.selectFirst(".dqu-kor-j")
            val t1 = if (titleEl != null) TextClean.cleanTitle(titleEl.text()) else ""
            val title = if (t1.isNotEmpty()) t1 else TextClean.cleanTitle(a.attr("title")).ifBlank { return@mapNotNull null }
            val poster = resolveOrNull(base, TextClean.extractImgSrc(a.selectFirst("img")))
            DramaquCard(title, url, poster, null)
        }.distinctBy { it.url }
    }

    fun hasNext(doc: Document): Boolean =
        doc.selectFirst("a.next.page-numbers, .dqu-hal a.next, a[rel=next]") != null

    fun detail(doc: Document, base: String): DramaquDetail {
        val h1El = doc.selectFirst("main h1, h1")
        val ogTitleEl = doc.selectFirst("meta[property=og:title]")
        val rawTitleSrc = if (h1El != null) h1El.text() else if (ogTitleEl != null) ogTitleEl.attr("content") else ""
        val title = TextClean.cleanTitle(rawTitleSrc)
            .replace(titlePrefix, "")
            .replace(titleSuffix, "")
            .trim()
            .ifBlank { "Untitled" }

        val posterEl = doc.selectFirst(".dqu-detail-ps img, .dqu-detail img")
        val ogImageEl = doc.selectFirst("meta[property=og:image]")
        val poster = resolveOrNull(base, TextClean.extractImgSrc(posterEl))
            ?: resolveOrNull(base, if (ogImageEl != null) ogImageEl.attr("content") else null)

        val sections = doc.select("main section.dqu-sek, section.dqu-sek")
        val sinopsisSec = sections.firstOrNull { sec ->
            val heading = sec.selectFirst("h2, h3")
            heading != null && heading.text().contains("sinopsis", ignoreCase = true)
        }
        val synopsis = if (sinopsisSec != null) {
            sinopsisSec.select("p")
                .map { TextClean.cleanText(it.text()) }
                .filter { it.isNotBlank() }
                .joinToString("\n\n")
                .ifBlank { null }
        } else null

        val genres = doc.select("main a.dqu-chip[href*='/genre/']")
            .ifEmpty { doc.select("main a[href*='/genre/']") }
            .map { TextClean.cleanText(it.text()) }
            .filter { it.isNotBlank() }
            .distinct()

        val yearEl = doc.selectFirst("dl.dqu-info a[href*='/tahun/'], main a[href*='/tahun/']")
        val year = if (yearEl != null) yearRegex.find(yearEl.text())?.groupValues?.get(1)?.toIntOrNull() else null

        val scoreEl = doc.select("main .dqu-nilai").firstOrNull { el ->
            el.parents().none { p -> p.hasClass("dqu-kartu") }
        }
        val score = if (scoreEl != null) floatRegex.find(scoreEl.text())?.value?.replace(',', '.') else null

        val epSec = sections.firstOrNull { sec ->
            val heading = sec.selectFirst("h2, h3")
            heading != null && heading.text().contains("daftar episode", ignoreCase = true)
        }
        val epLinks = (if (epSec != null) epSec.select("a[href*='/tonton/']") else doc.select("a[href*='/tonton/']"))
            .filter { a -> a.parents().none { p -> p.hasClass("dqu-kartu") } }

        val episodes = epLinks.mapNotNull { a ->
            val url = Theme.abs(base, a.attr("href")).ifBlank { return@mapNotNull null }
            val label = TextClean.cleanText(a.text())
            val sxe = sxeRegex.find(url)
            val season = sxe?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val ep = sxe?.groupValues?.get(2)?.toIntOrNull()
                ?: epNumRegex.find(label)?.groupValues?.get(1)?.toIntOrNull()
                ?: 0
            val name = label.ifBlank { "Eps $ep" }
            DramaquEp(name, url, season, ep)
        }
            .sortedByDescending { it.name.startsWith("Eps", ignoreCase = true) }
            .distinctBy { it.url }
            .sortedWith(compareBy({ it.season }, { it.episode }, { it.url }))

        return DramaquDetail(title, poster, synopsis, genres, year, score, episodes)
    }

    /** Embed player URLs on a DramaQu episode (`/tonton/...`) or movie page. */
    fun embeds(doc: Document, base: String): List<String> {
        val iframes = doc.select("iframe").mapNotNull { f ->
            val rawSrc = listOf("src", "data-src", "data-litespeed-src")
                .map { f.attr(it).trim() }
                .firstOrNull { it.isNotBlank() && "about:blank" !in it }
                ?: return@mapNotNull null
            val abs = Theme.abs(base, rawSrc)
            if (abs.startsWith("http")) abs else null
        }
        if (iframes.isNotEmpty()) return iframes.distinct()
        return doc.select("script[type='application/ld+json']").mapNotNull { s ->
            val url = ldEmbedUrl.find(s.data())?.groupValues?.get(1)?.replace("\\/", "/") ?: return@mapNotNull null
            if (url.startsWith("http")) url else null
        }.distinct()
    }
}
