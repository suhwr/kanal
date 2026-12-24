package com.suhwr.rebahin

import com.lagradost.cloudstream3.mainPageOf
import com.suhwr.kanal.MuviproProvider

class Rebahin : MuviproProvider() {
    override var mainUrl = "https://rebahin21.stream"
    override var name = "Rebahin"

    override val mainPage = mainPageOf(
        "$mainUrl/page/{page}/" to "Terbaru",
        "$mainUrl/tv/page/{page}/" to "TV Series",
        "$mainUrl/country/indonesia/page/{page}/" to "Indonesia",
        "$mainUrl/country/korea/page/{page}/" to "Korea",
        "$mainUrl/country/usa/page/{page}/" to "Hollywood",
        "$mainUrl/country/japan/page/{page}/" to "Jepang",
    )
}
