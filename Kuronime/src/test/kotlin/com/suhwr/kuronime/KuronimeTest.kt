package com.suhwr.kuronime

import org.jsoup.Jsoup
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class KuronimeTest {
    private val base = "https://kuronime.sbs"
    private fun text(name: String) = javaClass.getResource("/kuronime/$name")!!.readText()
    private fun props(name: String) = KuronimeParser.props(Jsoup.parse(text(name), "$base/"))

    @Test fun `home sections`() {
        val home = props("home.html")
        val latest = KuronimeParser.homeSection(base, home, "latest")
        assertTrue(latest.size >= 10)
        assertTrue(latest.all { it.url.startsWith("$base/anime/") && it.label?.startsWith("Episode") == true })
        for (key in listOf("newRelease", "newAdded", "justCompleted")) assertTrue(key, KuronimeParser.homeSection(base, home, key).isNotEmpty())
        val page = Jsoup.parse(text("episode.html"), "$base/")
        assertEquals("kuro", KuronimeParser.keyNamespace(page))
        assertEquals("__Host-kucinghitam", KuronimeParser.cookiePrefix(page))
    }

    @Test fun `search api`() {
        val r = KuronimeParser.search(base, text("search.json"))
        assertTrue(r.isNotEmpty())
        assertEquals("$base/anime/naruto-shippuden", r.first().url)
    }

    @Test fun `detail and episodes`() {
        val d = KuronimeParser.detail(base, props("detail.html"))!!
        assertEquals("Shuiro no Kamen", d.title)
        assertFalse(d.synopsis.isNullOrBlank())
        assertEquals(1, d.episodes.first().number)
        val nums = d.episodes.mapNotNull { it.number }
        assertEquals(nums.sorted(), nums)
        assertTrue(d.episodes.all { it.url.startsWith("$base/") && it.name.startsWith("Episode") })
    }

    @Test fun `stream answer`() {
        val s = KuronimeParser.stream("""{"url":"https://x.kuroplayer.xyz/read.m3u8","player":{"vipLabel":"VIP Player"},"downloads":[{"label":"1080p","links":[{"host":"pixeldrain","name":"Pixeldrain"},{"host":"gofile"}]}]}""")
        assertEquals("https://x.kuroplayer.xyz/read.m3u8", s.hls)
        assertEquals("VIP Player", s.vipLabel)
        assertEquals(listOf(KuroDownload("1080p", "pixeldrain", "Pixeldrain"), KuroDownload("1080p", "gofile", "gofile")), s.downloads)
        assertEquals("https://pixeldrain.com/u/a", KuronimeParser.mirrorUrl("""{"url":"https://pixeldrain.com/u/a"}"""))
    }

    @Test fun `modern stream config defaults, xsrf fallback, and slug extraction`() {
        val bare = Jsoup.parse("<html><body></body></html>", "$base/")
        assertEquals("web-anime", KuronimeParser.keyNamespace(bare))
        assertEquals("app", KuronimeParser.cookiePrefix(bare))

        assertEquals("tok=1", KuronimeParser.findXsrf(mapOf("app-xsrf" to "tok%3D1"), "app"))
        assertEquals("tok=2", KuronimeParser.findXsrf(mapOf("__Host-other-xsrf" to "tok%3D2"), "app"))
        assertEquals("tok=3", KuronimeParser.findXsrf(mapOf("XSRF-TOKEN" to "tok%3D3"), "app"))

        val withSlug = KuronimeParser.props(
            Jsoup.parse("""<script data-page="app" type="application/json">{"props":{"episode":{"slug":"ep-slug-from-props"}}}</script>""", "$base/"),
        )
        assertEquals("ep-slug-from-props", KuronimeParser.episodeSlug(withSlug, "$base/fallback-slug?foo=bar"))
        assertEquals("fallback-slug", KuronimeParser.episodeSlug(null, "$base/fallback-slug/?foo=bar"))
    }

    @Test fun `stream waiting, embeds, mirrors, blogger filtering, and mirror job planning`() {
        val s = KuronimeParser.stream(
            """{
              "url":"https://x.kuroplayer.xyz/read.m3u8",
              "isWaiting":true,
              "player":{"vipLabel":"VIP Player"},
              "embeds":[{"label":"Server A","src":"/embed/a"}],
              "mirrors":[
                {"host":"doodstream","name":"DoodStream","sources":[{"label":"480p"},{"label":"1080p"}]},
                {"host":"mp4upload","name":"Mp4Upload","isOnTop":true,"sources":[{"label":"720p"}]}
              ],
              "blogger":{"label":"LOKALAN","isEngine":true,"endpoint":"/api/rs/blogger?t=abc"},
              "downloads":[
                {"label":"720p","links":[{"host":"doodstream","name":"Dood"},{"host":"gofile","name":"Gofile"}]},
                {"label":"1080p","links":[{"host":"pixeldrain","name":"Pixeldrain"},{"host":"gofile","name":"Gofile"}]}
              ]
            }""",
        )
        assertEquals(null, s.hls)
        assertEquals(listOf(KuroEmbed("Server A", "/embed/a")), s.embeds)
        assertEquals(KuroBlogger("LOKALAN", "/api/rs/blogger?t=abc", true), s.blogger)
        assertEquals(listOf("doodstream" to "1080p", "mp4upload" to "720p"), s.mirrors.map { it.host to it.label })

        val bSources = KuronimeParser.bloggerSources(
            """{"success":true,"sources":[
              {"label":"HD","link":"https://rr6---sn.googlevideo.com/videoplayback?ip=1.2.3.4&itag=22"},
              {"label":"Open","link":"https://cdn.example.com/video.mp4"}
            ]}""",
            "LOKALAN",
        )
        assertEquals(listOf(KuroEmbed("LOKALAN (Open)", "https://cdn.example.com/video.mp4")), bSources)

        val jobs = KuronimeParser.planMirrorJobs(s.mirrors, s.downloads, maxCalls = 5)
        assertEquals(
            listOf(
                KuroMirrorJob("embed", "mp4upload", "Mp4Upload", "720p"),
                KuroMirrorJob("embed", "doodstream", "DoodStream", "1080p"),
                KuroMirrorJob("download", "gofile", "Gofile", "1080p"),
                KuroMirrorJob("download", "gofile", "Gofile", "720p"),
                KuroMirrorJob("download", "pixeldrain", "Pixeldrain", "1080p"),
            ),
            jobs,
        )
    }

    @Test fun `decryptOrPlain passes through plaintext json`() {
        val client = KuroCrypto("web-anime")
        val plain = """{"url":"https://a/b.m3u8"}"""
        assertEquals(plain, client.decryptOrPlain(plain, "stream"))
    }

    @Test fun `hkdf matches RFC 5869 case 1`() {
        fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val okm = KuroCrypto.hkdf(ByteArray(22) { 0x0b }, hex("000102030405060708090a0b0c"), hex("f0f1f2f3f4f5f6f7f8f9"), 42)
        assertArrayEquals(hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"), okm)
    }

    @Test fun `decrypts a server answer`() {
        val client = KuroCrypto("kuro")
        // Play the server: ECDH with the client's key, derive, encrypt.
        val server = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val peer = KuroCrypto.decodePoint(client.publicRaw, (server.public as ECPublicKey).params)
        val shared = KeyAgreement.getInstance("ECDH").run { init(server.private); doPhase(peer, true); generateSecret() }
        val key = KuroCrypto.hkdf(shared, client.publicRaw, "kuro-response-v1:stream".toByteArray(), 32)
        val iv = ByteArray(12) { it.toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)); updateAAD("v1:stream".toByteArray())
        }
        val env = Envelope(1, KuroCrypto.b64(KuroCrypto.encodePoint(server.public as ECPublicKey)), KuroCrypto.b64(iv),
            KuroCrypto.b64(cipher.doFinal("""{"url":"https://a/b.m3u8"}""".toByteArray())))
        assertEquals("""{"url":"https://a/b.m3u8"}""", client.decrypt(env, "stream"))
    }

    @Test fun `ongoing card slug cleanup, search recovery, and html detail fallback`() {
        val arr = KuronimeParser.mapper.readTree(
            """[
              {"title":"Show A","slug":"show-a-episode-12-subtitle-indonesia","href":"/show-a-episode-12-subtitle-indonesia","episode":12},
              {"title":"Show B","slug":"wrong-slug","animeSlug":"real-slug","href":"/real-slug-episode-3-subtitle-indonesia","episode":3}
            ]""",
        )
        val cards = KuronimeParser.cards(base, arr)
        assertEquals(listOf("$base/anime/show-a", "$base/anime/real-slug"), cards.map { it.url })

        val searchJson = """{"anime":[{"title":"Other","slug":"other","href":"/anime/other"},{"title":"Real Show","slug":"real-show","href":"/anime/real-show"}]}"""
        assertEquals("$base/anime/real-show", KuronimeParser.matchSearchUrl(base, searchJson, "real-show-episode-10"))

        val htmlFallback = Jsoup.parse(
            """<html><body><main><h1>Fallback Show</h1><p>This is a fallback synopsis longer than thirty characters.</p><a href="/fallback-show-episode-1-subtitle-indonesia">Episode 1</a></main></body></html>""",
            "$base/",
        )
        val d = KuronimeParser.detailFromHtml(base, htmlFallback)!!
        assertEquals("Fallback Show", d.title)
        assertEquals(1, d.episodes.first().number)
    }
}
