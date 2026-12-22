package com.suhwr.kanal

import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LoadResponse.Companion.addAniListId
import com.lagradost.cloudstream3.LoadResponse.Companion.addMalId
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.NextAiring
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.ShowStatus
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.newEpisode

/** An episode as a provider lists it, before details are added. */
data class EpRef(val url: String, val name: String?, val number: Int?)

private val metaCache = object : LinkedHashMap<String, Meta?>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Meta?>?) = size > 64
}

/**
 * Looks [title] up on AniList and ani.zip. Any failure gives null, so a provider page still loads without
 * the extra details.
 */
suspend fun loadMeta(title: String, year: Int? = null): Meta? {
    val effectiveYear = year ?: AniMeta.extractYear(title)
    val key = "${AniMeta.normalize(title)}|$effectiveYear"
    synchronized(metaCache) { if (metaCache.containsKey(key)) return metaCache[key] }
    val meta = runCatching {
        val gathered = LinkedHashMap<Int, Media>()
        val queries = AniMeta.searchQueries(title).ifEmpty { listOf(title) }
        var media: Media? = null
        for (q in queries) {
            val raw = runCatching {
                app.post(
                    "https://graphql.anilist.co",
                    json = mapOf("query" to AniMeta.QUERY, "variables" to mapOf("q" to q)),
                    headers = mapOf("Accept" to "application/json"),
                    timeout = 10L,
                ).text
            }.getOrNull() ?: continue
            AniMeta.parseSearchResults(raw).forEach { m -> gathered.putIfAbsent(m.anilistId, m) }
            val candidate = AniMeta.pick(gathered.values.toList(), title, effectiveYear)
            if (candidate != null) {
                media = candidate
                // Stop on a strong match so the common case only makes one AniList request.
                if (AniMeta.rank(candidate, title, effectiveYear) <= 10) break
            }
        }
        val picked = media ?: return@runCatching null
        val episodes = runCatching {
            AniMeta.parseEpisodes(app.get("https://api.ani.zip/mappings?anilist_id=${picked.anilistId}", timeout = 10L).text)
        }.getOrDefault(emptyMap())
        Meta(picked, episodes)
    }.getOrNull()
    synchronized(metaCache) { metaCache[key] = meta }
    return meta
}

/** Episodes with ani.zip's title, synopsis, thumbnail, air date and length where it has them. */
fun MainAPI.episodesWithMeta(refs: List<EpRef>, meta: Meta?): List<Episode> = refs.map { ref ->
    val info = ref.number?.let { meta?.episodes?.get(it) }
    newEpisode(ref.url) {
        episode = ref.number
        name = AniMeta.episodeTitle(info) ?: ref.name
        posterUrl = info?.image
        description = info?.overview
        date = info?.airedAtMs
        runTime = info?.runtimeMinutes?.let { it * 60 }
    }
}

/**
 * Adds AniList's details to a show page: the countdown to the next episode, airing status when the site
 * gives none, the banner, length, score and the AniList/MAL IDs (which also enable tracking).
 */
fun AnimeLoadResponse.applyMeta(meta: Meta?) {
    val m = meta?.media ?: return
    val now = System.currentTimeMillis() / 1000
    if (m.nextEpisode != null && m.nextAiringAt != null && m.nextAiringAt > now) nextAiring = NextAiring(m.nextEpisode, m.nextAiringAt)
    if (showStatus == null) showStatus = when (m.status) {
        "RELEASING", "NOT_YET_RELEASED" -> ShowStatus.Ongoing
        "FINISHED", "CANCELLED" -> ShowStatus.Completed
        else -> null
    }
    if (backgroundPosterUrl == null) backgroundPosterUrl = m.banner
    if (posterUrl == null) posterUrl = m.cover
    if (duration == null) duration = m.duration
    if (score == null) m.score?.let { score = Score.from100(it) }
    addAniListId(m.anilistId)
    addMalId(m.malId)
}
