package com.suhwr.kanal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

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

    @Test fun `gofile, mediafire, krakenfiles, streamtape, mixdrop, and inner iframe`() {
        assertEquals("AbC123", HostParse.gofileContentId("https://gofile.io/d/AbC123"))
        val gf = HostParse.gofileFiles(
            """{"status":"ok","data":{"children":{"f1":{"type":"file","name":"Ep_01_720p.mp4","mimetype":"video/mp4","link":"https://store1.gofile.io/download/web/id/Ep_01_720p.mp4"},"f2":{"type":"file","name":"cover.jpg","mimetype":"image/jpeg","link":"https://store1.gofile.io/cover.jpg"}}}}""",
        )
        assertEquals(1, gf.size)
        assertEquals(720, Quality.height(gf.first().label))

        val mf = HostParse.mediafire("""<a id="downloadButton" href="https://download123.mediafire.com/abc/ep01_1080p.mp4">Download</a>""")!!
        assertTrue(mf.url.startsWith("https://download123.mediafire.com/"))

        val kfDirect = HostParse.krakenfilesDirect("""<video><source src="//cdn.krakenfiles.com/v/abc.mp4"></video>""")!!
        assertEquals("https://cdn.krakenfiles.com/v/abc.mp4", kfDirect.url)
        val kfForm = HostParse.krakenfilesForm("""<form id="dl-form" action="/download/abc"><input name="token" value="tok42"></form>""")!!
        assertEquals("/download/abc" to "tok42", kfForm)
        assertEquals("https://cdn.krakenfiles.com/get/abc", HostParse.krakenfilesJsonUrl("""{"status":"ok","url":"https://cdn.krakenfiles.com/get/abc"}"""))

        val st = HostParse.streamtape("""<script>document.getElementById('norobotlink').innerHTML = '//streamtape.com/get_video?id=abc' + ('xyz&expires=123').substring(3);</script>""")!!
        assertEquals("https://streamtape.com/get_video?id=abc&expires=123&stream=1", st.url)

        val md = HostParse.mixdrop("""<script>MDCore.wurl = "//a-1.mixdrop.to/v/abc.mp4";</script>""")!!
        assertEquals("https://a-1.mixdrop.to/v/abc.mp4", md.url)

        assertEquals("https://target.example/go", HostParse.metaRefresh("""<meta http-equiv="refresh" content="0;url=https://target.example/go">"""))
        assertEquals("https://player.example/embed/1", HostParse.innerIframe("""<iframe src="about:blank"></iframe><iframe data-src="https://player.example/embed/1"></iframe>"""))
    }

    @Test fun `oppafile extracts video sources with inline param and skips audio`() {
        val sources = HostParse.oppafile(page("oppafile.html"), "https://oppafile.org/embed/dcc8380855c7b309f6d3d483e7db6898")
        assertTrue(sources.size >= 3)
        assertTrue(sources.all { it.url.startsWith("https://oppafile.org/api/v1/media/") && "inline=1" in it.url })
        assertTrue(sources.none { it.url.contains(".m4a") })
        assertTrue(sources.any { Quality.height(it.label) == 1080 })
        assertTrue(sources.any { Quality.height(it.label) == 720 })
        assertTrue(sources.any { Quality.height(it.label) == 360 })
    }

    @Test fun `putarin extracts config and decrypts aes-gcm payload`() {
        val cfg = HostParse.putarinConfig(page("putarin.html"))!!
        assertTrue(cfg.nonce.isNotBlank())
        assertTrue(cfg.data.isNotBlank())

        val keyHex = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
        val keyBytes = keyHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val iv = ByteArray(12) { (it + 1).toByte() }
        val payload = """{"file":"\/api\/hls?t=sample","type":"hls"}""".toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        val sealed = iv + cipher.doFinal(payload)
        val video = HostParse.putarinDecrypt(Base64.getEncoder().encodeToString(sealed), keyHex, "https://putarin.xyz/e/abc")!!
        assertEquals("https://putarin.xyz/api/hls?t=sample", video.url)
    }

    @Test fun `morencius and luplaylu packed pages yield m3u8`() {
        val earn = HostParse.jwSources(page("morencius.html"), "https://morencius.com/embed/o9dynptqk1ij")
        assertTrue(earn.any { ".m3u8" in it.url && it.url.startsWith("https://") })
        assertTrue(earn.first().url.startsWith("https://morencius.com/stream/"))
        val lulu = HostParse.jwSources(page("luplaylu.html"), "https://luplaylu.com/e/htd5nltc3c92")
        assertTrue(lulu.any { ".m3u8" in it.url && it.url.startsWith("https://") })
        assertEquals(
            "k5ZtqGsBUyyG0OO1MfA",
            HostParse.dailymotionWrapperId("https://player.nunadrama.sbs/index.php?video=k5ZtqGsBUyyG0OO1MfA&autoplay=1&mute=1"),
        )
    }
}
