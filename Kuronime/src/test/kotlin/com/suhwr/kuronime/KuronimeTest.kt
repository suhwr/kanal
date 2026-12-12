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
        val s = KuronimeParser.stream("""{"url":"https://x.kuroplayer.xyz/read.m3u8","downloads":[{"label":"1080p","links":[{"host":"pixeldrain","name":"Pixeldrain"},{"host":"gofile"}]}]}""")
        assertEquals("https://x.kuroplayer.xyz/read.m3u8", s.hls)
        assertEquals(listOf(KuroDownload("1080p", "pixeldrain"), KuroDownload("1080p", "gofile")), s.downloads)
        assertEquals("https://pixeldrain.com/u/a", KuronimeParser.mirrorUrl("""{"url":"https://pixeldrain.com/u/a"}"""))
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
}
