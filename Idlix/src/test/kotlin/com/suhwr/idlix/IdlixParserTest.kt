package com.suhwr.idlix

import com.suhwr.kanal.Muvipro
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdlixParserTest {
    private val base = "https://idlix.casa"
    private fun doc(name: String): Document = Jsoup.parse(javaClass.getResource("/idlix/$name")!!.readText(), "$base/")

    @Test fun `home, tv list, and search parse cards with pagination`() {
        for (name in listOf("home.html", "tv-list.html")) {
            val d = doc(name)
            val cards = Muvipro.cards(d, base)
            assertTrue("$name: ${cards.size} cards", cards.size >= 10)
            assertTrue(name, cards.all { it.url.startsWith("http") && it.title.isNotBlank() })
            assertTrue(name, Muvipro.hasNext(d))
        }
        val search = Muvipro.cards(doc("search.html"), base)
        assertTrue(search.any { "sekawan-limo" in it.url })
    }

    @Test fun `movie detail parses metadata and inline embed iframe`() {
        val movieDoc = doc("movie.html")
        val info = Muvipro.detail(movieDoc, base, "$base/sekawan-limo/")
        assertFalse(info.isTv)
        assertEquals("Sekawan Limo", info.title)
        assertEquals(2024, info.year)
        assertEquals("6.0", info.score)
        assertFalse(info.synopsis.isNullOrBlank())
        assertTrue(info.genres.containsAll(listOf("Adventure", "Comedy", "Horror")))
        val iframes = Muvipro.iframes(movieDoc, base)
        assertTrue(iframes.any { "morencius.com" in it })
    }

    @Test fun `tv series parses ordered episodes and episode page has embed iframe`() {
        val tvDoc = doc("tv.html")
        val tv = Muvipro.detail(tvDoc, base, "$base/tv/terminator-zero/")
        assertTrue(tv.isTv)
        assertEquals("Terminator Zero", tv.title)
        assertEquals(8, tv.episodes.size)
        assertEquals((1..8).toList(), tv.episodes.map { it.episode })
        assertTrue(Muvipro.iframes(tvDoc, base).isEmpty()) // trailer YouTube skipped

        val epDoc = doc("episode.html")
        val epIframes = Muvipro.iframes(epDoc, base)
        assertTrue(epIframes.any { "listeamed.net" in it })
        assertEquals(
            "$base/tv/terminator-zero/",
            Muvipro.seriesUrl(epDoc, base, "$base/eps/terminator-zero-season-1-episode-1/"),
        )
    }
}
