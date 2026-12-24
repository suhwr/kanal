package com.suhwr.dramaqu

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DramaquParserTest {
    private val base = "https://dramaqu.pro"
    private fun doc(name: String): Document = Jsoup.parse(javaClass.getResource("/dramaqu/$name")!!.readText(), "$base/")

    @Test fun `home, series, and search parse cards with pagination`() {
        for (name in listOf("home.html", "series.html", "search.html")) {
            val d = doc(name)
            val cards = DramaquParser.cards(d, base)
            assertTrue("$name: ${cards.size} cards", cards.size >= 10)
            assertTrue(name, cards.all { it.url.startsWith("http") && it.title.isNotBlank() })
            assertTrue(name, cards.count { it.poster?.startsWith("http") == true } >= cards.size / 2)
            assertTrue(name, DramaquParser.hasNext(d))
        }
        assertTrue(DramaquParser.cards(doc("series.html"), base).any { it.score != null })
        assertEquals("$base/series/", DramaquParser.pageUrl("$base/series/page/{page}/", 1))
        assertEquals("$base/series/page/2/", DramaquParser.pageUrl("$base/series/page/{page}/", 2))
    }

    @Test fun `detail parses metadata and only main drama episodes`() {
        val info = DramaquParser.detail(doc("detail.html"), base)
        assertEquals("The Thorn", info.title)
        assertEquals(2026, info.year)
        assertNull(info.score)
        assertFalse(info.synopsis.isNullOrBlank())
        assertTrue(info.genres.contains("Drama"))
        assertEquals(36, info.episodes.size)
        assertEquals((1..36).toList(), info.episodes.map { it.episode })
        assertTrue(info.episodes.all { "the-thorn" in it.url })
    }

    @Test fun `episode page extracts putarin embed iframe`() {
        val embeds = DramaquParser.embeds(doc("episode.html"), base)
        assertTrue(embeds.any { "putarin.xyz" in it })
    }
}
