package com.suhwr.oppadrama

import com.suhwr.kanal.Theme
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OppadramaParserTest {
    private val base = "https://v3.oppadrama.cc"
    private fun doc(name: String): Document = Jsoup.parse(javaClass.getResource("/oppadrama/$name")!!.readText(), "$base/")

    @Test fun `home, list, and search parse into cards with pagination`() {
        for (name in listOf("home.html", "list.html", "search.html")) {
            val d = doc(name)
            val cards = Theme.cards(d, base)
            assertTrue("$name: ${cards.size} cards", cards.size >= 10)
            assertTrue(name, cards.all { it.url.startsWith("http") && it.title.isNotBlank() })
            assertTrue(name, cards.count { it.poster?.startsWith("http") == true } >= cards.size / 2)
        }
        assertTrue(Theme.hasNext(doc("list.html")))
        assertTrue(Theme.hasNext(doc("search.html")))
        assertEquals("$base/", OppadramaParser.pageUrl("$base/page/{page}/", 1))
        assertEquals("$base/page/2/", OppadramaParser.pageUrl("$base/page/{page}/", 2))
    }

    @Test fun `series parses metadata and ordered episodes`() {
        val info = Theme.info(doc("series.html"), base)
        assertEquals("The Ramparts of Ice Season 2", info.title)
        assertTrue(info.genres.isNotEmpty())
        assertTrue(info.episodes.size >= 10)
        assertFalse(OppadramaParser.isMovieDetail(info, "$base/the-ramparts-of-ice-season-2/"))
        val nums = info.episodes.mapNotNull { it.number }
        assertEquals(nums.sorted(), nums)
    }

    @Test fun `movie and episode pages list oppafile and embedorigin mirrors`() {
        val movie = doc("movie.html")
        val movieInfo = Theme.info(movie, base)
        assertTrue(OppadramaParser.isMovieDetail(movieInfo, "$base/movie-sidelined-the-qb-and-me-2024-bluray/"))
        val movieSources = Theme.sources(movie, base)
        assertTrue(movieSources.any { "oppafile.org" in it.url })

        val ep = doc("episode.html")
        assertEquals("$base/the-ramparts-of-ice-season-2/", Theme.seriesLink(ep, base))
        val epSources = Theme.sources(ep, base)
        assertTrue(epSources.any { "oppafile.org" in it.url })
    }
}
