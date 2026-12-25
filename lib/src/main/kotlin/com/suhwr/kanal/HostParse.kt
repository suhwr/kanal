package com.suhwr.kanal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** A video file or playlist found on a host page, with the resolution label the host gives it. */
data class Video(val url: String, val label: String? = null)

/** Parsed DoodStream embed details when the page serves a `pass_md5` endpoint. */
data class DoodEmbed(val passMd5: String, val token: String, val label: String? = null)

/** Encrypted player config embedded by Putarin/Puterin pages (`window.__PX`). */
data class PutarinConfig(val nonce: String, val data: String)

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
    private val hlsField = Regex("""["']?(hls\d*)["']?\s*:\s*["']([^"']+)["']""")
    private val anyMedia = Regex("""https?://[^"'\s<>\\]+\.(?:mp4|m3u8|mkv|webm)(?:\?[^"'\s<>\\]*)?""")
    private val notVideo = Regex("""(?i)\.(?:jpe?g|png|gif|webp|svg|vtt|srt|css|js)(?:\?|$)|get_slides|/thumb""")
    private val atobJson = Regex("""atob\(\s*["']([A-Za-z0-9+/=]+)["']\s*\)""")
    private val badIframe = Regex("""(?i)about:blank|ads|banner|facebook|twitter|disqus|cbox|chatango|recaptcha|challenges\.cloudflare|doubleclick|googlesyndication|googletagmanager""")
    private val mediafireDirect = Regex("""https?://download\d*\.mediafire\.com/[^"'\s<>\\]+""")
    private val mixdropWurl = Regex("""MDCore\.wurl\s*=\s*["']([^"']+)["']""")
    private val metaRefreshRegex = Regex("""(?i)<meta[^>]+http-equiv\s*=\s*["']?refresh["']?[^>]+content\s*=\s*["'][^"']*url\s*=\s*([^"'\s>]+)""")
    private val tapeAssign = Regex("""(?i)document\.getElementById\(\s*['"](?:no)?robotlink['"]\s*\)\.innerHTML\s*=\s*(.+?);""")
    private val tapePart = Regex("""['"]([^'"]+)['"]\)?(?:\.substring\((\d+)\))?""")
    private val videoMimeOrExt = Regex("""(?i)(?:^video/|\.(?:mp4|mkv|webm|m3u8|avi|mov)$)""")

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
    private val oppaConfig = Regex("""(?:var|let|const)\s+C\s*=\s*(\{.*?\});""", RegexOption.DOT_MATCHES_ALL)
    private val putarinPx = Regex("""window\.__PX\s*=\s*(\{.*?\});""", RegexOption.DOT_MATCHES_ALL)
    private val resolutionPair = Regex("""(\d{3,4})\s*[x×]\s*(\d{3,4})""")

    /** OppaFile (`oppafile.org`) embed: reads `var C = { sources: [...] }` and skips audio-only tracks. */
    fun oppafile(html: String, baseUrl: String): List<Video> {
        val raw = oppaConfig.find(html)?.groupValues?.get(1) ?: return emptyList()
        val sources = runCatching { mapper.readTree(raw).path("sources") }.getOrNull() ?: return emptyList()
        if (!sources.isArray) return emptyList()
        val out = mutableListOf<Video>()
        sources.elements().forEach { item ->
            val kind = item.path("kind").asText("").trim().lowercase()
            val mime = item.path("mime").asText("").trim().lowercase()
            if (kind == "audio" || mime.startsWith("audio/")) return@forEach
            val path = item.path("url").asText("").trim().ifBlank { return@forEach }
            val withInline = if (kind != "hls" && "/api/v1/media/" in path && "inline=1" !in path) {
                path + (if ('?' in path) "&" else "?") + "inline=1"
            } else path
            val resolved = runCatching { URI(baseUrl).resolve(clean(withInline)).toString() }.getOrDefault(clean(withInline))
            if (!resolved.startsWith("http")) return@forEach
            val resText = item.path("res").asText("").trim()
            val labelText = item.path("label").asText("").trim()
            val heightLabel = resolutionPair.find(resText)?.groupValues?.get(2)?.let { "${it}p" }
                ?: resolutionPair.find(labelText)?.groupValues?.get(2)?.let { "${it}p" }
                ?: labelText.ifBlank { null }
            out += Video(resolved, heightLabel)
        }
        return out.distinctBy { it.url }
    }

    /** Putarin/Puterin embed: extracts `{n, d}` from `window.__PX`. */
    fun putarinConfig(html: String): PutarinConfig? {
        val raw = putarinPx.find(html)?.groupValues?.get(1) ?: return null
        val node = runCatching { mapper.readTree(raw) }.getOrNull() ?: return null
        val nonce = node.path("n").asText("").trim().ifBlank { return null }
        val data = node.path("d").asText("").trim().ifBlank { return null }
        return PutarinConfig(nonce, data)
    }

    /** Decrypts Putarin/Puterin AES-256-GCM config payload using the hex key returned by `/api/pk`. */
    fun putarinDecrypt(dataBase64: String, keyHex: String, baseUrl: String): Video? {
        val hex = keyHex.trim()
        if (hex.length != 64) return null
        val keyBytes = ByteArray(32)
        for (i in 0 until 32) {
            val hi = hex[i * 2].digitToIntOrNull(16) ?: return null
            val lo = hex[i * 2 + 1].digitToIntOrNull(16) ?: return null
            keyBytes[i] = ((hi shl 4) or lo).toByte()
        }
        val raw = runCatching { Base64.getDecoder().decode(dataBase64.trim()) }.getOrNull() ?: return null
        if (raw.size <= 28) return null
        val plain = runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, raw, 0, 12))
            String(cipher.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
        }.getOrNull() ?: return null
        val fileRaw = runCatching { mapper.readTree(plain).path("file").asText("").trim() }.getOrNull()
        if (fileRaw.isNullOrBlank()) return null
        val resolved = runCatching { URI(baseUrl).resolve(clean(fileRaw)).toString() }.getOrDefault(clean(fileRaw))
        return if (resolved.startsWith("http")) Video(resolved) else null
    }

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

    /** Gofile content ID from `/d/<id>` or `?c=<id>`. */
    fun gofileContentId(url: String): String? =
        Regex("""gofile\.io/d/([A-Za-z0-9]+)""").find(url)?.groupValues?.get(1)
            ?: Regex("""[?&]c=([A-Za-z0-9]+)""").find(url)?.groupValues?.get(1)

    /** Direct video entries from Gofile's `/contents/<id>` API response. */
    fun gofileFiles(json: String): List<Video> {
        val children = runCatching { mapper.readTree(json).path("data").path("children") }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Video>()
        children.elements().forEach { item ->
            if (item.path("type").asText() != "file") return@forEach
            val link = item.path("link").asText("").trim().ifBlank { return@forEach }
            val fileName = item.path("name").asText("").trim().ifBlank { null }
            val mime = item.path("mimetype").asText("")
            val isVideo = videoMimeOrExt.containsMatchIn(mime) || (fileName != null && videoMimeOrExt.containsMatchIn(fileName))
            if (isVideo && link.startsWith("http")) out += Video(link, fileName)
        }
        return out
    }

    /** MediaFire download page: `#downloadButton`, `aria-label="Download file"`, or direct `download*.mediafire.com` URL. */
    fun mediafire(html: String): Video? {
        val doc = Jsoup.parse(html)
        val btn = doc.selectFirst("a#downloadButton[href], a[aria-label='Download file'][href]")
        val url = btn?.attr("href")?.trim()?.takeIf { it.startsWith("http") }
            ?: mediafireDirect.find(html)?.value?.let { clean(it) }
            ?: return null
        val name = TextClean.cleanText(doc.selectFirst(".dl-btn-label, .filename, div.dl-info div.name")?.text()).ifBlank { null }
            ?: doc.title().ifBlank { null }
        return Video(clean(url), name)
    }

    /** KrakenFiles direct `<video><source src>` when available on the page itself. */
    fun krakenfilesDirect(html: String): Video? {
        val doc = Jsoup.parse(html)
        val el = doc.selectFirst("video source[src], video[src]") ?: return null
        val raw = el.attr("src").trim().ifBlank { return null }
        val src = if (raw.startsWith("//")) "https:$raw" else raw
        val title = TextClean.cleanText(doc.selectFirst("h5.coin-name, .file-name")?.text()).ifBlank { doc.title().ifBlank { null } }
        return Video(clean(src), title)
    }

    /** KrakenFiles POST download form (`action`, `token`). */
    fun krakenfilesForm(html: String): Pair<String, String>? {
        val doc = Jsoup.parse(html)
        val form = doc.selectFirst("form#dl-form[action], form[action*='download'][method=post]") ?: return null
        val action = form.attr("action").trim().ifBlank { return null }
            .let { if (it.startsWith("//")) "https:$it" else it }
        val token = form.selectFirst("input[name=token]")?.attr("value")?.trim()?.ifBlank { null } ?: return null
        return action to token
    }

    /** Extracts the direct file URL from KrakenFiles' POST JSON answer. */
    fun krakenfilesJsonUrl(json: String): String? = runCatching {
        val node = mapper.readTree(json)
        node.path("url").asText("").trim().takeIf { it.startsWith("http") || it.startsWith("//") }
            ?.let { if (it.startsWith("//")) "https:$it" else it }
    }.getOrNull()

    /** Streamtape mirror embeds: reconstructs the `get_video` URL from `norobotlink` / `robotlink`. */
    fun streamtape(html: String): Video? {
        val expr = tapeAssign.find(html)?.groupValues?.get(1) ?: return null
        val parts = expr.split('+').mapNotNull { chunk ->
            val m = tapePart.find(chunk.trim()) ?: return@mapNotNull null
            val raw = m.groupValues[1]
            val skip = m.groupValues[2].toIntOrNull() ?: 0
            if (skip in 0..raw.length) raw.substring(skip) else raw
        }
        var url = parts.joinToString("").trim()
        if (url.isEmpty()) return null
        if (url.startsWith("//")) url = "https:$url"
        else if (!url.startsWith("http")) url = "https://${url.trimStart('/')}"
        if ("stream=1" !in url) url += if ('?' in url) "&stream=1" else "?stream=1"
        val title = Jsoup.parse(html).selectFirst("meta[name=og:title], meta[property=og:title]")?.attr("content")?.ifBlank { null }
            ?: Jsoup.parse(html).title().ifBlank { null }
        return Video(clean(url), title)
    }

    /** Mixdrop mirror embeds: packed `MDCore.wurl = "//..."`. */
    fun mixdrop(html: String): Video? {
        val text = Unpacker.expand(html)
        var raw = mixdropWurl.find(text)?.groupValues?.get(1)?.trim()?.ifBlank { null } ?: return null
        if (raw.startsWith("//")) raw = "https:$raw"
        val title = Jsoup.parse(html).title().ifBlank { null }
        return Video(clean(raw), title)
    }

    /** `<meta http-equiv="refresh" content="0;url=...">` redirect target if present. */
    fun metaRefresh(html: String): String? =
        metaRefreshRegex.find(html)?.groupValues?.get(1)?.trim('"', '\'', ' ')?.ifBlank { null }

    private val dailymotionVideoParam = Regex("""[?&]video=([A-Za-z0-9]+)""")

    /** Video ID from Dailymotion wrapper embeds such as `player.nunadrama.sbs/index.php?video=<id>`. */
    fun dailymotionWrapperId(url: String): String? =
        dailymotionVideoParam.find(url)?.groupValues?.get(1)?.ifBlank { null }

    /** First usable non-ad/social inner iframe source inside a wrapper player page. */
    fun innerIframe(html: String): String? = Jsoup.parse(html).select("iframe").mapNotNull { f ->
        listOf("src", "data-src", "data-litespeed-src")
            .map { f.attr(it).trim() }
            .firstOrNull { it.isNotBlank() && !badIframe.containsMatchIn(it) }
    }.firstOrNull()

    /**
     * Generic jwplayer/video.js page, packed or not: `sources: [{file, label}]` entries, `hls2`/`hls3`/`hls4`,
     * `MDCore.wurl`, base64-encoded `atob("...")` media URLs, and `<source>`/`<video>` tags. Images and subtitles are skipped.
     */
    fun jwSources(html: String, baseUrl: String? = null): List<Video> {
        val text = Unpacker.expand(html)
        fun abs(u: String): String {
            val c = clean(u)
            return when {
                c.startsWith("http") -> c
                c.startsWith("//") -> "https:$c"
                !baseUrl.isNullOrBlank() -> runCatching { java.net.URI(baseUrl).resolve(c).toString() }.getOrDefault(c)
                else -> c
            }
        }
        val labelled = fileWithLabel.findAll(text).map { m ->
            Video(abs(m.groupValues[1]), labelField.find(m.value)?.groupValues?.get(1)?.ifBlank { null })
        }
        val hls = hlsField.findAll(text).sortedBy {
            when (it.groupValues[1]) {
                "hls4" -> 0
                "hls3" -> 1
                "hls2" -> 2
                else -> 3
            }
        }.map { Video(abs(it.groupValues[2])) }.take(3)
        val mix = mixdropWurl.findAll(text).map { Video(abs(it.groupValues[1])) }
        val decoded = atobJson.findAll(text).mapNotNull { m ->
            val raw = runCatching { String(Base64.getDecoder().decode(m.groupValues[1])) }.getOrNull()?.trim() ?: return@mapNotNull null
            anyMedia.find(raw)?.value?.let { Video(abs(it)) }
        }
        val tags = (sourceTag.findAll(text) + videoTag.findAll(text)).map { Video(abs(it.groupValues[1])) }
        val loose = anyMedia.findAll(text).map { Video(abs(it.value)) }
        return (labelled + hls + mix + decoded + tags + loose)
            .filter { it.url.startsWith("http") && !notVideo.containsMatchIn(it.url) }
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
