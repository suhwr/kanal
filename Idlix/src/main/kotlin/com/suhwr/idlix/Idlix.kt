package com.suhwr.idlix

import com.lagradost.cloudstream3.mainPageOf
import com.suhwr.kanal.MuviproProvider

class Idlix : MuviproProvider() {
    override var mainUrl = "https://idlix.casa"
    override var name = "Idlix"

    override val mainPage = mainPageOf(
        "$mainUrl/page/{page}/" to "Terbaru",
        "$mainUrl/tv/page/{page}/" to "TV Series",
        "$mainUrl/action/page/{page}/" to "Action",
        "$mainUrl/drama/page/{page}/" to "Drama",
        "$mainUrl/comedy/page/{page}/" to "Comedy",
        "$mainUrl/thriller/page/{page}/" to "Thriller",
        "$mainUrl/science-fiction/page/{page}/" to "Sci-Fi",
    )
}
