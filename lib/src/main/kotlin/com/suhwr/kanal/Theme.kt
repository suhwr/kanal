package com.suhwr.kanal

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.util.Base64

data class Card(val title: String, val url: String, val poster: String?, val label: String?)
data class Ep(val name: String, val url: String, val number: Int?)
data class Info(
    val title: String,
    val poster: String?,
    val synopsis: String?,
    val type: String?,
    val status: String?,
    val genres: List<String>,
    val score: String?,
    val episodes: List<Ep>,
)

/** A playable or downloadable link and the resolution label the site shows next to it. */
data class Source(val url: String, val label: String?)

/** Parser for the WordPress anime theme (bsx cards, eplister, mirror select) used by several sites. */
object Theme {
    private const val CARDS = "div.listupd article, div.listupd div.bs, article.bs, div.bsx, div.animepost, article.animepost"
    private const val EPISODES = "div.eplister ul li, div.bxcl ul li, div.lstepsiode ul li, ul.clstyle li"
    private const val EMBEDS = "div.player-embed iframe, div#embed_holder iframe, div#embed-holder iframe, div.megavid iframe, div#pembed iframe, div.video-content iframe"
    private const val DOWNLOADS = "div.soraddl, div.soraddlx, div.download-eps, div#downloadb, div.dlx, div.mctnx"
    private val epInUrl = Regex("(?i)episode-(\\d+)")
    private val firstInt = Regex("\\d+")
    private val iframeSrc = Regex("(?i)src=[\"']([^\"']+)[\"']")
    private val badFrame = Regex("(?i)ads|about:blank|facebook|cbox|disqus")
    private val episodeSuffix = Regex("(?i)\\s+Episode\\s*\\(?[\\d\\s\\-–]+\\)?.*$")

    fun abs(base: String, ref: String?): String {
        val r = ref?.trim().orEmpty()
        if (r.isEmpty()) return ""
        if (r.startsWith("//")) return "https:$r"
        return runCatching { java.net.URI(base).resolve(r).toString() }.getOrDefault(r)
    }

    private fun Element.href(base: String) = abs(base, attr("href"))

    fun cards(doc: Document, base: String): List<Card> = doc.select(CARDS).mapNotNull { el ->
        val a = (if (el.tagName() == "a") el else el.selectFirst("a[href]")) ?: return@mapNotNull null
        val url = a.href(base).ifBlank { return@mapNotNull null }
        val title = TextClean.cleanTitle(el.selectFirst("div.tt h2, div.tt .ntitle, div.eggtitle, h2, div.tt, .title")?.text())
            .ifBlank { TextClean.cleanTitle(a.attr("title")) }
            .ifBlank { return@mapNotNull null }
        val label = TextClean.cleanText(el.selectFirst("span.epx, span.eps, div.eggepisode, div.bt .epx")?.text()).ifBlank { null }
        val rawImg = TextClean.extractImgSrc(el.selectFirst("img"))
        val poster = if (rawImg != null) abs(base, rawImg).ifBlank { null } else null
        Card(title, url, poster, label)
    }.distinctBy { it.url }

    fun hasNext(doc: Document): Boolean = doc.selectFirst("div.hpage a.r, a.next.page-numbers, .pagination a.next") != null

    private fun spe(doc: Document, vararg labels: String): String? = doc.select(".spe span, .infox .spe span").firstOrNull { el ->
        labels.any { el.text().startsWith(it, ignoreCase = true) }
    }?.let { TextClean.labelValue(it.text()) }?.ifBlank { null }

