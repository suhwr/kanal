package com.suhwr.kanal

import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import java.net.URI

/**
 * Sends a playable file URL straight to the player. [name] is the server name only: CloudStream shows the
 * resolution next to it from [label], so it is not repeated in the name.
 */
suspend fun emitDirect(
    source: String,
    name: String,
    url: String,
    referer: String?,
    label: String?,
    callback: (ExtractorLink) -> Unit,
    type: ExtractorLinkType? = null,
    headers: Map<String, String> = emptyMap(),
) {
    val linkType = type ?: if (Regex("(?i)\\.m3u8|/hls\\d?/|master\\.txt").containsMatchIn(url)) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO
    callback(newExtractorLink(source, name, url, linkType) {
        if (referer != null) this.referer = referer
        this.quality = Quality.height(label) ?: Qualities.Unknown.value
        if (headers.isNotEmpty()) this.headers = headers
    })
}

private fun host(url: String) = runCatching { URI(url).host.orEmpty().lowercase().removePrefix("www.") }.getOrDefault("")

private fun origin(url: String) = runCatching { URI(url).let { "${it.scheme}://${it.host}" } }.getOrDefault(url)

private fun hostName(url: String): String {
    val h = host(url).substringBeforeLast('.').substringAfterLast('.')
    return h.replaceFirstChar { it.uppercase() }.ifBlank { "Server" }
}

private val doodHosts = setOf(
    "playmogo.com", "my3cloud.com", "doodstream.com", "d0000d.com", "d000d.com",
    "d0o0d.com", "do0od.com", "ds2play.com", "ds2video.com", "myvidplay.com",
    "doply.net", "vide0.net", "vvide0.com", "d-s.io",
)

/**
 * Resolves a player or file-host [url] into playable links. Hosts whose built-in CloudStream extractor no longer
 * matches the site are handled here; the rest go to CloudStream's extractors, and pages none of them know are
 * searched for a jwplayer/video source. Links keep the resolution from the site's own [label] when the host
 * does not tell it.
 */
suspend fun emitLink(
    source: String,
    url: String,
    referer: String,
    label: String?,
    subtitleCallback: (SubtitleFile) -> Unit,
    callback: (ExtractorLink) -> Unit,
): Boolean {
    if (!url.startsWith("http") || isUnplayableUrl(url)) return false
    val siteQuality = Quality.height(label)
    var found = false
    val emit: (ExtractorLink) -> Unit = { link ->
        if (siteQuality != null && (link.quality == Qualities.Unknown.value || link.quality <= 0)) link.quality = siteQuality
        found = true
        callback(link)
    }
    suspend fun direct(name: String, video: Video, ref: String?, headers: Map<String, String> = emptyMap(), type: ExtractorLinkType? = null) =
        emitDirect(source, name, video.url, ref, video.label?.takeIf { Quality.height(it) != null } ?: label, emit, type, headers)

    if (Quality.isDirectVideo(url)) {
        direct(hostName(url), Video(url), referer)
        return true
    }
    val h = host(url)
    runCatching {
        when {
            h == "blogger.com" || h.endsWith(".blogger.com") -> {
                // The googlevideo links are tied to the user agent that loaded the page.
                val ua = mapOf("User-Agent" to USER_AGENT)
                HostParse.blogger(app.get(url, referer = referer, headers = ua).text).forEach { direct("Blogger", it, null, ua) }
            }
            h == "acefile.co" -> {
                val id = Regex("/(?:f|d|file|download|player)/(\\d+)").find(url)?.groupValues?.get(1)
                if (id != null) {
                    val player = "https://acefile.co/player/$id"
                    val local = HostParse.acefilePlayer(app.get(player, referer = referer).text)
                    if (local != null) {
                        val localUrl = URI(player).resolve(local).toString()
                        HostParse.acefileSources(app.get(localUrl, referer = player).text).forEach { v ->
                            direct("Acefile", v.copy(url = URI(localUrl).resolve(v.url).toString()), localUrl, type = ExtractorLinkType.VIDEO)
                        }
                    }
                }
            }
            h == "mp4upload.com" -> {
                val id = Regex("mp4upload\\.com/(?:embed-)?([a-z0-9]{12})").find(url)?.groupValues?.get(1)
                val embed = if (id != null) "https://www.mp4upload.com/embed-$id.html" else url
                HostParse.mp4upload(app.get(embed, referer = referer).text)?.let { direct("Mp4Upload", it, "https://www.mp4upload.com/") }
            }
            h == "yourupload.com" -> {
                val embed = url.replace("/watch/", "/embed/")
                HostParse.yourupload(app.get(embed, referer = referer).text)?.let { direct("YourUpload", it, embed) }
            }
            h == "filedon.co" -> {
                val slug = Regex("/(?:view|embed|d|f)/([A-Za-z0-9]+)").find(url)?.groupValues?.get(1)
                if (slug != null) {
                    val embed = "https://filedon.co/embed/$slug"
                    HostParse.filedon(app.get(embed, referer = referer).text)?.let { direct("Filedon", it, embed) }
                }
            }
            h == "pixeldrain.com" || h == "pixeldrain.dev" -> {
                // /u/<id> is a single file, /d/<id> a file in a user's filesystem; each has its own API path.
                Regex("/(u|d|api/file|api/filesystem)/([A-Za-z0-9]+)").find(url)?.let { m ->
                    val api = if (m.groupValues[1] == "d" || m.groupValues[1] == "api/filesystem") "filesystem" else "file"
                    direct("Pixeldrain", Video("https://pixeldrain.com/api/$api/${m.groupValues[2]}"), "https://pixeldrain.com/", type = ExtractorLinkType.VIDEO)
                }
            }
            h == "dropbox.com" || h.endsWith(".dropbox.com") -> {
                val file = Regex("([?&])dl=0").replace(url, "$1dl=1").let { if ("dl=1" in it) it else it + (if ('?' in it) "&" else "?") + "dl=1" }
                direct("Dropbox", Video(file), null, type = ExtractorLinkType.VIDEO)
            }
            h.startsWith("desustream.") && url.contains("/dstream/") -> {
                HostParse.desustream(app.get(url, referer = referer).text)?.let { direct("Desustream", it, url) }
            }
            h == "streamasia.live" || h.endsWith(".streamasia.live") -> {
                HostParse.streamasia(app.get(url, referer = referer).text)?.let { v ->
                    val resolved = URI(url).resolve(v.url).toString()
                    direct("StreamAsia", v.copy(url = resolved), "${origin(url)}/", type = ExtractorLinkType.M3U8)
                }
            }
            h in doodHosts || h.startsWith("dood.") -> {
                val embed = url.replace("/d/", "/e/")
                val html = app.get(embed, referer = referer).text
                HostParse.doodStream(html)?.let { d ->
                    val baseOrigin = origin(embed)
                    val passUrl = URI(embed).resolve(d.passMd5).toString()
                    val prefix = app.get(passUrl, referer = embed).text.trim()
                    if (prefix.startsWith("http")) {
                        val videoUrl = HostParse.doodVideoUrl(prefix, d.token)
                        direct("DoodStream", Video(videoUrl, d.label), "$baseOrigin/", type = ExtractorLinkType.VIDEO)
                    }
                }
            }
            else -> {
                loadExtractor(url, referer, subtitleCallback, emit)
                if (!found) {
                    // Unknown or renamed host: look for the player's sources on the page itself.
                    HostParse.jwSources(app.get(url, referer = referer).text).take(4).forEach { direct(hostName(url), it, "${origin(url)}/") }
                }
            }
        }
    }
    return found
}
