package com.suhwr.anichin

import com.suhwr.kanal.Theme
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnichinParserTest {
    private val base = "https://anichin.moe"
    private fun doc(name: String): Document = Jsoup.parse(javaClass.getResource("/anichin/$name")!!.readText(), "$base/")

    @Test fun `home and list pages parse into cards with pagination`() {
        for (name in listOf("home.html", "list.html")) {
            val cards = Theme.cards(doc(name), base)
            assertTrue("$name: ${cards.size} cards", cards.size >= 10)
            assertTrue(name, cards.all { it.url.startsWith("http") && it.title.isNotBlank() })
            assertTrue(name, cards.count { it.poster?.startsWith("http") == true } >= cards.size / 2)
        }
        assertTrue(Theme.hasNext(doc("list.html")))
    }

    @Test fun `search parses results`() {
        val cards = Theme.cards(doc("search.html"), base)
        assertTrue(cards.isNotEmpty())
        assertTrue(cards.all { it.url.startsWith("http") && it.title.isNotBlank() })
    }

    @Test fun `detail parses metadata and ordered episodes`() {
        val info = Theme.info(doc("detail.html"), base)
        assertEquals("The First Order", info.title)
        assertFalse(info.synopsis.isNullOrBlank())
        assertTrue(info.genres.isNotEmpty())
        assertTrue(info.episodes.size >= 10)
        val nums = info.episodes.mapNotNull { it.number }
        assertEquals(nums.sorted(), nums)
    }

    @Test fun `episode page links back to series and lists mirrors`() {
        val ep = doc("episode.html")
        assertEquals("https://anichin.moe/the-first-order/", Theme.seriesLink(ep, base))
        val sources = Theme.sources(ep, base)
        assertTrue(sources.isNotEmpty())
        assertTrue(sources.all { it.url.startsWith("http") })
    }
}
