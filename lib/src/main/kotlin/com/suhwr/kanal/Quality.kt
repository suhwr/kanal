package com.suhwr.kanal

object Quality {
    private val height = Regex("(?i)(?<!\\d)(2160|1440|1080|720|576|480|360|240|144)\\s*p?(?!\\d)")
    private val named = Regex("(?i)\\b(4k|uhd|fhd)\\b")

    /** Video height from a label such as "Mp4 720p", "1080p [1]" or "FHD", or null when the label has none. */
    fun height(label: String?): Int? {
        if (label.isNullOrBlank()) return null
        height.find(label)?.let { return it.groupValues[1].toInt() }
        return when (named.find(label)?.value?.lowercase()) {
            "4k", "uhd" -> 2160
            "fhd" -> 1080
            else -> null
        }
    }

    private val directVideo = Regex("(?i)\\.(mp4|mkv|webm|m3u8)(\\?|#|$)|googlevideo\\.com/videoplayback")

    /** True for URLs that point at a video file or HLS playlist rather than a host page. */
    fun isDirectVideo(url: String): Boolean = directVideo.containsMatchIn(url)
}
