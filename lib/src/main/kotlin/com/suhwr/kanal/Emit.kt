package com.suhwr.kanal

import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink

/** Sends a playable file URL straight to the player, labelled with the resolution from [label]. */
suspend fun emitDirect(source: String, name: String, url: String, referer: String, label: String?, callback: (ExtractorLink) -> Unit) {
    val type = if (url.contains(".m3u8", ignoreCase = true)) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO
    val quality = Quality.height(label)
    callback(newExtractorLink(source, listOfNotNull(name, quality?.let { "${it}p" }).joinToString(" "), url, type) {
        this.referer = referer
        this.quality = quality ?: Qualities.Unknown.value
    })
}

/**
 * Resolves [url] with CloudStream's built-in extractors. When an extractor cannot tell the resolution,
 * the one from the site's own [label] (e.g. "720p") is used instead. Direct video files are passed through.
 */
suspend fun emitLink(
    source: String,
    url: String,
    referer: String,
    label: String?,
    subtitleCallback: (SubtitleFile) -> Unit,
    callback: (ExtractorLink) -> Unit,
): Boolean {
    if (Quality.isDirectVideo(url)) {
        emitDirect(source, source, url, referer, label, callback)
        return true
    }
    val quality = Quality.height(label)
    return loadExtractor(url, referer, subtitleCallback) { link ->
        if (quality != null && (link.quality == Qualities.Unknown.value || link.quality <= 0)) link.quality = quality
        callback(link)
    }
}
