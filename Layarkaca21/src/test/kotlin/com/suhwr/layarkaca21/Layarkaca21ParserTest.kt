package com.suhwr.layarkaca21

import com.suhwr.kanal.Muvipro
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Layarkaca21ParserTest {
    private val base = "https://layarkaca21.co"
    private fun doc(name: String): Document = Jsoup.parse(javaClass.getResource("/layarkaca21/$name")!!.readText(), "$base/")
    private fun raw(name: String): String = javaClass.getResource("/layarkaca21/$name")!!.readText()

    @Test fun `home, list, and search parse cards with pagination`() {
        for (name in listOf("home.html", "list.html")) {
            val d = doc(name)
            val cards = Muvipro.cards(d, base)
            assertTrue("$name: ${cards.size} cards", cards.size >= 10)
            assertTrue(name, cards.all { it.url.startsWith("http") && it.title.isNotBlank() })
            assertTrue(name, Muvipro.hasNext(d))
        }
        val search = Muvipro.cards(doc("search.html"), base)
        assertTrue(search.isNotEmpty())
        assertTrue(search.all { it.url.startsWith("http") && it.title.isNotBlank() })
    }

    @Test fun `movie detail extracts metadata and ajax player embeds`() {
        val movieDoc = doc("movie.html")
        val info = Muvipro.detail(movieDoc, base, "$base/dou-ba-2026/")
        assertFalse(info.isTv)
        assertTrue(info.title.contains("Dou Ba"))
        assertEquals("357616", Muvipro.playerPostId(movieDoc))
        assertTrue(Muvipro.ajaxTabs(movieDoc).containsAll(listOf("p1", "p2", "p3", "p4")))

        val p2 = Muvipro.iframesFromHtml(raw("ajax-p2.html"), base)
        assertTrue(p2.any { "morencius.com" in it })
        val p4 = Muvipro.iframesFromHtml(raw("ajax-p4.html"), base)
        assertTrue(p4.any { "luplaylu.com" in it })
    }

    @Test fun `tv series parses episodes and episode page exposes ajax id`() {
        val tv = Muvipro.detail(
            doc("tv.html"),
            base,
            "$base/tv/disney-twisted-wonderland-the-animation-episode-of-savanaclaw-2026/",
        )
        assertTrue(tv.isTv)
        assertTrue(tv.episodes.isNotEmpty())
        assertEquals(1, tv.episodes.first().season)
        assertEquals(1, tv.episodes.first().episode)
        val epDoc = doc("episode.html")
        assertEquals("357591", Muvipro.playerPostId(epDoc))
        assertEquals(
            "$base/tv/disney-twisted-wonderland-the-animation-episode-of-savanaclaw-2026/",
            Muvipro.seriesUrl(
                epDoc,
                base,
                "$base/eps/disney-twisted-wonderland-the-animation-episode-of-savanaclaw-season-1-episode-1/",
            ),
        )
    }
}
