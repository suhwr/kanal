package com.suhwr.otakudesu

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.suhwr.kanal.Quality
import org.junit.Test

class OtakudesuParserTest {
    private val base = "https://otakudesu.blog/"

    private fun fixture(name: String): Document =
        Jsoup.parse(javaClass.getResource("/otakudesu/$name")!!.readText(), base)

    @Test fun `searchUrl encodes query`() =
        assertEquals("https://otakudesu.blog/?s=one+piece&post_type=anime", OtakudesuParser.searchUrl("https://otakudesu.blog", "one piece"))

    @Test fun `search parses results`() {
        val r = OtakudesuParser.parseSearch(fixture("search.html"))
        assertTrue(r.isNotEmpty())
        val boruto = r.first { it.url == "https://otakudesu.blog/anime/borot-sub-indo/" }
        assertEquals("Boruto: Naruto Next Generations", boruto.title)
        assertEquals("Drop", boruto.status)
        assertTrue(boruto.poster!!.startsWith("https://"))
        assertEquals(r.size, r.map { it.url }.distinct().size)
    }

    @Test fun `completed list parses`() {
        val doc = fixture("complete.html")
        assertTrue(OtakudesuParser.parseOngoing(doc).size >= 10)
        assertTrue(OtakudesuParser.hasNextPage(doc))
    }

    @Test fun `ongoing parses items with episode label`() {
        val doc = fixture("ongoing.html")
        val r = OtakudesuParser.parseOngoing(doc)
        assertTrue(r.size >= 10)
        assertTrue(r.all { it.url.startsWith("https://otakudesu.blog/anime/") && it.title.isNotBlank() })
        assertTrue(r.any { it.episodeLabel?.contains("Episode", ignoreCase = true) == true })
        assertTrue(OtakudesuParser.hasNextPage(doc))
    }

    private fun detail() = OtakudesuParser.parseDetail(fixture("detail.html"), "https://otakudesu.blog/anime/x/")

    @Test fun `detail has metadata`() {
        val d = detail()
        assertTrue(d.title.isNotBlank() && !d.title.contains("Subtitle", true))
        assertTrue(d.poster!!.startsWith("https://"))
        assertTrue(d.genres.isNotEmpty())
        assertFalse(d.synopsis.isNullOrBlank())
    }

    @Test fun `detail episodes are ascending and numbered`() {
        val d = detail()
        assertEquals(1, d.episodes.first().number)
        val nums = d.episodes.mapNotNull { it.number }
        assertEquals(nums.sorted(), nums)
        assertTrue(d.episodes.all { it.name.isNotBlank() })
    }

    @Test fun `detail excludes batch and lengkap links`() =
        assertTrue(detail().episodes.none { "/batch/" in it.url || "/lengkap/" in it.url })

    @Test fun `episode without number is kept with null number`() {
        val doc = Jsoup.parse("""<div class="episodelist"><ul>
            <li><a href="https://otakudesu.blog/episode/x-special-sub-indo/">X Special</a></li>
            <li><a href="https://otakudesu.blog/episode/x-episode-2-sub-indo/">X Episode 2</a></li></ul></div>""", base)
        val eps = OtakudesuParser.parseDetail(doc, "https://otakudesu.blog/anime/x/").episodes
        assertEquals(2, eps.size)
        assertTrue(eps.any { it.number == null } && eps.any { it.number == 2 })
    }

    @Test fun `episode links from fixture`() {
        val l = OtakudesuParser.parseEpisodeLinks(fixture("episode.html"), "https://otakudesu.blog/episode/x/")
        assertTrue(l.players.isNotEmpty() && l.players.all { it.startsWith("https://") })
        assertTrue(l.downloads.isNotEmpty())
        assertTrue(l.downloads.all { it.quality.isNotBlank() && it.host.isNotBlank() && it.url.startsWith("http") })
    }

    @Test fun `episode links skip ads and empty mirrors`() {
        val doc = Jsoup.parse("""<div id="embed_holder"><iframe src="https://ads.example/x"></iframe><iframe src="//desustream.info/dstream/a"></iframe></div>
            <div class="download"><ul><li><strong>Mp4 720p</strong>
            <a href="#">Pdrain</a><a href="https://pixeldrain.com/u/abc"></a><a href="https://link.desustream.com/?id=1">Mega</a></li>
            <li><strong></strong><a href="https://gofile.io/d/z">Gofile</a></li></ul></div>""", base)
        val l = OtakudesuParser.parseEpisodeLinks(doc, "https://otakudesu.blog/episode/x/")
        assertEquals(listOf("https://desustream.info/dstream/a"), l.players)
        assertEquals(listOf(DownloadItem("Mp4 720p", "Mega", "https://link.desustream.com/?id=1")), l.downloads)
    }

    @Test fun `episode page lists mirrors per resolution`() {
        val doc = fixture("episode.html")
        val mirrors = OtakudesuParser.parseMirrors(doc)
        assertTrue(mirrors.size >= 4)
        assertTrue(mirrors.all { Quality.height(it.quality) != null && it.host.isNotBlank() })
        assertTrue(mirrors.all { it.payload.keys.containsAll(listOf("id", "i", "q")) })
        assertEquals(setOf("480p", "720p"), mirrors.map { it.quality }.toSet() intersect setOf("480p", "720p"))
        val actions = OtakudesuParser.ajaxActions(doc)!!
        assertEquals(32, actions.nonce.length)
        assertEquals(32, actions.mirror.length)
        assertTrue(actions.nonce != actions.mirror)
    }

    @Test fun `download links carry resolution`() {
        val l = OtakudesuParser.parseEpisodeLinks(fixture("episode.html"), "https://otakudesu.blog/episode/x/")
        assertTrue(l.downloads.all { Quality.height(it.quality) != null })
    }

    @Test fun `mirror response and desustream player`() {
        val html = java.util.Base64.getEncoder().encodeToString("""<iframe src="https://desustream.com/dstream/a/index.php?id=1"></iframe>""".toByteArray())
        assertEquals("https://desustream.com/dstream/a/index.php?id=1", OtakudesuParser.mirrorFrame(html))
        assertEquals("https://v.example/a.mp4?x=1&y=2",
            OtakudesuParser.desuVideo("""<video controls><source src="https://v.example/a.mp4?x=1&amp;y=2" type="video/mp4"></video>"""))
        assertEquals("https://archive.org/download/a/b.mp4",
            OtakudesuParser.desuVideo("""jwplayer("x").setup({sources:[{file:"https://archive.org/download/a/b.mp4"}]})"""))
    }
}
