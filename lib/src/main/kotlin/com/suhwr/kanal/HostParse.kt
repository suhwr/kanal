package com.suhwr.kanal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.net.URLDecoder
import java.util.Base64

/** A video file or playlist found on a host page, with the resolution label the host gives it. */
data class Video(val url: String, val label: String? = null)

/** Parsed DoodStream embed details when the page serves a `pass_md5` endpoint. */
data class DoodEmbed(val passMd5: String, val token: String, val label: String? = null)

/** Page parsing for the video hosts the providers link to. No network here, so it is unit tested on saved pages. */
object HostParse {
    private val mapper = jacksonObjectMapper()
    private val unicodeEscape = Regex("""\\u([0-9a-fA-F]{4})""")
    private val googleVideo = Regex("""https://[a-z0-9.-]+\.googlevideo\.com/videoplayback[^"'\s\\<>]+""")
    private val itag = Regex("""[?&]itag=(\d+)""")
    private val sourceTag = Regex("""<source[^>]+src=["']([^"']+)["']""")
    private val videoTag = Regex("""<video[^>]+src=["']([^"']+)["']""")
    private val fileField = Regex("""["']?file["']?\s*:\s*["']([^"']+)["']""")
    private val fileWithLabel = Regex("""\{[^{}]*?file\s*["']?\s*:\s*["']([^"']+)["'][^{}]*?\}""")
    private val labelField = Regex("""["']?label["']?\s*:\s*["']([^"']*)["']""")
    private val hlsField = Regex(""""(hls\d*)"\s*:\s*"([^"]+)"""")
    private val anyMedia = Regex("""https?://[^"'\s<>\\]+\.(?:mp4|m3u8|mkv|webm)(?:\?[^"'\s<>\\]*)?""")
    private val notVideo = Regex("""(?i)\.(?:jpe?g|png|gif|webp|svg|vtt|srt|css|js)(?:\?|$)|get_slides|/thumb""")
    private val atobJson = Regex("""atob\(\s*["']([A-Za-z0-9+/=]+)["']\s*\)""")

    private fun clean(url: String) = url.replace("\\/", "/").replace("&amp;", "&").trim()

    private fun isVideo(url: String) = url.startsWith("http") && !notVideo.containsMatchIn(url)

    /** Blogger's player page: googlevideo URLs in escaped JSON, one per format (itag 18 = 360p, 22 = 720p, 37 = 1080p). */
    fun blogger(html: String): List<Video> {
        val text = unicodeEscape.replace(Parser.unescapeEntities(html, false)) { it.groupValues[1].toInt(16).toChar().toString() }
            .replace("\\/", "/")
        return googleVideo.findAll(text).map { it.value }.distinctBy { itag.find(it)?.groupValues?.get(1) ?: it }.map { url ->
            val label = when (itag.find(url)?.groupValues?.get(1)) {
                "18" -> "360p"
                "22" -> "720p"
                "37" -> "1080p"
                else -> null
            }
            Video(url, label)
        }.toList()
    }

    /** Acefile's `/player/<id>` page: the default mirror's `/local/<id>?key=...` path. */
    fun acefilePlayer(html: String): String? {
        val doc = Jsoup.parse(html)
        return (doc.selectFirst("[data-holder=default][data-video]") ?: doc.select("[data-holder][data-video]").firstOrNull { it.attr("data-video").length > 5 })
            ?.attr("data-video")?.ifBlank { null }
    }

    /** Acefile's `/local/<id>` page: jwplayer sources given as base64 JSON. Paths are relative to acefile.co. */
    fun acefileSources(html: String): List<Video> = atobJson.findAll(html).flatMap { m ->
        val json = runCatching { String(Base64.getDecoder().decode(m.groupValues[1])) }.getOrNull() ?: return@flatMap emptySequence()
        val node = runCatching { mapper.readTree(json) }.getOrNull() ?: return@flatMap emptySequence()
        (if (node.isArray) node.asSequence() else sequenceOf(node)).mapNotNull { s: JsonNode ->
            s.path("file").asText(null)?.ifBlank { null }?.let { Video(clean(it), s.path("label").asText(null)) }
        }
    }.toList()

    /** Mp4Upload embed: a plain `<video src>` now, a jwplayer `src:` setting on older pages. */
    fun mp4upload(html: String): Video? {
        val text = Unpacker.expand(html)
        val url = videoTag.find(text)?.groupValues?.get(1)
            ?: Regex("""src\s*:\s*"([^"]+\.mp4[^"]*)"""").find(text)?.groupValues?.get(1)
            ?: Regex("""player\.src\(\s*"([^"]+)""").find(text)?.groupValues?.get(1)
            ?: return null
        val title = Jsoup.parse(html).title()
        return Video(clean(url), Regex("""\.(\d{3,4})\.mp4""").find(title)?.groupValues?.get(1)?.let { "${it}p" })
    }

    /** YourUpload embed: `jwplayerOptions = { file: '...' }`; the page title ends with `.<height>.mp4`. */
    fun yourupload(html: String): Video? {
        val opts = html.substringAfter("jwplayerOptions", "").ifEmpty { return null }
        val url = Regex("""file\s*:\s*['"]([^'"]+)['"]""").find(opts)?.groupValues?.get(1) ?: return null
        val title = Jsoup.parse(html).title()
        return Video(clean(url), Regex("""\.(\d{3,4})\.mp4""").find(title)?.groupValues?.get(1)?.let { "${it}p" })
    }

    /** Filedon embed: Inertia props with the file URL (or an HLS playlist once transcoded) and the file name. */
    fun filedon(html: String): Video? {
        val raw = Jsoup.parse(html).selectFirst("[data-page]")?.attr("data-page") ?: return null
        val props = runCatching { mapper.readTree(raw).path("props") }.getOrNull() ?: return null
        val hls = props.path("media").path("hls_url").asText(null)?.ifBlank { null }?.takeIf { it != "null" }
        val url = hls ?: props.path("url").asText(null)?.ifBlank { null } ?: return null
        return Video(url, props.path("files").path("name").asText(null))
    }

    /** Desustream players: `<source src>`, a jwplayer `file:` or a `videoURL = "..."` constant, depending on the server. */
    fun desustream(html: String): Video? {
        val url = sourceTag.find(html)?.groupValues?.get(1)
            ?: fileField.findAll(html).map { it.groupValues[1] }.firstOrNull { isVideo(it) }
            ?: anyMedia.find(html)?.value
            ?: return null
        return Video(clean(url))
    }

    /** StreamAsia `/e/<id>` wrapper: an inner `/player/?...&src=<encoded-m3u8-path>&title=...` iframe. */
    fun streamasia(html: String): Video? {
        val iframeSrc = Jsoup.parse(html).selectFirst("iframe[src]")?.attr("src")?.trim() ?: return null
        val query = iframeSrc.substringAfter('?', "").ifEmpty { return null }
        val params = query.split('&').mapNotNull { part ->
            val i = part.indexOf('=')
            if (i <= 0) null else part.substring(0, i) to runCatching {
                URLDecoder.decode(part.substring(i + 1), "UTF-8")
            }.getOrDefault(part.substring(i + 1))
        }.toMap()
        val m3u8 = params["src"]?.trim()?.ifBlank { null } ?: return null
        val title = params["title"]?.trim()?.ifBlank { null }
        return Video(m3u8, title)
    }

    private val doodPassMd5 = Regex("""/pass_md5/[^'"\s<>]+""")
    private val doodToken = Regex("""\?token=([A-Za-z0-9_-]+)""")
    private val doodChars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

    /**
     * DoodStream & mirror embeds (`playmogo.com`, `my3cloud.com`, `dood.*`, ...): extracts the `/pass_md5/...`
     * endpoint, token, and resolution label from `<title>`. Returns null when the page has no `pass_md5` endpoint.
     */
    fun doodStream(html: String): DoodEmbed? {
        val passMd5 = doodPassMd5.find(html)?.value ?: return null
        val token = doodToken.find(html)?.groupValues?.get(1)
            ?: passMd5.substringAfterLast('/').ifBlank { return null }
        val title = Jsoup.parse(html).title().ifBlank { null }
        return DoodEmbed(passMd5, token, title)
    }

    /** Builds the playable DoodStream URL from the `/pass_md5/` response prefix and token. */
    fun doodVideoUrl(prefix: String, token: String, nowMs: Long = System.currentTimeMillis()): String {
        val rand = (1..10).map { doodChars.random() }.joinToString("")
        return "$prefix$rand?token=$token&expiry=$nowMs"
    }

    /**
     * Generic jwplayer/video.js page, packed or not: `sources: [{file, label}]` entries and the `"hls2": "..."`
     * map that VidHide-style hosts use. Images and subtitles are skipped.
     */
    fun jwSources(html: String): List<Video> {
        val text = Unpacker.expand(html)
        val labelled = fileWithLabel.findAll(text).map { m ->
            Video(clean(m.groupValues[1]), labelField.find(m.value)?.groupValues?.get(1)?.ifBlank { null })
        }
        val hls = hlsField.findAll(text).sortedBy { if (it.groupValues[1] == "hls2") 0 else 1 }.map { Video(clean(it.groupValues[2])) }.take(1)
        val tags = (sourceTag.findAll(text) + videoTag.findAll(text)).map { Video(clean(it.groupValues[1])) }
        val loose = anyMedia.findAll(text).map { Video(clean(it.value)) }
        return (labelled + hls + tags + loose).filter { it.url.startsWith("http") && !notVideo.containsMatchIn(it.url) }
            .distinctBy { it.url }.toList()
    }
}

/** Hosts that only work in a browser (captcha, client-side decryption) or are just link lists. */
private val unplayable = Regex(
    "(?i)//(?:[^/]*\\.)?(?:mega\\.nz|mega\\.co\\.nz|vikingfile\\.com|vik1ngf1le\\.[a-z]+|buzzheavier\\.com|mirrored\\.to|" +
        "letsupload\\.[a-z]+|transfer\\.it|zippyshare\\.com|abyssplayer\\.com|abysscdn\\.com|hydrax\\.net|playhydrax\\.com|short\\.icu)/"
)

/** True when [url] is a host that cannot play inside CloudStream, so it is not offered at all. */
fun isUnplayableUrl(url: String): Boolean = unplayable.containsMatchIn(url)
