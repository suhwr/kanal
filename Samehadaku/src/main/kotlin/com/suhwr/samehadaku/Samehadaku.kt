package com.suhwr.samehadaku

import com.lagradost.cloudstream3.amap
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.suhwr.kanal.Source
import com.suhwr.kanal.TextClean
import com.suhwr.kanal.Theme
import com.suhwr.kanal.ThemeProvider
import org.jsoup.nodes.Document

class Samehadaku : ThemeProvider() {
    override var mainUrl = "https://samehadaku.li"
    override var name = "Samehadaku"
    override val mainPage = mainPageOf(
        "$mainUrl/page/{page}/" to "Latest Episodes",
        "$mainUrl/anime/?page={page}&status=ongoing&order=update" to "Ongoing",
        "$mainUrl/anime/?page={page}&status=completed&order=update" to "Completed",
        "$mainUrl/anime/?page={page}&order=popular" to "Popular",
        "$mainUrl/anime/?page={page}&type=movie&order=update" to "Movies",
    )

    override suspend fun extraSources(doc: Document, episodeUrl: String): List<Source> {
        val origin = runCatching { java.net.URI(episodeUrl).let { "${it.scheme}://${it.host}" } }.getOrDefault(mainUrl)
        val buttons = doc.select("div#server ul li, ul#server li, div.player-server-btn, div.east_player_option[data-post]").mapNotNull { el ->
            val btn = if (el.hasAttr("data-post")) el else el.selectFirst("[data-post][data-nume]") ?: return@mapNotNull null
            val post = btn.attr("data-post").trim().ifBlank { return@mapNotNull null }
            val nume = btn.attr("data-nume").trim().ifBlank { return@mapNotNull null }
            val type = btn.attr("data-type").trim()
            val label = TextClean.cleanText(el.selectFirst("span")?.text() ?: el.text()).ifBlank { null }
            Triple(post, nume, type) to label
        }.distinctBy { it.first }
        if (buttons.isEmpty()) return emptyList()
        return buttons.amap { (params, label) ->
            runCatching {
                val resp = app.post(
                    "$origin/wp-admin/admin-ajax.php",
                    data = mapOf("action" to "player_ajax", "post" to params.first, "nume" to params.second, "type" to params.third),
                    referer = episodeUrl,
                    headers = mapOf("X-Requested-With" to "XMLHttpRequest", "Origin" to origin),
                ).document
                val iframe = resp.selectFirst("iframe") ?: return@amap null
                val src = listOf("src", "data-litespeed-src", "data-src")
                    .map { iframe.attr(it).trim() }
                    .firstOrNull { it.isNotBlank() && it != "about:blank" } ?: return@amap null
                Source(Theme.abs(origin, src), label)
            }.getOrNull()
        }.filterNotNull()
    }
}
