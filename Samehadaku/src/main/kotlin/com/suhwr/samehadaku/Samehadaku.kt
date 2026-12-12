package com.suhwr.samehadaku

import com.lagradost.cloudstream3.mainPageOf
import com.suhwr.kanal.ThemeProvider

class Samehadaku : ThemeProvider() {
    override var mainUrl = "https://samehadaku.li"
    override var name = "Samehadaku"
    override val mainPage = mainPageOf(
        "$mainUrl/page/{page}/" to "Latest Episodes",
        "$mainUrl/anime/?page={page}&status=ongoing&order=update" to "Ongoing",
        "$mainUrl/anime/?page={page}&status=completed&order=update" to "Completed",
        "$mainUrl/anime/?page={page}&order=popular" to "Popular",
        "$mainUrl/anime/?page={page}&type=movie&order=update" to "Movies",
    )
}
