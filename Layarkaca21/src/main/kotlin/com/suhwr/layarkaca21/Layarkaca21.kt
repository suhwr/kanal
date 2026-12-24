package com.suhwr.layarkaca21

import com.lagradost.cloudstream3.mainPageOf
import com.suhwr.kanal.MuviproProvider

class Layarkaca21 : MuviproProvider() {
    override var mainUrl = "https://layarkaca21.co"
    override var name = "Layarkaca21"

    override val mainPage = mainPageOf(
        "$mainUrl/page/{page}/" to "Terbaru",
        "$mainUrl/category/movies/page/{page}/" to "Movies",
        "$mainUrl/category/serial-tv/page/{page}/" to "Serial TV",
        "$mainUrl/category/action/page/{page}/" to "Action",
        "$mainUrl/category/comedy/page/{page}/" to "Comedy",
        "$mainUrl/category/crime/page/{page}/" to "Crime",
    )
}
