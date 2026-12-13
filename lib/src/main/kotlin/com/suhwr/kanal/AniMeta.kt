package com.suhwr.kanal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.time.Instant

/** What AniList knows about a show: IDs, airing state and artwork. */
data class Media(
    val anilistId: Int,
    val malId: Int?,
    val titles: List<String>,
    val year: Int?,
    val format: String?,
    val status: String?,
    val episodes: Int?,
    val duration: Int?,
    val score: Int?,
    val nextEpisode: Int?,
    val nextAiringAt: Long?,
    val banner: String?,
    val cover: String?,
)

/** Per-episode details from ani.zip, keyed by the episode number within the season. */
data class EpisodeInfo(
    val title: String?,
    val overview: String?,
    val image: String?,
    val airedAtMs: Long?,
    val runtimeMinutes: Int?,
)

data class Meta(val media: Media, val episodes: Map<Int, EpisodeInfo>)

/** Parsing for the AniList and ani.zip answers used to fill in show and episode details. */
object AniMeta {
    private val mapper = jacksonObjectMapper()

    const val QUERY = "query(\$q:String){Page(perPage:8){media(search:\$q,type:ANIME){id idMal title{romaji english native} " +
        "synonyms seasonYear format status episodes duration averageScore nextAiringEpisode{episode airingAt} " +
        "bannerImage coverImage{extraLarge}}}}"

    private val nonWord = Regex("[^a-z0-9]+")
    private val noise = Regex("(?i)\\b(sub(title)?\\s*indo(nesia)?|batch|bd|end)\\b")

    private val ordinalSeason = Regex("\\b(\\d+)(?:st|nd|rd|th) season\\b")
    private val seasonN = Regex("\\b(?:season|s|part|cour) ?(\\d+)\\b")
    private val roman = mapOf(" ii" to " s2", " iii" to " s3", " iv" to " s4")
    private val firstSeason = Regex("\\bs1\\b")

    /**
     * Lowercase letters and digits only, with season wording made uniform ("2nd Season", "Season 2", "S2",
     * "II" all become "s2"), so a site's title and AniList's compare equal.
     */
    fun normalize(s: String): String {
        var t = nonWord.replace(noise.replace(s, " ").lowercase(), " ").trim()
        t = ordinalSeason.replace(t) { "s${it.groupValues[1]}" }
        t = seasonN.replace(t) { "s${it.groupValues[1]}" }
        roman.forEach { (k, v) -> if (t.endsWith(k)) t = t.removeSuffix(k) + v }
        return firstSeason.replace(t, "").replace(Regex(" +"), " ").trim()
    }

    private fun JsonNode.text(field: String): String? = path(field).takeIf { it.isTextual }?.asText()?.ifBlank { null }
    private fun JsonNode.int(field: String): Int? = path(field).takeIf { it.isNumber }?.asInt()

    fun parseMedia(m: JsonNode): Media? {
        val id = m.int("id") ?: return null
        val title = m.path("title")
        val titles = (listOf(title.text("romaji"), title.text("english"), title.text("native")) + m.path("synonyms").map { it.asText() })
            .filterNotNull().filter { it.isNotBlank() }
        return Media(
            id, m.int("idMal"), titles, m.int("seasonYear"), m.text("format"), m.text("status"), m.int("episodes"),
            m.int("duration"), m.int("averageScore"), m.path("nextAiringEpisode").int("episode"),
            m.path("nextAiringEpisode").path("airingAt").takeIf { it.isNumber }?.asLong(), m.text("bannerImage"),
            m.path("coverImage").text("extraLarge"),
        )
    }

    /**
     * The search result that is the same show as [title]: an exact title or synonym match first (several
     * seasons and movies share a name), then a match on the start of a title, preferring TV and the given [year].
     */
    fun pick(json: String, title: String, year: Int? = null): Media? {
        val list = runCatching { mapper.readTree(json).path("data").path("Page").path("media").mapNotNull { parseMedia(it) } }
            .getOrNull().orEmpty()
        if (list.isEmpty()) return null
        val want = normalize(title)
        if (want.isEmpty()) return null
        fun rank(m: Media): Int {
            // Titles in Japanese script normalize to nothing; they must not match everything.
            val names = m.titles.map { normalize(it) }.filter { it.length >= 3 }
            var r = when {
                names.any { it == want } -> 0
                names.any { it.startsWith(want) || want.startsWith(it) } -> 10
                else -> return Int.MAX_VALUE
            }
            if (year != null && m.year != null && m.year != year) r += 5
            if (m.format != "TV" && m.format != "TV_SHORT") r += 1
            return r
        }
        return list.map { it to rank(it) }.filter { it.second != Int.MAX_VALUE }.minByOrNull { it.second }?.first
    }

    /** ani.zip's episode map. Only numbered regular episodes are kept; specials ("S1") are skipped. */
    fun parseEpisodes(json: String): Map<Int, EpisodeInfo> {
        val node = runCatching { mapper.readTree(json).path("episodes") }.getOrNull() ?: return emptyMap()
        val out = HashMap<Int, EpisodeInfo>()
        node.fields().forEach { (key, e) ->
            val number = key.toIntOrNull() ?: return@forEach
            val t = e.path("title")
            val title = t.text("en") ?: t.text("x-jat")
            val aired = (e.text("airDateUtc") ?: e.text("airdate") ?: e.text("airDate"))?.let { d ->
                runCatching { Instant.parse(if (d.length == 10) "${d}T00:00:00Z" else d).toEpochMilli() }.getOrNull()
            }
            out[number] = EpisodeInfo(
                title, e.text("overview") ?: e.text("summary"), e.text("image"), aired,
                e.int("runtime") ?: e.int("length"),
            )
        }
        return out
    }

    /** Text for the episode name: ani.zip's title unless it is only "Episode N". */
    fun episodeTitle(info: EpisodeInfo?): String? =
        info?.title?.takeUnless { Regex("(?i)^episode\\s*\\d+$").matches(it.trim()) }
}