    fun info(doc: Document, base: String): Info {
        val title = TextClean.cleanTitle(doc.selectFirst("h1.entry-title, .infox h1")?.text())
            .ifBlank { TextClean.cleanTitle(doc.selectFirst("meta[property=og:title]")?.attr("content")) }
            .replace(episodeSuffix, "").trim()
        val thumbImg = doc.selectFirst("div.thumb img, .thumbook img, .poster img")
        val ogImgEl = doc.selectFirst("meta[property=og:image]")
        val rawPoster = TextClean.extractImgSrc(thumbImg)
            ?: (if (ogImgEl != null) ogImgEl.attr("content").ifBlank { null } else null)
        val poster = if (rawPoster != null) abs(base, rawPoster).ifBlank { null } else null
        val synopsis = doc.select("div.entry-content[itemprop=description], div.sinopsis, div.synopsis, div.entry-content, div.snips")
            .map { box -> box.select("p").map { TextClean.cleanText(it.text()) }.filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { TextClean.cleanText(box.text()) } }
            .firstOrNull { it.length > 20 }
        val genres = doc.select("div.genxed a, div.genre-info a, .spe a[href*='/genre']").map { TextClean.cleanText(it.text()) }
            .filter { it.isNotBlank() }.distinct()
        val score = doc.selectFirst("div.rating strong, .rating strong, .numscore")?.text()
            ?.let { Regex("\\d+(?:\\.\\d+)?").find(it)?.value }
        val episodes = doc.select(EPISODES).mapNotNull { li ->
            val a = li.selectFirst("span.lchx a, a[href]") ?: return@mapNotNull null
            val url = a.href(base).ifBlank { return@mapNotNull null }
            val number = li.selectFirst(".epl-num")?.text()?.let { firstInt.find(it)?.value?.toIntOrNull() }
                ?: epInUrl.find(url)?.groupValues?.get(1)?.toIntOrNull()
                ?: firstInt.find(a.text())?.value?.toIntOrNull()
            val raw = li.selectFirst(".epl-title")?.text() ?: a.text()
            Ep(TextClean.cleanEpisodeTitle(raw, title, number).ifBlank { TextClean.cleanText(raw) }, url, number)
        }.distinctBy { it.url }.reversed().sortedWith(compareBy(nullsLast()) { it.number })
        return Info(title, poster, synopsis, spe(doc, "Tipe", "Type", "Jenis"), spe(doc, "Status"), genres, score, episodes)
    }

    /** Link from an episode page back to its series page. */
    fun seriesLink(doc: Document, base: String): String? {
        val root = "${base.trimEnd('/')}/"
        val direct = doc.select(".allseries a[href], .nvs.nvsc a[href]")
            .mapNotNull { el ->
                val raw = el.attr("href").trim()
                if (raw.isEmpty() || raw == "#" || raw.startsWith("javascript:", ignoreCase = true)) return@mapNotNull null
                abs(base, raw).takeIf { it.startsWith("http") && it.trimEnd('/') + "/" != root }
            }.firstOrNull()
        if (direct != null) return direct
        return doc.select(".ts-breadcrumb a[href], .breadcrumb a[href], .naveps a[href]")
            .map { it.href(base) }
            .firstOrNull { url ->
                url.contains("/anime/") || url.contains("/seri/") || url.contains("/series/") || url.contains("/drama/")
            }
    }

    private fun decodeOption(value: String): String? = runCatching {
        val html = String(Base64.getDecoder().decode(value.trim()))
        iframeSrc.find(html)?.groupValues?.get(1) ?: html.trim().takeIf { it.startsWith("http") }
    }.getOrNull()

    /** Players from the mirror select and embedded iframes, then download links, each with its resolution label. */
    fun sources(doc: Document, base: String): List<Source> {
        val mirrors = doc.select("select.mirror option[value], select#mirror option[value]").mapNotNull { opt ->
            val value = opt.attr("value")
            if (value.isBlank()) return@mapNotNull null
            decodeOption(value)?.let { Source(abs(base, it), TextClean.cleanText(opt.text()).ifBlank { null }) }
        }
        val embeds = doc.select(EMBEDS).mapNotNull { f ->
            val src = listOf("src", "data-src", "data-litespeed-src").map { f.attr(it) }.firstOrNull { it.isNotBlank() && !badFrame.containsMatchIn(it) }
            src?.let { Source(abs(base, it), null) }
        }
        return (mirrors + embeds + downloads(doc.select(DOWNLOADS))).filter { it.url.startsWith("http") && !badFrame.containsMatchIn(it.url) }
            .distinctBy { it.url }
    }

    private fun downloads(blocks: List<Element>): List<Source> = blocks.flatMap { block ->
        block.select("tr, li, div.soraurl, div.soraurlx").flatMap { row ->
            val label = TextClean.cleanText(row.selectFirst(".res, td.reso, strong, b")?.text()).ifBlank { null }
            row.select("a[href^=http]").filter { TextClean.cleanText(it.text()).isNotEmpty() }.map { Source(it.attr("href").trim(), label) }
        }
    }

    /** Per-episode download blocks on sites that list every episode's files on the series page. */
    fun downloadBlocks(doc: Document): List<Pair<String, List<Source>>> = doc.select("div.soraddl").mapNotNull { block ->
        val title = TextClean.cleanText(block.selectFirst(".sorattl h3, .sorattl")?.text())
        val links = downloads(listOf(block)).distinctBy { it.url }
        if (links.isEmpty()) null else title to links
    }
}
