package com.suhwr.nekopoi

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NekopoiParserTest {
    private val base = "https://nekopoi.care/"

    private fun fixture(name: String): Document =
        Jsoup.parse(javaClass.getResource("/nekopoi/$name")!!.readText(), base)

    @Test fun `searchUrl encodes query`() =
        assertEquals(
            "https://nekopoi.care/?s=sare+tsuma&post_type=anime",
            NekopoiParser.searchUrl("https://nekopoi.care", "sare tsuma"),
        )

    @Test fun `home parses hentai grid series`() {
        val items = NekopoiParser.parseHentaiGrid(fixture("home.html"))
        assertTrue(items.size >= 5)
        assertTrue(items.all { it.url.startsWith("https://nekopoi.care/hentai/") && it.title.isNotBlank() })
        assertTrue(items.all { it.poster?.startsWith("https://") == true })
        assertEquals(items.size, items.map { it.url }.distinct().size)
    }

    @Test fun `home parses latest episodes and skips info terkini announcements`() {
        val doc = fixture("home.html")
        val items = NekopoiParser.parseLatestEpisodes(doc)
        assertEquals(10, items.size)
        assertTrue(items.all { it.url.startsWith("https://nekopoi.care/") && it.title.isNotBlank() })
        assertTrue(items.all { it.poster?.startsWith("https://") == true })
        assertTrue(items.none { it.title.contains("Tahun Baru", ignoreCase = true) })
        assertTrue(NekopoiParser.hasNextPage(doc))
    }

    @Test fun `category page parses search-style results and pagination`() {
        val doc = fixture("category.html")
        val items = NekopoiParser.parseSearchResults(doc)
        assertTrue(items.size >= 5)
        assertTrue(items.all { it.url.startsWith("https://nekopoi.care/") && it.title.isNotBlank() })
        assertTrue(items.all { it.poster?.startsWith("https://") == true })
        assertTrue(NekopoiParser.hasNextPage(doc))
    }

    @Test fun `search page parses series and episode results`() {
        val doc = fixture("search.html")
        val items = NekopoiParser.parseSearchResults(doc)
        assertTrue(items.isNotEmpty())
        assertTrue(items.any { it.url == "https://nekopoi.care/hentai/sare-tsuma-wa-ubawaretai/" })
        assertTrue(items.all { it.poster?.startsWith("https://") == true })
    }

    @Test fun `series page parses metadata and ordered episodes`() {
        val doc = fixture("series.html")
        assertTrue(NekopoiParser.isSeriesPage(doc))
        val s = NekopoiParser.parseSeries(doc, "https://nekopoi.care/hentai/sare-tsuma-wa-ubawaretai/")
        assertEquals("Sare Tsuma wa Ubawaretai", s.title)
        assertTrue(s.poster!!.startsWith("https://"))
        assertFalse(s.synopsis.isNullOrBlank())
        assertEquals("Completed", s.status)
        assertEquals("5.62", s.score)
        assertTrue(s.genres.containsAll(listOf("Big Oppai", "MILF", "Romance")))
        assertEquals(listOf(1, 2), s.episodes.map { it.number })
        assertTrue(s.episodes.all { it.name.isNotBlank() && it.poster?.startsWith("https://") == true })
    }

    @Test fun `episode page parses post metadata and stream iframes`() {
        val doc = fixture("episode.html")
        assertFalse(NekopoiParser.isSeriesPage(doc))
        val p = NekopoiParser.parsePost(doc, "https://nekopoi.care/sare-tsuma-wa-ubawaretai-episode-2-subtitle-indonesia/")
        assertTrue(p.title.contains("Sare Tsuma wa Ubawaretai"))
        assertFalse(p.title.contains("Subtitle Indonesia", ignoreCase = true))
        assertTrue(p.poster!!.startsWith("https://"))
        assertFalse(p.synopsis.isNullOrBlank())

        val streams = NekopoiParser.parseStreamUrls(doc)
        assertTrue(streams.size >= 3)
        assertTrue(streams.any { "playmogo.com" in it })
        assertTrue(streams.any { "streamasia.live" in it })
    }

    @Test fun `jav post parses genres from body and stream iframes`() {
        val doc = fixture("jav.html")
        assertFalse(NekopoiParser.isSeriesPage(doc))
        val p = NekopoiParser.parsePost(doc, "https://nekopoi.care/snos-463/")
        assertTrue(p.title.startsWith("SNOS-463"))
        assertTrue(p.poster!!.startsWith("https://"))
        assertTrue(p.genres.contains("POV"))
        val streams = NekopoiParser.parseStreamUrls(doc)
        assertTrue(streams.isNotEmpty() && streams.all { it.startsWith("https://") })
    }

    @Test fun `2d, 3d, and cosplay posts parse title, poster, and stream iframes`() {
        for ((file, expectedHost) in listOf(
            "post-2d.html" to "playmogo.com",
            "post-3d.html" to "playmogo.com",
            "post-cosplay.html" to "playmogo.com",
        )) {
            val doc = fixture(file)
            assertFalse(file, NekopoiParser.isSeriesPage(doc))
            val p = NekopoiParser.parsePost(doc, "https://nekopoi.care/$file")
            assertTrue(file, p.title.isNotBlank())
            assertTrue(file, p.poster?.startsWith("https://") == true)
            val streams = NekopoiParser.parseStreamUrls(doc)
            assertTrue(file, streams.size >= 2)
            assertTrue(file, streams.any { expectedHost in it })
        }
    }
}
