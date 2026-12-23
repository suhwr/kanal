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
        assertEquals(24, first.runtimeMinutes)
        assertEquals(25, eps.getValue(12).runtimeMinutes)
        assertTrue(eps.values.count { it.image != null } >= 10)
        assertNull(AniMeta.episodeTitle(EpisodeInfo("Episode 3", null, null, null, null)))
        assertEquals("Asta and Yuno", AniMeta.episodeTitle(EpisodeInfo("Asta and Yuno", null, null, null, null)))
    }

    @Test fun `smart search candidates and year extraction`() {
        assertEquals(2011, AniMeta.extractYear("Hunter x Hunter (2011)"))
        assertNull(AniMeta.extractYear("Black Clover"))
        assertEquals(
            listOf("Shingeki no Kyojin", "Attack on Titan"),
            AniMeta.titleCandidates("Shingeki no Kyojin (Attack on Titan)"),
        )
        assertEquals(
            listOf("Boku no Hero Academia Season 7", "My Hero Academia Season 7"),
            AniMeta.titleCandidates("Boku no Hero Academia (My Hero Academia) Season 7 Sub Indo"),
        )
        assertEquals(
            listOf("Tougen Anki: Nikko Kegon no Taki-hen", "Tougen Anki"),
            AniMeta.searchQueries("Tougen Anki: Nikko Kegon no Taki-hen"),
        )
        assertEquals("overlord s5", AniMeta.normalize("Overlord V [BD]"))
    }

    @Test fun `matches romaji variants, typos, parenthetical titles, and respects season`() {
        val sample = """{"data":{"Page":{"media":[
            {"id":101,"title":{"romaji":"Hunter x Hunter","english":"Hunter x Hunter"},"seasonYear":1999,"format":"TV"},
            {"id":102,"title":{"romaji":"Hunter x Hunter (2011)","english":"Hunter x Hunter"},"seasonYear":2011,"format":"TV"},
            {"id":201,"title":{"romaji":"Shingeki no Kyojin","english":"Attack on Titan"},"seasonYear":2013,"format":"TV"},
            {"id":301,"title":{"romaji":"Uchi no Otooto-domo ga Sumimasen","english":null},"seasonYear":2026,"format":"TV"},
            {"id":401,"title":{"romaji":"Re:ZERO -Starting Life in Another World-","english":"Re:ZERO"},"seasonYear":2016,"format":"TV"},
            {"id":501,"title":{"romaji":"Kaguya-sama wa Kokurasetai","english":"Kaguya-sama: Love is War"},"seasonYear":2019,"format":"TV"},
            {"id":601,"title":{"romaji":"Overlord","english":"Overlord"},"seasonYear":2015,"format":"TV"},
            {"id":602,"title":{"romaji":"Overlord II","english":"Overlord II"},"seasonYear":2018,"format":"TV"}
        ]}}}"""
        assertEquals(102, AniMeta.pick(sample, "Hunter x Hunter (2011)")!!.anilistId)
        assertEquals(201, AniMeta.pick(sample, "Shingeki no Kyojin (Attack on Titan)")!!.anilistId)
        assertEquals(301, AniMeta.pick(sample, "Uchi no Otouto domo ga Sumimasen")!!.anilistId)
        assertEquals(401, AniMeta.pick(sample, "Re Zero")!!.anilistId)
        assertEquals(501, AniMeta.pick(sample, "Kaguya Sama Love Is War")!!.anilistId)
        assertEquals(602, AniMeta.pick(sample, "Overlord Season 2")!!.anilistId)
        assertEquals(601, AniMeta.pick(sample, "Overlord")!!.anilistId)
    }
}
