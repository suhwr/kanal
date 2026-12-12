package com.suhwr.kanal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QualityTest {
    @Test fun `height from site labels`() {
        assertEquals(720, Quality.height("Mp4 720p"))
        assertEquals(1080, Quality.height("1080p [1]"))
        assertEquals(480, Quality.height("m480p"))
        assertEquals(360, Quality.height("360P"))
        assertEquals(1080, Quality.height("FHD"))
        assertNull(Quality.height("HD-1"))
        assertNull(Quality.height(null))
        assertNull(Quality.height("Episode 12"))
    }

    @Test fun `direct video detection`() {
        assertEquals(true, Quality.isDirectVideo("https://x.y/a.mp4?t=1"))
        assertEquals(true, Quality.isDirectVideo("https://rr1---sn.googlevideo.com/videoplayback?expire=1"))
        assertEquals(false, Quality.isDirectVideo("https://pixeldrain.com/u/abc"))
    }
}
