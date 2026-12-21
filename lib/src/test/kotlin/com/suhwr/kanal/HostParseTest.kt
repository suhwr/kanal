package com.suhwr.kanal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostParseTest {
    private fun page(name: String) = javaClass.getResource("/hosts/$name")!!.readText()

    @Test fun `blogger gives googlevideo links per format`() {
        val v = HostParse.blogger(page("blogger.html"))
        assertTrue(v.isNotEmpty())
        assertTrue(v.all { it.url.contains(".googlevideo.com/videoplayback") && !it.url.contains("\\") && !it.url.contains("&amp;") })
        assertEquals("360p", v.first().label)
    }

    @Test fun `acefile player then local sources`() {
        val local = HostParse.acefilePlayer(page("acefile-player.html"))!!
        assertTrue(local, local.startsWith("/local/") && local.contains("key="))
        val sources = HostParse.acefileSources(page("acefile-local.html"))
        assertTrue(sources.isNotEmpty())
        assertTrue(sources.first().url.startsWith("/service/play/"))
    }

    @Test fun `mp4upload and yourupload`() {
        val m = HostParse.mp4upload(page("mp4upload.html"))!!
        assertTrue(m.url, m.url.startsWith("https://") && m.url.endsWith("video.mp4"))
        val y = HostParse.yourupload(page("yourupload.html"))!!
        assertTrue(y.url.endsWith("video.mp4"))
        assertEquals("720p", y.label)
    }

    @Test fun `filedon file url and name`() {
        val f = HostParse.filedon(page("filedon.html"))!!
        assertTrue(f.url.startsWith("https://") && f.url.contains(".mp4"))
        assertEquals(360, Quality.height(f.label))
    }

    @Test fun `desustream servers`() {
        assertEquals("https://cdn.odcloud.net/anime/Otakudesu.io_MCEX--12_720p.mp4", HostParse.desustream(page("desu-odcdn.html"))!!.url)
        assertTrue(HostParse.desustream(page("desu-arcg.html"))!!.url.startsWith("https://archive.org/download/"))
        assertEquals("https://v.example/a.mp4?x=1&y=2",
            HostParse.desustream("""<video controls><source src="https://v.example/a.mp4?x=1&amp;y=2" type="video/mp4"></video>""")!!.url)
    }

    @Test fun `packed jwplayer pages`() {
        assertTrue(Unpacker.unpackAll(page("vkspeed.html")).isNotEmpty())
        val vk = HostParse.jwSources(page("vkspeed.html"))
        assertTrue(vk.isNotEmpty())
        assertTrue(vk.all { it.url.endsWith("/v.mp4") })
        assertEquals("360p", vk.first().label)
        val vh = HostParse.jwSources(page("vidhide.html"))
        assertNotNull(vh.firstOrNull { it.url.contains(".m3u8") })
        assertTrue(vh.none { it.url.contains(".jpg") || it.url.contains(".png") })
    }

    @Test fun `streamasia wrapper gives m3u8 path and quality label`() {
        val v = HostParse.streamasia(page("streamasia.html"))!!
        assertTrue(v.url, v.url.startsWith("/api/tg-stream?"))
        assertEquals(360, Quality.height(v.label))
    }

    @Test fun `doodstream extracts pass_md5 and token or returns null when gated`() {
        val sample = """<html><head><title>Episode 01 [720P] - DoodStream.com</title></head><body><script>
            $.get('/pass_md5/12345-abc/tok999', function(data){ return data + makePlay() + "?token=tok999&expiry=" + Date.now(); });
            </script></body></html>"""
        val d = HostParse.doodStream(sample)!!
        assertEquals("/pass_md5/12345-abc/tok999", d.passMd5)
        assertEquals("tok999", d.token)
        assertEquals(720, Quality.height(d.label))
        val url = HostParse.doodVideoUrl("https://cdn.example/video/", d.token, 1700000000000L)
        assertTrue(url.startsWith("https://cdn.example/video/") && url.endsWith("?token=tok999&expiry=1700000000000"))
        assertEquals(null, HostParse.doodStream(page("playmogo-turnstile.html")))
    }

    @Test fun `unplayable hosts are skipped`() {
        assertTrue(isUnplayableUrl("https://mega.nz/embed/abc#key"))
        assertTrue(isUnplayableUrl("https://player.abyssplayer.com/k7UTm4clT"))
        assertTrue(!isUnplayableUrl("https://pixeldrain.com/u/abc"))
    }
}
