package com.suhwr.sokuja

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SokujaParserTest {
    private val base = "https://x6.sokuja.uk"
    private fun text(name: String) = javaClass.getResource("/sokuja/$name")!!.readText()
    private fun doc(name: String): Document = Jsoup.parse(text(name), "$base/")

    @Test fun `search api parses results`() {
        val r = SokujaParser.parseSearchJson(base, text("search.json"))
        assertEquals("Boruto: Naruto Next Generations", r.first().title)
        assertEquals("$base/anime/boruto-naruto-next-generations-subtitle-indonesia/", r.first().url)
        assertTrue(r.first().poster!!.startsWith("https://"))
    }

    @Test fun `anime url derived from episode slug`() =
        assertEquals("$base/anime/x-y-subtitle-indonesia/",
            SokujaParser.animeUrlFromEpisode(base, "$base/x-y-episode-12-subtitle-indonesia/"))

    @Test fun `latest parses home items as anime pages`() {
        val r = SokujaParser.parseLatest(base, doc("home.html"))
        assertTrue(r.size >= 10)
        assertTrue(r.all { it.url.startsWith("$base/anime/") && "-episode-" !in it.url && it.title.isNotBlank() })
        assertTrue(r.any { it.episodeLabel?.startsWith("Episode") == true })
    }

    @Test fun `detail parses metadata and ascending episodes`() {
        val d = SokujaParser.parseDetail(base, doc("detail.html"))
        assertEquals("Boruto: Naruto Next Generations", d.title)
        assertTrue(d.genres.isNotEmpty())
        assertFalse(d.synopsis.isNullOrBlank())
        val nums = d.episodes.mapNotNull { it.number }
        assertTrue(nums.contains(293))
        assertEquals(nums.sorted(), nums)
        assertTrue(d.episodes.all { it.url.startsWith("$base/") && "-episode-" in it.url && it.name.isNotBlank() })
    }

    @Test fun `episode id and mirrors`() {
        assertEquals("3016", SokujaParser.parseEpisodeId(doc("episode.html")))
        val m = SokujaParser.parseMirrors(text("mirrors.json"))
        assertEquals(1, m.size)
        assertTrue(m.first().isDirect)
        assertEquals("720p", m.first().quality)
    }

    @Test fun `page links skip ads and keep known hosts`() {
        val d = Jsoup.parse("""<iframe src="https://ads.x/a"></iframe><iframe src="//player.y/e/1"></iframe>
            <a href="#">x</a><a href="https://pixeldrain.com/u/a">PD</a><a href="https://sokuja.id/x.php?u=gofile">bad</a>""", "$base/")
        assertEquals(listOf("https://player.y/e/1", "https://pixeldrain.com/u/a"), SokujaParser.parsePageLinks(base, d))
    }

    @Test fun `next image url unwrapped`() =
        assertEquals("https://gbr.sokuja.uk/a.jpg", SokujaParser.cleanImg(base, "/_next/image?url=https%3A%2F%2Fgbr.sokuja.uk%2Fa.jpg&w=640&q=75"))

    @Test fun `catalog list cards`() {
        val doc = org.jsoup.Jsoup.parse(javaClass.getResource("/sokuja/list.html")!!.readText(), "https://x6.sokuja.uk/")
        val items = SokujaParser.parseList("https://x6.sokuja.uk", doc)
        assertTrue(items.size >= 10)
        assertTrue(items.all { it.url.startsWith("https://x6.sokuja.uk/anime/") && !it.url.contains("list-mode") && it.title.isNotBlank() })
        assertTrue(SokujaParser.hasNextList(doc, 1))
    }
}
