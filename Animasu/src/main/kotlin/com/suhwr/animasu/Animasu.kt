package com.suhwr.animasu

import com.lagradost.cloudstream3.mainPageOf
import com.suhwr.kanal.ThemeProvider

class Animasu : ThemeProvider() {
    override var mainUrl = "https://animasu.love"
    override var name = "Animasu"

    // The site serves its Indonesian layout only with these locale cookies.
    override val requestHeaders = mapOf("Cookie" to "_as_ipin_tz=Asia/Jakarta; _as_ipin_lc=id; _as_ipin_ct=ID;")

    override val mainPage = mainPageOf(
        "$mainUrl/page/{page}/" to "Latest Episodes",
        "$mainUrl/pencarian/?status=ongoing&order=update&halaman={page}" to "Ongoing",
        "$mainUrl/pencarian/?status=completed&order=update&halaman={page}" to "Completed",
        "$mainUrl/pencarian/?order=popular&halaman={page}" to "Popular",
        "$mainUrl/pencarian/?type=movie&order=update&halaman={page}" to "Movies",
    )
}
