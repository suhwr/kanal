package com.suhwr.kuronime

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.suhwr.kanal.Card
import com.suhwr.kanal.Ep
import com.suhwr.kanal.TextClean
import org.jsoup.nodes.Document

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

/** A download mirror the stream answer lists; its URL is fetched separately by host and resolution. */
data class KuroDownload(val label: String, val host: String)

data class KuroStream(val hls: String?, val downloads: List<KuroDownload>)

/** Kuronime renders with Inertia: every page carries its data as JSON in `script[data-page=app]`. */
object KuronimeParser {
    val mapper = jacksonObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun props(doc: Document): JsonNode? =
        doc.selectFirst("script[data-page=app]")?.data()?.takeIf { it.isNotBlank() }?.let { mapper.readTree(it).path("props") }

    /** Page settings the encrypted API needs: key namespace and cookie prefix. */
    fun keyNamespace(doc: Document): String = doc.selectFirst("html")?.attr("data-key-namespace")?.ifBlank { null } ?: "kuro"
    fun cookiePrefix(doc: Document): String = doc.selectFirst("html")?.attr("data-cookie-prefix")?.ifBlank { null } ?: "__Host-kucinghitam"

    private fun JsonNode.str(field: String): String? = path(field).takeIf { it.isTextual || it.isNumber }?.asText()?.trim()?.ifBlank { null }

    fun abs(base: String, href: String?): String = when {
        href.isNullOrBlank() -> ""
        href.startsWith("http") -> href
        else -> base.trimEnd('/') + "/" + href.trimStart('/')
    }

    fun cards(base: String, list: JsonNode?): List<Card> = list?.mapNotNull { c ->
        val title = TextClean.cleanText(c.str("title")).ifBlank { return@mapNotNull null }
        val slug = c.str("slug")
        val href = c.str("href")
        // Latest-episode cards link to the episode; open the series page instead.
        val url = when {
            slug != null && (href == null || !href.startsWith("/anime/")) -> abs(base, "/anime/$slug")
            else -> abs(base, href)
        }.ifBlank { return@mapNotNull null }
        val episode = c.path("episode").takeIf { it.isNumber }?.asInt()
            ?: c.path("episodes").path("released").takeIf { it.isNumber }?.asInt()
        Card(title, url, c.str("poster") ?: c.str("thumbnail"), episode?.let { "Episode $it" })
    }?.distinctBy { it.url } ?: emptyList()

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
        val downloads = node.path("downloads").flatMap { group ->
            val label = group.str("label") ?: return@flatMap emptyList()
            group.path("links").mapNotNull { l -> l.str("host")?.let { KuroDownload(label, it) } }
        }
        return KuroStream(node.str("url"), downloads)
    }

    fun mirrorUrl(json: String): String? = mapper.readTree(json).str("url")?.takeIf { it.startsWith("https://") }
}
