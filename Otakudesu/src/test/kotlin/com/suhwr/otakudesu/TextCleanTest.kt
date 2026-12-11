package com.suhwr.otakudesu

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextCleanTest {
    @Test fun `cleanTitle strips subtitle suffix and branding`() {
        assertEquals("Boruto: Naruto Next Generations", TextClean.cleanTitle("Boruto: Naruto Next Generations Subtitle Indonesia"))
        assertEquals("One Piece", TextClean.cleanTitle("Nonton Anime One Piece Sub Indo | Otaku Desu"))
    }

    @Test fun `cleanEpisodeTitle drops anime title and normalizes`() {
        assertEquals("Episode 12", TextClean.cleanEpisodeTitle("One Piece Episode 12 Subtitle Indonesia", "One Piece", 12))
        assertEquals("Episode 3", TextClean.cleanEpisodeTitle("", "One Piece", 3))
    }

    @Test fun `labelValue returns text after first colon`() {
        assertEquals("Drop", TextClean.labelValue("Status : Drop"))
        assertEquals("6.15", TextClean.labelValue("Rating: 6.15"))
    }

    @Test fun `extractImgSrc prefers data-src over placeholder`() {
        val img = Jsoup.parse("""<img src="data:image/gif;base64,AAA" data-src="//cdn.x/a.jpg">""").selectFirst("img")
        assertEquals("https://cdn.x/a.jpg", TextClean.extractImgSrc(img))
        assertNull(TextClean.extractImgSrc(null))
    }
}
