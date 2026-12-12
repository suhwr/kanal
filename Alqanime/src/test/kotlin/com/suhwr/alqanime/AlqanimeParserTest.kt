package com.suhwr.alqanime

import com.suhwr.kanal.Quality
import com.suhwr.kanal.Theme
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlqanimeParserTest {
    private val base = "https://alqanime.net"
    private fun doc(name: String): Document = Jsoup.parse(javaClass.getResource("/alqanime/$name")!!.readText(), "$base/")

    @Test fun `home and list pages parse into cards`() {
        for (name in listOf("home.html", "list.html")) {
            val cards = Theme.cards(doc(name), base)
            assertTrue("$name: ${cards.size} cards", cards.size >= 10)
            assertTrue(name, cards.all { it.url.startsWith("http") && it.title.isNotBlank() })
            assertTrue(name, cards.count { it.poster?.startsWith("http") == true } >= cards.size / 2)
        }
        assertTrue(Theme.hasNext(doc("list.html")))
    }

    @Test fun `search parses results`() {
        assertTrue(Theme.cards(doc("search.html"), base).isNotEmpty())
    }

    @Test fun `detail parses metadata`() {
        val info = Theme.info(doc("detail.html"), base)
        assertTrue(info.title.isNotBlank() && !info.title.contains("Subtitle Indonesia"))
        assertFalse(info.synopsis.isNullOrBlank())
        assertTrue(info.genres.isNotEmpty())
        assertEquals("Shuiro no Kamen", info.title)
        val blocks = Theme.downloadBlocks(doc("detail.html"))
        assertTrue(blocks.isNotEmpty())
        assertTrue(blocks.all { (_, links) -> links.isNotEmpty() && links.all { Quality.height(it.label) != null } })
    }

}
