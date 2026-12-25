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
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicReference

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

private val streamtapeHosts = setOf(
    "streamtape.com", "streamtape.to", "streamtape.net", "streamtape.xyz", "streamtape.site",
    "shavetape.cash", "adblocktape.wiki", "tapewithadblock.org", "stape.fun", "strcloud.in",
)

private val mixdropHosts = setOf(
    "mixdrop.co", "mixdrop.to", "mixdrop.sx", "mixdrop.bz", "mixdrop.ch", "mixdrop.ag", "mixdrop.ps",
    "mixdrp.to", "mixdrp.co", "mdfx9dc8n.net", "mdbekjwqa.pw", "mdzsmutpcvykb.net",
)

private val htmlHeaders = mapOf(
    "User-Agent" to USER_AGENT,
    "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
)

private val putarinHosts = setOf("putarin.xyz", "puterin.biz")

private val earnvidsHosts = setOf("morencius.com")

private val lulustreamHosts = setOf("luplaylu.com")

private val redirectShortHosts = Regex(
    "(?i)^(?:link\\.|go\\.|out\\.)?desustream\\.|desudrive\\.|^(?:www\\.)?(?:bit\\.ly|cutt\\.ly|s\\.id|tinyurl\\.com|shortku\\.|ouo\\.io$)",
)

private val finalTargetHosts = Regex(
    "(?i)pixeldrain|gofile|mediafire|mega\\.nz|drive\\.google|krakenfiles|hxfile|acefile|filedon|odfiles|mp4upload|yourupload|streamtape|mixdrop|dood|playmogo|vidhide|filelions",
)

private val gofileTokenCache = AtomicReference<String?>(null)

