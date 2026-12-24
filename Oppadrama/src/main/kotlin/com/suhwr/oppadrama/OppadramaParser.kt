package com.suhwr.oppadrama

import com.suhwr.kanal.Info
import java.net.URLEncoder

/** Site-specific helpers for Oppadrama (built on top of the shared [com.suhwr.kanal.Theme] parser). */
object OppadramaParser {
    fun searchUrl(base: String, query: String): String =
        "${base.trimEnd('/')}/?s=${URLEncoder.encode(query, "UTF-8")}"

    fun pageUrl(template: String, page: Int): String {
        val raw = template.replace("{page}", page.toString())
        return if (page == 1) raw.replace(Regex("/page/1/?$"), "/") else raw
    }

    /** True when the parsed series/post info represents a single movie rather than a multi-episode drama. */
    fun isMovieDetail(info: Info, pageUrl: String): Boolean {
        val typeText = info.type.orEmpty().lowercase()
        if (info.episodes.isEmpty()) return true
        if (info.episodes.size == 1) {
            val epUrl = info.episodes[0].url.lowercase()
            if ("movie" in typeText || "/movie-" in epUrl || "/movie-" in pageUrl.lowercase()) return true
        }
        return false
    }
}
