package com.suhwr.kanal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.time.Instant
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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

    const val QUERY = "query(\$q:String){Page(perPage:15){media(search:\$q,type:ANIME){id idMal title{romaji english native} " +
        "synonyms seasonYear format status episodes duration averageScore nextAiringEpisode{episode airingAt} " +
        "bannerImage coverImage{extraLarge}}}}"

    private val nonWord = Regex("[^a-z0-9]+")
    private val noise = Regex("(?i)\\b(sub(title)?\\s*indo(nesia)?|bahasa\\s*indonesia|dual\\s*audio|uncensored|batch|bd|blu-?ray|end|tamat)\\b")
    private val bracketTag = Regex("""\[[^\]]*]""")
    private val yearParen = Regex("""\((\d{4})\)""")
    private val parenGroup = Regex("""\(([^()]{3,})\)""")
    private val genericParen = Regex("(?i)^(?:tv|ona|ova|movie|special|sub|dub|id|en|hd|bd|raw|uncensored|batch|end|season\\s*\\d+|\\d{4}|\\d{3,4}p)$")
    private val trailingEp = Regex("(?i)\\s+(?:episode|ep)\\s*\\d+.*$")
    private val colonOrDashSplit = Regex("""\s*(?::| - | – | — )\s*""")

    private val ordinalSeason = Regex("\\b(\\d+)(?:st|nd|rd|th)\\s+season\\b")
    private val seasonN = Regex("\\b(?:season|s|part|cour)\\s*(\\d+)\\b")
    private val romanSuffix = Regex("\\s+(ii|iii|iv|v|vi)(?=\\s|$)")
    private val firstSeason = Regex("\\bs1\\b")
    private val extractSeasonRe = Regex("\\bs(\\d+)\\b")
    private val romanMap = mapOf("ii" to "s2", "iii" to "s3", "iv" to "s4", "v" to "s5", "vi" to "s6")

    private const val MIN_FUZZY_SIMILARITY = 0.62

    /** Extracts a release year hint like `(2011)` from a title, if present. */
    fun extractYear(title: String): Int? =
        yearParen.findAll(title)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .firstOrNull { it in 1960..2035 }

    /** Strips brackets, release tags, year tags, and trailing episode markers without losing core words. */
    private fun stripNoise(s: String): String = s
        .replace(bracketTag, " ")
        .replace(yearParen, " ")
        .replace(noise, " ")
        .replace(trailingEp, "")
        .replace(Regex("\\s+"), " ")
        .trim(' ', '-', ':', '|', '–', '—')

    /**
     * Lowercase letters and digits only, with season wording made uniform ("2nd Season", "Season 2", "S2",
     * "II" all become "s2"), so a site's title and AniList's compare equal.
     */
    fun normalize(s: String): String {
        var t = nonWord.replace(stripNoise(s).lowercase(), " ").trim()
        t = ordinalSeason.replace(t) { "s${it.groupValues[1]}" }
        t = seasonN.replace(t) { "s${it.groupValues[1]}" }
        t = romanSuffix.replace(t) { " ${romanMap.getValue(it.groupValues[1])}" }
        return firstSeason.replace(t, "").replace(Regex(" +"), " ").trim()
    }

    /** Collapses common Japanese romanization spelling variants (`ou`/`oo`→`o`, `uu`→`u`, `si`→`shi`, etc.). */
    fun canonicalRomaji(normalized: String): String = normalized
        .replace("ou", "o")
        .replace("oo", "o")
        .replace("uu", "u")
        .replace("ei", "e")
        .replace(Regex("\\bwo\\b"), "o")
        .replace("sya", "sha")
        .replace("syu", "shu")
        .replace("syo", "sho")
        .replace("tya", "cha")
        .replace("tyu", "chu")
        .replace("tyo", "cho")
        .replace(Regex("si(?=[aeiou])"), "shi")
        .replace(Regex("zi(?=[aeiou])"), "ji")
        .replace(Regex("hu(?=[aeiou])"), "fu")
        .replace(Regex("tu(?=[aeiou])"), "tsu")

    private fun extractSeason(normalized: String): Int? =
        extractSeasonRe.find(normalized)?.groupValues?.get(1)?.toIntOrNull()

    /**
     * Builds ordered candidate titles from a site heading so AniList searches stay resilient to
     * parenthetical alternate titles (`Romaji (English)`), subtitles after `:`, and noise tags.
     */
    fun titleCandidates(title: String): List<String> {
        val cleaned = stripNoise(title)
        if (cleaned.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()

        // Preserve any season tag outside parentheses when adding an inner alternate title.
        val withoutParens = cleaned.replace(parenGroup, " ").replace(Regex("\\s+"), " ").trim()
        val outerSeason = extractSeason(normalize(withoutParens))
        val altTitles = parenGroup.findAll(cleaned)
            .map { it.groupValues[1].trim() }
            .filter { inner -> inner.length >= 3 && !genericParen.matches(inner) && normalize(inner).length >= 3 }
            .toList()

        if (altTitles.isEmpty()) {
            out += cleaned
        } else {
            out += withoutParens.ifBlank { cleaned }
            altTitles.forEach { alt ->
                val altNorm = normalize(alt)
                out += if (outerSeason != null && extractSeason(altNorm) == null) "$alt Season $outerSeason" else alt
            }
        }

        // Add base title before colon/dash as a secondary fallback (e.g. "Tougen Anki: Nikko Kegon...").
        val primary = out.first()
        val parts = primary.split(colonOrDashSplit)
        if (parts.size >= 2 && parts[0].trim().length >= 4) {
            val base = parts[0].trim()
            val fullSeason = extractSeason(normalize(primary))
            out += if (fullSeason != null && extractSeason(normalize(base)) == null) "$base Season $fullSeason" else base
        }
        return out.filter { normalize(it).length >= 2 }
    }

    /** At most 3 distinct GraphQL search queries derived from [title]. */
    fun searchQueries(title: String): List<String> = titleCandidates(title).take(3)

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            val ca = a[i - 1]
            for (j in 1..b.length) {
                val cost = if (ca == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[b.length]
    }

    private fun tokenDice(a: String, b: String): Double {
        val ta = a.split(' ').filter { it.length >= 2 }.toSet()
        val tb = b.split(' ').filter { it.length >= 2 }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val inter = ta.count { it in tb }
        return (2.0 * inter) / (ta.size + tb.size)
    }

    private fun similarity(a: String, b: String): Double {
        val maxLen = max(a.length, b.length)
        if (maxLen == 0) return 0.0
        val charSim = 1.0 - (levenshtein(a, b).toDouble() / maxLen)
        val tokSim = tokenDice(a, b)
        val ca = canonicalRomaji(a)
        val cb = canonicalRomaji(b)
        val romCharSim = 1.0 - (levenshtein(ca, cb).toDouble() / max(ca.length, cb.length))
        val romTokSim = tokenDice(ca, cb)
        val bestChar = max(charSim, romCharSim)
        val bestTok = max(tokSim, romTokSim)
        return max(max(bestChar, bestTok), 0.55 * bestTok + 0.45 * bestChar)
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

    fun parseSearchResults(json: String): List<Media> =
        runCatching { mapper.readTree(json).path("data").path("Page").path("media").mapNotNull { parseMedia(it) } }
            .getOrNull().orEmpty()

    /**
     * Scores a single AniList [media] candidate against [title] (lower is better; [Int.MAX_VALUE] rejects it).
     * Tolerates alternate parenthetical titles, punctuation, macrons/romaji variants, and minor spelling
     * differences while penalizing season mismatches so S1 and S2 do not get confused.
     */
    fun rank(media: Media, title: String, year: Int? = null): Int {
        val candidates = titleCandidates(title).map { normalize(it) }.filter { it.length >= 2 }.distinct()
        if (candidates.isEmpty()) return Int.MAX_VALUE
        // Titles in Japanese script normalize to nothing; they must not match everything.
        val names = media.titles.map { normalize(it) }.filter { it.length >= 3 }.distinct()
        if (names.isEmpty()) return Int.MAX_VALUE

        val primarySeason = extractSeason(candidates.first())
        var best = Int.MAX_VALUE
        candidates.forEachIndexed { idx, want ->
            val wantSeason = extractSeason(want) ?: primarySeason
            val wantRomaji = canonicalRomaji(want)
            val wantCompact = wantRomaji.replace(" ", "")
            val fallbackPenalty = if (idx == 0) 0 else 4

            for (name in names) {
                val nameRomaji = canonicalRomaji(name)
                val nameCompact = nameRomaji.replace(" ", "")
                var r = when {
                    name == want -> 0
                    nameRomaji == wantRomaji -> 2
                    wantCompact.length >= 4 && nameCompact == wantCompact -> 4
                    name.startsWith(want) || want.startsWith(name) ||
                        nameRomaji.startsWith(wantRomaji) || wantRomaji.startsWith(nameRomaji) -> {
                        val minLen = min(name.length, want.length).toDouble()
                        val maxLen = max(name.length, want.length).toDouble()
                        10 + ((1.0 - minLen / maxLen) * 4).toInt()
                    }
                    else -> {
                        val sim = similarity(want, name)
                        if (sim < MIN_FUZZY_SIMILARITY) continue
                        12 + ((1.0 - sim) * 40).toInt()
                    }
                }
                val nameSeason = extractSeason(name)
                if (wantSeason != null && nameSeason != wantSeason) r += 25
                else if (wantSeason == null && nameSeason != null) r += 20
                r += fallbackPenalty
                if (r < best) best = r
            }
        }
        if (best == Int.MAX_VALUE) return Int.MAX_VALUE
        val effectiveYear = year ?: extractYear(title)
        if (effectiveYear != null && media.year != null) {
            val diff = abs(media.year - effectiveYear)
            if (diff > 1) best += 6 else if (diff == 1) best += 2
        }
        best += when (media.format) {
            "TV", "TV_SHORT" -> 0
            "ONA", "OVA", "MOVIE" -> 1
            else -> 3
        }
        return best
    }

    /** Picks the best matching show from an already parsed candidate [list]. */
    fun pick(list: List<Media>, title: String, year: Int? = null): Media? =
        list.map { it to rank(it, title, year) }
            .filter { it.second != Int.MAX_VALUE }
            .minByOrNull { it.second }?.first

    /**
     * The search result that best matches [title]: exact title or synonym match first, then romaji/compact,
     * prefix, and fuzzy similarity matches, preferring matching season, [year], and TV format.
     */
    fun pick(json: String, title: String, year: Int? = null): Media? =
        pick(parseSearchResults(json), title, year)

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
