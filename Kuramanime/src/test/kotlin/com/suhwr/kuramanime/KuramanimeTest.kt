package com.suhwr.kuramanime

import com.suhwr.kanal.Quality
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KuramanimeTest {
    private val base = "https://v20.kuramanime.ing"
    private fun text(name: String) = javaClass.getResource("/kuramanime/$name")!!.readText()
    private fun doc(name: String) = Jsoup.parse(text(name), "$base/")

    @Test fun `list and search cards`() {
        val list = KuramanimeParser.cards(doc("list.html"))
        assertTrue(list.size >= 10)
        assertTrue(list.all { it.url.startsWith("$base/anime/") && it.title.isNotBlank() && it.poster?.startsWith("http") == true })
        // Cards on the ongoing list point at the latest episode; they must open the series page.
        assertTrue(list.none { it.url.contains("/episode/") })
        assertEquals("$base/anime/5242/shuiro-no-kamen", KuramanimeParser.animeUrl("$base/anime/5242/shuiro-no-kamen/episode/10"))
        assertTrue(KuramanimeParser.hasNext(doc("list.html")))
        assertTrue(KuramanimeParser.cards(doc("search.html")).isNotEmpty())
    }

    @Test fun `detail with episodes`() {
        val d = KuramanimeParser.detail(Jsoup.parse(text("detail.html"), "$base/anime/5211/black-clover-2nd-season"))
        assertTrue(d.title.isNotBlank())
        assertFalse(d.synopsis.isNullOrBlank())
        assertTrue(d.genres.isNotEmpty())
        assertEquals(1, d.episodes.first().number)
        assertTrue(d.episodes.all { it.url.contains("/episode/") && it.name.isNotBlank() })
    }

    @Test fun `episode tokens and config`() {
        val t = KuramanimeParser.tokens(doc("episode.html"))!!
        assertTrue(t.csrf.isNotBlank() && t.kk.isNotBlank())
        assertTrue(t.checkEpUrl!!.contains("check-episode"))
        val mix = KuramanimeParser.mixConfig(text("kk.js"))!!
        assertTrue(mix.authRoute.endsWith(".txt") && mix.pageTokenKey.isNotBlank() && mix.streamServerKey.isNotBlank())
    }

    @Test fun `auth script value`() {
        val script = """
            window.jLoadSecure = function (sel, url, opts, cb) {
                var key = ['ab', 'cd'].join('');
                $(sel).load(url, { authorization: key + '-123' });
            };
        """
        assertEquals("abcd-123", AuthScript.authorization(script))
    }

    @Test fun `player response`() {
        val html = """
            <video id="player" data-hls-src="https://k.example/a.m3u8">
              <source src="https://k.example/720.mp4" size="720"><source src="https://k.example/480.mp4" size="480">
            </video>
            <div id="animeDownloadLink">
              <h6>MP4 720p (120 MB)</h6><a href="https://pixeldrain.com/u/a">Pixeldrain</a> <a href="https://mega.nz/x">MEGA</a>
              <h6>MP4 480p (80 MB)</h6><a href="https://pixeldrain.com/u/b">Pixeldrain</a>
            </div>"""
        val (streams, downloads) = KuramanimeParser.player(html)
        assertEquals(listOf(720, 480, null), streams.map { Quality.height(it.label) })
        assertEquals(listOf(720, 720, 480), downloads.map { Quality.height(it.label) })
    }

    @Test fun `paged episode list is filled from first to latest`() {
        val d = KuramanimeParser.detail(Jsoup.parse(text("detail-paged.html"), "$base/anime/5178/zhu-xian-zuizhong-ji"))
        assertEquals((1..19).toList(), d.episodes.map { it.number })
        assertEquals("$base/anime/5178/zhu-xian-zuizhong-ji/episode/19", d.episodes.last().url)
        assertTrue(d.episodes.all { it.name == "Episode ${it.number}" })
    }

    @Test fun `auth script with async functions and block scoping`() {
        // The real script declares its loaders with `async function` and uses let/const, which Rhino
        // rejected before the keyword was dropped and ES6 mode was set.
        val script = """
            const parts = ['ab', 'cd'];
            window['jLoad' + 'Secure'] = async function f(sel, url, opts, cb) {
                let key = parts.join('');
                $(sel).load(url, { authorization: key + '-456' });
            };
        """
        assertEquals("abcd-456", AuthScript.authorization(script))
        assertFalse(AuthScript.prepare(script).contains("async"))
    }

    @Test fun `auth script failure gives null instead of throwing`() {
        assertEquals(null, AuthScript.authorization("this is not javascript ((("))
    }

    @Test fun `endless script is stopped by the time limit`() {
        val start = System.currentTimeMillis()
        assertEquals(null, AuthScript.authorization("while (true) {}"))
        assertTrue(System.currentTimeMillis() - start < 15_000)
    }

    @Test fun `token parsing, request id, page number, and error detection`() {
        assertEquals("lfZpU7TNeq", KuramanimeParser.pageToken("""{"token":"lfZpU7TNeq"}"""))
        assertEquals("plainTok", KuramanimeParser.pageToken("""  "plainTok"  """))
        assertEquals(null, KuramanimeParser.pageToken("   "))

        assertEquals("2", KuramanimeParser.pageNumber("2"))
        assertEquals("3", KuramanimeParser.pageNumber("\"3\""))
        assertEquals("1", KuramanimeParser.pageNumber("<html>error</html>"))
        assertEquals("1", KuramanimeParser.pageNumber(null))

        val reqId = KuramanimeParser.randomRequestId(6)
        assertEquals(6, reqId.length)
        assertTrue(reqId.all { it.isLetterOrDigit() })

        assertFalse(KuramanimeParser.isTokenError("""<div id="tokenErrorText" style="display: none;">err</div><div id="animeVideoPlayer">ok</div>"""))
        assertTrue(KuramanimeParser.isTokenError("""<div id="tokenErrorText" style="display: block;">err</div>"""))
        assertTrue(KuramanimeParser.isTokenError("""<div id="tokenErrorText" style="display:none"></div><div id="animeVideoPlayer">Terjadi kesalahan saat mengambil video</div>"""))
    }

    @Test fun `player resolves relative urls and deduplicates downloads`() {
        val html = """
            <video id="player" data-hls-src="/stream/master.m3u8">
              <source src="/stream/720.mp4" size="720">
            </video>
            <div id="animeDownloadLink">
              <h6>MP4 720p</h6>
              <a href="/dl/720.mp4">Local</a>
              <a href="/dl/720.mp4">Local Dup</a>
              <a href="https://pixeldrain.com/u/a">Pixeldrain</a>
            </div>"""
        val origin = KuramanimeParser.origin("https://v21.kuramanime.ing/anime/1/test/episode/2", "https://kuramanime.ing")
        assertEquals("https://v21.kuramanime.ing", origin)
        val (streams, downloads) = KuramanimeParser.player(html, origin)
        assertEquals(listOf("https://v21.kuramanime.ing/stream/720.mp4", "https://v21.kuramanime.ing/stream/master.m3u8"), streams.map { it.url })
        assertEquals(listOf("https://v21.kuramanime.ing/dl/720.mp4", "https://pixeldrain.com/u/a"), downloads.map { it.url })
    }
}
