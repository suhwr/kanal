package com.suhwr.kanal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AniMetaTest {
    private fun json(name: String) = javaClass.getResource("/meta/$name")!!.readText()

    @Test fun `season wording is made uniform`() {
        assertEquals("black clover s2", AniMeta.normalize("Black Clover 2nd Season"))
        assertEquals("black clover s2", AniMeta.normalize("Black Clover Season 2"))
        assertEquals("black clover s2", AniMeta.normalize("Black Clover S2 Sub Indo"))
        assertEquals("overlord s2", AniMeta.normalize("Overlord II"))
        assertEquals("shuiro no kamen", AniMeta.normalize("Shuiro no Kamen!"))
        assertEquals("", AniMeta.normalize("ブラッククローバー"))
    }

    @Test fun `picks the same show among seasons and movies`() {
        val all = json("anilist-black-clover-ambiguous.json")
        assertEquals(97940, AniMeta.pick(all, "Black Clover")!!.anilistId)
        assertEquals(195604, AniMeta.pick(all, "Black Clover Season 2")!!.anilistId)
        assertNull(AniMeta.pick(all, "Shuiro no Kamen"))
    }

    @Test fun `airing details`() {
        val m = AniMeta.pick(json("anilist-black-clover.json"), "Black Clover 2nd Season")!!
        assertEquals(195604, m.anilistId)
        assertEquals("RELEASING", m.status)
        assertTrue(m.nextEpisode != null && m.nextAiringAt != null)
        assertTrue(m.banner!!.startsWith("https://"))
        assertEquals(195571, AniMeta.pick(json("anilist-shuiro.json"), "Shuiro no Kamen")!!.anilistId)
    }

    @Test fun `episode details from ani zip`() {
        val eps = AniMeta.parseEpisodes(json("anizip-black-clover.json"))
        assertEquals((1..12).toSet(), eps.keys)
        val first = eps.getValue(1)
        assertTrue(first.image!!.startsWith("https://"))
        assertTrue(first.airedAtMs!! > 1_700_000_000_000L)
        assertTrue(eps.values.count { it.image != null } >= 10)
        assertNull(AniMeta.episodeTitle(EpisodeInfo("Episode 3", null, null, null, null)))
        assertEquals("Asta and Yuno", AniMeta.episodeTitle(EpisodeInfo("Asta and Yuno", null, null, null, null)))
    }
}
