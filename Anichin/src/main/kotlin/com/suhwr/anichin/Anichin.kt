package com.suhwr.anichin

import com.lagradost.cloudstream3.mainPageOf
import com.suhwr.kanal.ThemeProvider

class Anichin : ThemeProvider() {
    override var mainUrl = "https://anichin.moe"
    override var name = "Anichin"
    override val posterHeaders = mapOf("Referer" to "$mainUrl/")

    override val mainPage = mainPageOf(
        "$mainUrl/page/{page}/" to "Latest Releases",
        "$mainUrl/anime/?status=ongoing&order=update&page={page}" to "Ongoing",
        "$mainUrl/anime/?status=completed&order=update&page={page}" to "Completed",
        "$mainUrl/anime/?order=popular&page={page}" to "Popular",
        "$mainUrl/anime/?type=movie&order=update&page={page}" to "Movies",
    )
}
