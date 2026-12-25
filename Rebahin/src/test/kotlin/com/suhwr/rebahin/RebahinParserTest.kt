package com.suhwr.rebahin

import com.suhwr.kanal.Muvipro
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RebahinParserTest {
    private val base = "https://rebahin21.stream"
    private fun doc(name: String): Document = Jsoup.parse(javaClass.getResource("/rebahin/$name")!!.readText(), "$base/")
    private fun raw(name: String): String = javaClass.getResource("/rebahin/$name")!!.readText()

    @Test fun `home and search parse cards with titles and posters`() {
        val home = doc("home.html")
        val cards = Muvipro.cards(home, base)
        assertTrue("expected >= 10 cards, got ${cards.size}", cards.size >= 10)
        assertTrue(cards.all { it.url.startsWith("http") && it.title.isNotBlank() })
        assertTrue(cards.count { it.poster?.startsWith("http") == true } >= cards.size / 2)
        assertTrue(Muvipro.hasNext(home))

        val search = Muvipro.cards(doc("search.html"), base)
        assertTrue(search.isNotEmpty())
        assertTrue(search.all { it.url.startsWith("http") && it.title.isNotBlank() })
    }

    @Test fun `movie detail extracts metadata and ajax player info`() {
        val movieDoc = doc("movie.html")
        val info = Muvipro.detail(movieDoc, base, "$base/the-vile-2026/")
        assertFalse(info.isTv)
        assertTrue(info.title.contains("The Vile"))
        assertFalse(info.synopsis.isNullOrBlank())
        assertTrue(info.genres.isNotEmpty())
        assertEquals("145716", Muvipro.playerPostId(movieDoc))
        assertTrue(Muvipro.ajaxTabs(movieDoc).containsAll(listOf("p1", "p2", "p3")))

        val p2 = Muvipro.iframesFromHtml(raw("ajax-p2.html"), base)
        assertTrue(p2.any { "morencius.com" in it })
        val p3 = Muvipro.iframesFromHtml(raw("ajax-p3.html"), base)
        assertTrue(p3.any { "luplaylu.com" in it })
    }

    @Test fun `tv series parses episodes and episode page has ajax player id`() {
        val tv = Muvipro.detail(
            doc("tv.html"),
            base,
            "$base/tv/disney-twisted-wonderland-the-animation-episode-of-savanaclaw-season-1-2026/",
        )
        assertTrue(tv.isTv)
        assertTrue(tv.episodes.isNotEmpty())
        assertEquals(1, tv.episodes.first().season)
        assertEquals(1, tv.episodes.first().episode)

        val epDoc = doc("episode.html")
        assertEquals("145765", Muvipro.playerPostId(epDoc))
        assertEquals(
            "$base/tv/disney-twisted-wonderland-the-animation-episode-of-savanaclaw-season-1-2026/",
            Muvipro.seriesUrl(
                epDoc,
                base,
                "$base/eps/disney-twisted-wonderland-the-animation-episode-of-savanaclaw-season-1-episode-1/",
            ),
        )
    }
}
