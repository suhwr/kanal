package com.suhwr.otakudesu

import com.suhwr.kanal.TextClean
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.util.Base64

object OtakudesuParser {
    private val epNum = Regex("episode-(\\d+)")
    private const val INFO = "div.infozingle p, div.infozin .spe span"

    fun searchUrl(base: String, query: String): String =
        "$base/?s=${URLEncoder.encode(query, "UTF-8")}&post_type=anime"

    private fun Element.href(attr: String = "href"): String =
        absUrl(attr).ifBlank { attr(attr).trim().let { if (it.startsWith("//")) "https:$it" else it } }

    fun parseSearch(doc: Document): List<AnimeItem> = doc.select("ul.chivsrc li").mapNotNull { li ->
        val a = li.selectFirst("h2 a") ?: return@mapNotNull null
        val url = a.href().ifBlank { return@mapNotNull null }
        val title = TextClean.cleanTitle(a.text()).ifBlank { return@mapNotNull null }
        val status = li.select("div.set").getOrNull(1)?.let { TextClean.labelValue(it.text()) }
        AnimeItem(title, url, TextClean.extractImgSrc(li.selectFirst("img")), null, status)
    }.distinctBy { it.url }

    fun parseOngoing(doc: Document): List<AnimeItem> = doc.select("div.rseries li, div.venz ul li").mapNotNull { li ->
        val a = li.selectFirst("a") ?: return@mapNotNull null
        val url = a.href().ifBlank { return@mapNotNull null }
        val title = TextClean.cleanTitle(li.selectFirst("h2")?.text())
            .ifBlank { TextClean.cleanTitle(a.attr("title")) }
            .ifBlank { return@mapNotNull null }
        val label = TextClean.cleanText(li.selectFirst("div.epz")?.text()).ifBlank { null }
        AnimeItem(title, url, TextClean.extractImgSrc(li.selectFirst("img")), label, null)
    }.distinctBy { it.url }

    fun hasNextPage(doc: Document): Boolean =
        doc.selectFirst("a.next.page-numbers, .pagination a.next, .pagenavix a.next") != null

    private fun field(doc: Document, label: String): Element? =
        doc.select(INFO).firstOrNull { it.text().contains(label, ignoreCase = true) }

    fun parseDetail(doc: Document, url: String): AnimeDetail {
        val title = TextClean.cleanTitle(doc.selectFirst("div.infozin h1, h1[itemprop=name], .entry-title")?.text())
            .ifBlank { TextClean.cleanTitle(doc.selectFirst("meta[property=og:title]")?.attr("content")) }
        val poster = TextClean.extractImgSrc(doc.selectFirst("div.fotoanime img"))
            ?: doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { null }
        val synopsis = doc.select("div.sinopc p").joinToString("\n") { it.text().trim() }.trim().ifBlank { null }
        val genres = field(doc, "Genre")?.select("a")?.map { TextClean.cleanText(it.text()) }?.filter { it.isNotBlank() }
            ?: emptyList()
        fun value(label: String) = field(doc, label)?.let { TextClean.labelValue(it.text()) }?.ifBlank { null }

        val episodes = doc.select("div.episodelist ul li a").mapNotNull { a ->
            val href = a.href().ifBlank { return@mapNotNull null }
            if ("/batch/" in href || "/lengkap/" in href) return@mapNotNull null
            val num = epNum.find(href)?.groupValues?.get(1)?.toIntOrNull()
            val name = TextClean.cleanEpisodeTitle(a.text(), title, num).ifBlank { TextClean.cleanText(a.text()) }
            EpisodeItem(name, href, num)
        }.distinctBy { it.url }.reversed().sortedWith(compareBy(nullsLast()) { it.number })

        return AnimeDetail(title, url, poster, synopsis, value("Tipe"), value("Status"), genres, value("Skor"), episodes)
    }

    fun parseEpisodeLinks(doc: Document, episodeUrl: String): EpisodeLinks {
        val players = doc.select("div.responsive-embed-stream iframe, div#embed_holder iframe").mapNotNull { f ->
            val src = f.attr("src").trim()
            if (src.isEmpty() || "ads" in src) null else f.href("src")
        }.distinct()
        val downloads = doc.select("div.download ul li").flatMap { li ->
            val quality = TextClean.cleanText(li.selectFirst("strong")?.text())
            if (quality.isEmpty()) return@flatMap emptyList()
            li.select("a").mapNotNull { a ->
                val href = a.attr("href").trim()
                val host = TextClean.cleanText(a.text())
                if (href.isEmpty() || href == "#" || host.isEmpty()) null else DownloadItem(quality, host, href)
            }
        }.distinctBy { it.url }
        return EpisodeLinks(players, downloads)
    }

    private val nonceAction = Regex("data:\\{action:\"([0-9a-f]{32})\"\\}")
    private val mirrorAction = Regex("nonce:[^,]+,action:\"([0-9a-f]{32})\"")
    private val payloadField = Regex("\"(\\w+)\"\\s*:\\s*\"?([^\",}]*)\"?")
    private val videoSource = Regex("<source[^>]+src=\"([^\"]+)\"")
    private val fileField = Regex("file\\s*:\\s*\"([^\"]+)\"")
    private val iframe = Regex("src=\"([^\"]+)\"")

    fun ajaxActions(doc: Document): AjaxActions? {
        val script = doc.select("script").joinToString("\n") { it.data() }
        val nonce = nonceAction.find(script)?.groupValues?.get(1) ?: return null
        val mirror = mirrorAction.find(script)?.groupValues?.get(1) ?: return null
        return AjaxActions(nonce, mirror)
    }

    fun parseMirrors(doc: Document): List<MirrorItem> = doc.select("div.mirrorstream ul").flatMap { ul ->
        val quality = ul.className().removePrefix("m")
        ul.select("a[data-content]").mapNotNull { a ->
            val json = runCatching { String(Base64.getDecoder().decode(a.attr("data-content"))) }.getOrNull() ?: return@mapNotNull null
            val payload = payloadField.findAll(json).associate { it.groupValues[1] to it.groupValues[2] }
            if (payload.isEmpty()) null else MirrorItem(quality, TextClean.cleanText(a.text()), payload)
        }
    }

    /** The iframe URL inside the base64 HTML that the mirror request returns. */
    fun mirrorFrame(base64Html: String): String? = runCatching {
        iframe.find(String(Base64.getDecoder().decode(base64Html)))?.groupValues?.get(1)
    }.getOrNull()

    /** The video file inside a desustream player page (`<source src>` or a `file:"..."` setting). */
    fun desuVideo(html: String): String? =
        (videoSource.find(html) ?: fileField.find(html))?.groupValues?.get(1)?.replace("&amp;", "&")
}