private suspend fun gofileGuestToken(force: Boolean = false): String? {
    if (!force) gofileTokenCache.get()?.let { return it }
    val token = runCatching {
        val json = app.post(
            "https://api.gofile.io/accounts",
            headers = mapOf("User-Agent" to USER_AGENT, "Accept" to "application/json"),
        ).text
        Regex(""""token"\s*:\s*"([^"]+)"""").find(json)?.groupValues?.get(1)?.ifBlank { null }
    }.getOrNull() ?: return null
    gofileTokenCache.set(token)
    return token
}

/** Follows up to 5 HTTP 30x redirects or HTML meta-refresh hops for known shortener/safelink hosts. */
suspend fun unwrapRedirect(url: String, referer: String): String {
    if (!redirectShortHosts.containsMatchIn(host(url))) return url
    var current = url
    repeat(5) {
        val res = runCatching {
            app.get(current, referer = referer, allowRedirects = false)
        }.getOrNull() ?: return current
        val location = res.headers["location"]?.trim()?.ifBlank { null }
            ?: HostParse.metaRefresh(res.text)
            ?: return current
        val next = runCatching { URI(current).resolve(location).toString() }.getOrDefault(location)
        if (next == current) return current
        current = next
        if (finalTargetHosts.containsMatchIn(current)) return current
    }
    return current
}

/**
 * Resolves a player or file-host [url] into playable links. Hosts whose built-in CloudStream extractor no longer
 * matches the site are handled here; the rest go to CloudStream's extractors, and pages none of them know are
 * searched for a jwplayer/video source or one nested iframe hop. Links keep the resolution from the site's own
 * [label] when the host does not tell it.
 */
suspend fun emitLink(
    source: String,
    url: String,
    referer: String,
    label: String?,
    subtitleCallback: (SubtitleFile) -> Unit,
    callback: (ExtractorLink) -> Unit,
    depth: Int = 0,
): Boolean {
    if (!url.startsWith("http") || depth > 2 || isUnplayableUrl(url)) return false
    val targetUrl = if (depth == 0) unwrapRedirect(url, referer) else url
    if (!targetUrl.startsWith("http") || isUnplayableUrl(targetUrl)) return false

    val siteQuality = Quality.height(label)
    var found = false
    val emit: (ExtractorLink) -> Unit = { link ->
        if (siteQuality != null && (link.quality == Qualities.Unknown.value || link.quality <= 0)) link.quality = siteQuality
        found = true
        callback(link)
    }
    suspend fun direct(name: String, video: Video, ref: String?, headers: Map<String, String> = emptyMap(), type: ExtractorLinkType? = null) =
        emitDirect(source, name, video.url, ref, video.label?.takeIf { Quality.height(it) != null } ?: label, emit, type, headers)

    if (Quality.isDirectVideo(targetUrl)) {
        direct(hostName(targetUrl), Video(targetUrl), referer)
        return true
    }
    val h = host(targetUrl)
    runCatching {
        when {
            h == "blogger.com" || h.endsWith(".blogger.com") -> {
                // The googlevideo links are tied to the user agent that loaded the page.
                val ua = mapOf("User-Agent" to USER_AGENT)
                HostParse.blogger(app.get(targetUrl, referer = referer, headers = ua).text).forEach { direct("Blogger", it, null, ua) }
            }
            h == "gofile.io" || h.endsWith(".gofile.io") -> {
                val id = HostParse.gofileContentId(targetUrl)
                if (id != null) {
                    var token = gofileGuestToken()
                    if (token != null) {
                        var json = app.get(
                            "https://api.gofile.io/contents/$id?wt=4fd6sg89d7s6",
                            referer = "https://gofile.io/",
                            headers = mapOf("User-Agent" to USER_AGENT, "Authorization" to "Bearer $token", "Accept" to "application/json"),
                        ).text
                        if ("error-notPremium" in json || "error-tokenInvalid" in json) {
                            token = gofileGuestToken(force = true)
                            if (token != null) {
                                json = app.get(
                                    "https://api.gofile.io/contents/$id?wt=4fd6sg89d7s6",
                                    referer = "https://gofile.io/",
                                    headers = mapOf("User-Agent" to USER_AGENT, "Authorization" to "Bearer $token", "Accept" to "application/json"),
                                ).text
                            }
                        }
                        if (token != null) {
                            val headers = mapOf("User-Agent" to USER_AGENT, "Cookie" to "accountToken=$token")
                            HostParse.gofileFiles(json).forEach { v -> direct("Gofile", v, "https://gofile.io/", headers) }
                        }
                    }
                }
            }
            h == "mediafire.com" || h.endsWith(".mediafire.com") -> {
                HostParse.mediafire(app.get(targetUrl, referer = referer, headers = mapOf("User-Agent" to USER_AGENT)).text)?.let {
                    direct("MediaFire", it, targetUrl)
                }
            }
            h == "krakenfiles.com" || h.endsWith(".krakenfiles.com") -> {
                val html = app.get(targetUrl, referer = referer, headers = mapOf("User-Agent" to USER_AGENT)).text
                val directVideo = HostParse.krakenfilesDirect(html)
                if (directVideo != null) {
                    direct("KrakenFiles", directVideo, targetUrl)
                } else {
                    HostParse.krakenfilesForm(html)?.let { (action, formToken) ->
                        val postUrl = URI(targetUrl).resolve(action).toString()
                        val json = app.post(
                            postUrl,
                            data = mapOf("token" to formToken),
                            referer = targetUrl,
                            headers = mapOf("User-Agent" to USER_AGENT, "X-Requested-With" to "XMLHttpRequest"),
                        ).text
                        HostParse.krakenfilesJsonUrl(json)?.let { direct("KrakenFiles", Video(it), targetUrl) }
                    }
                }
            }
            h == "acefile.co" -> {
                val id = Regex("/(?:f|d|file|download|player)/(\\d+)").find(targetUrl)?.groupValues?.get(1)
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
            h == "mp4upload.com" || h == "mp4upload.to" -> {
                val id = Regex("mp4upload\\.(?:com|to)/(?:embed-)?([a-z0-9]{12})").find(targetUrl)?.groupValues?.get(1)
                val embed = if (id != null) "https://www.mp4upload.com/embed-$id.html" else targetUrl
                HostParse.mp4upload(app.get(embed, referer = referer).text)?.let { direct("Mp4Upload", it, "https://www.mp4upload.com/") }
            }
            h == "yourupload.com" -> {
                val embed = targetUrl.replace("/watch/", "/embed/")
                HostParse.yourupload(app.get(embed, referer = referer).text)?.let { direct("YourUpload", it, embed) }
            }
            h == "filedon.co" -> {
                val slug = Regex("/(?:view|embed|d|f)/([A-Za-z0-9]+)").find(targetUrl)?.groupValues?.get(1)
                if (slug != null) {
                    val embed = "https://filedon.co/embed/$slug"
                    HostParse.filedon(app.get(embed, referer = referer).text)?.let { direct("Filedon", it, embed) }
                }
            }
            h == "pixeldrain.com" || h == "pixeldrain.dev" || h == "pixeldrain.net" -> {
                // /u/<id> is a single file, /d/<id> a file in a user's filesystem; each has its own API path.
                Regex("/(u|d|api/file|api/filesystem)/([A-Za-z0-9]+)").find(targetUrl)?.let { m ->
                    val api = if (m.groupValues[1] == "d" || m.groupValues[1] == "api/filesystem") "filesystem" else "file"
                    direct("Pixeldrain", Video("https://pixeldrain.com/api/$api/${m.groupValues[2]}"), "https://pixeldrain.com/", type = ExtractorLinkType.VIDEO)
                }
            }
            h == "dropbox.com" || h.endsWith(".dropbox.com") -> {
                val file = Regex("([?&])dl=0").replace(targetUrl, "$1dl=1").let { if ("dl=1" in it) it else it + (if ('?' in it) "&" else "?") + "dl=1" }
                direct("Dropbox", Video(file), null, type = ExtractorLinkType.VIDEO)
            }
            h.startsWith("desustream.") -> {
                val html = app.get(targetUrl, referer = referer).text
                val video = HostParse.desustream(html)
                if (video != null) {
                    direct("Desustream", video, targetUrl)
                } else if (depth < 2) {
                    HostParse.innerIframe(html)?.let { iframe ->
                        val next = URI(targetUrl).resolve(iframe).toString()
                        if (next != targetUrl && emitLink(source, next, targetUrl, label, subtitleCallback, emit, depth + 1)) found = true
                    }
                }
            }
            h == "streamasia.live" || h.endsWith(".streamasia.live") -> {
                HostParse.streamasia(app.get(targetUrl, referer = referer).text)?.let { v ->
                    val resolved = URI(targetUrl).resolve(v.url).toString()
                    direct("StreamAsia", v.copy(url = resolved), "${origin(targetUrl)}/", type = ExtractorLinkType.M3U8)
                }
            }
            h == "oppafile.org" || h.endsWith(".oppafile.org") -> {
                val baseOrigin = origin(targetUrl)
                val html = app.get(targetUrl, referer = referer, headers = htmlHeaders).text
                val headers = mapOf(
                    "User-Agent" to USER_AGENT,
                    "Accept" to "*/*",
                    "Origin" to baseOrigin,
                    "Sec-Fetch-Dest" to "video",
                    "Sec-Fetch-Mode" to "cors",
                    "Sec-Fetch-Site" to "same-origin",
                )
                HostParse.oppafile(html, targetUrl).forEach { v ->
                    val linkType = if (".m3u8" in v.url) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO
                    direct("OppaFile", v, targetUrl, headers = headers, type = linkType)
                }
            }
            h in putarinHosts -> {
                val baseOrigin = origin(targetUrl)
                val ua = mapOf("User-Agent" to USER_AGENT)
                val html = app.get(targetUrl, referer = referer, headers = htmlHeaders).text
                HostParse.putarinConfig(html)?.let { cfg ->
                    val keyUrl = "$baseOrigin/api/pk?n=${URLEncoder.encode(cfg.nonce, "UTF-8")}"
                    val keyHex = app.get(keyUrl, referer = targetUrl, headers = ua).text.trim()
                    HostParse.putarinDecrypt(cfg.data, keyHex, targetUrl)?.let { v ->
                        direct("Putarin", v, "$baseOrigin/", headers = ua, type = ExtractorLinkType.M3U8)
                    }
                }
            }
            h in earnvidsHosts -> {
                val html = app.get(targetUrl, referer = referer, headers = htmlHeaders).text
                HostParse.jwSources(html, targetUrl).take(4).forEach { direct("EarnVids", it, "${origin(targetUrl)}/") }
            }
            h in lulustreamHosts -> {
                val html = app.get(targetUrl, referer = referer, headers = htmlHeaders).text
                HostParse.jwSources(html, targetUrl).take(4).forEach { direct("LuluStream", it, "${origin(targetUrl)}/") }
            }
            h == "player.nunadrama.sbs" -> {
                val id = HostParse.dailymotionWrapperId(targetUrl)
                if (id != null) {
                    loadExtractor("https://www.dailymotion.com/embed/video/$id", targetUrl, subtitleCallback, emit)
                }
            }
            h in streamtapeHosts || h.startsWith("streamtape.") -> {
                val embed = targetUrl.replace("/v/", "/e/")
                HostParse.streamtape(app.get(embed, referer = referer, headers = mapOf("User-Agent" to USER_AGENT)).text)?.let {
                    direct("Streamtape", it, "${origin(embed)}/", type = ExtractorLinkType.VIDEO)
                }
            }
            h in mixdropHosts || h.startsWith("mixdrop.") -> {
                val embed = targetUrl.replace("/f/", "/e/")
                HostParse.mixdrop(app.get(embed, referer = referer, headers = mapOf("User-Agent" to USER_AGENT)).text)?.let {
                    direct("Mixdrop", it, "${origin(embed)}/")
                }
            }
            h in doodHosts || h.startsWith("dood.") -> {
                val embed = targetUrl.replace("/d/", "/e/")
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
                loadExtractor(targetUrl, referer, subtitleCallback, emit)
                if (!found) {
                    // Unknown or renamed host: look for the player's sources on the page itself, then 1 nested iframe.
                    val html = app.get(targetUrl, referer = referer, headers = htmlHeaders).text
                    val sources = HostParse.jwSources(html, targetUrl).take(4)
                    if (sources.isNotEmpty()) {
                        sources.forEach { direct(hostName(targetUrl), it, "${origin(targetUrl)}/") }
                    } else if (depth < 1) {
                        HostParse.innerIframe(html)?.let { iframe ->
                            val next = URI(targetUrl).resolve(iframe).toString()
                            if (next != targetUrl && emitLink(source, next, targetUrl, label, subtitleCallback, emit, depth + 1)) found = true
                        }
                    }
                }
            }
        }
    }
    return found
}
