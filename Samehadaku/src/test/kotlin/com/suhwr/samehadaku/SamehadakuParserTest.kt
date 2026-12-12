package com.suhwr.samehadaku

import com.suhwr.kanal.Quality
import com.suhwr.kanal.Theme
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SamehadakuParserTest {
    private val base = "https://samehadaku.li"
    private fun doc(name: String): Document = Jsoup.parse(javaClass.getResource("/samehadaku/$name")!!.readText(), "$base/")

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
        assertTrue(info.episodes.isNotEmpty())
        val nums = info.episodes.mapNotNull { it.number }
        assertEquals(nums.sorted(), nums)
        assertTrue(info.episodes.all { it.name.isNotBlank() && it.url.startsWith("http") })
    }

    @Test fun `episode page lists players`() {
        val sources = Theme.sources(doc("episode.html"), base)
        assertTrue(sources.isNotEmpty())
        assertTrue(sources.all { it.url.startsWith("http") })

    }

    @Test fun `download links carry their resolution`() {
        val sources = Theme.sources(doc("episode-downloads.html"), base)
        val downloads = sources.filter { "pixeldrain" in it.url || "acefile" in it.url || "gofile" in it.url }
        assertTrue(downloads.isNotEmpty())
        assertTrue(downloads.filter { "gofile" !in it.url }.all { Quality.height(it.label) != null })
    }
}
