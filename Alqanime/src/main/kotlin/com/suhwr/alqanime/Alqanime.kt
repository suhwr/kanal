package com.suhwr.alqanime

import com.lagradost.cloudstream3.mainPageOf
import com.suhwr.kanal.ThemeProvider

class Alqanime : ThemeProvider() {
    override var mainUrl = "https://alqanime.net"
    override var name = "Alqanime"
    override val mainPage = mainPageOf(
        "$mainUrl/page/{page}/" to "Latest Updates",
        "$mainUrl/advanced-search/page/{page}/?status=ongoing&order=update" to "Ongoing",
        "$mainUrl/advanced-search/page/{page}/?status=completed&order=update" to "Completed",
        "$mainUrl/advanced-search/page/{page}/?order=popular" to "Popular",
        "$mainUrl/advanced-search/page/{page}/?type%5B%5D=movie&order=update" to "Movies",
    )
}
