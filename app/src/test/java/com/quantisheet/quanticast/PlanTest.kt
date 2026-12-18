package com.quantisheet.quanticast

import com.quantisheet.quanticast.core.Files
import com.quantisheet.quanticast.core.Plan
import com.quantisheet.quanticast.core.Quality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanTest {
    @Test fun sizes() {
        assertEquals(864 to 1920, Plan.encodedSize(1080, 2400)) // a tall phone keeps its shape
        assertEquals(1920 to 864, Plan.encodedSize(2400, 1080))
        assertEquals(720 to 1600, Plan.encodedSize(720, 1600))
        val (w, h) = Plan.encodedSize(2560, 1600)
        assertTrue(w % 16 == 0 && h % 16 == 0 && w <= 1920 && h <= 1080)
    }

    @Test fun meetingFilesStaySmall() {
        val (w, h) = Plan.encodedSize(1080, 2400)
        val gbPerHour = (Plan.videoBitsPerSecond(w, h, 30, Quality.Small) + Plan.audioBitsPerSecond(Quality.Small)) * 3600.0 / 8 / 1e9
        assertTrue("$gbPerHour GB an hour", gbPerHour < 0.8)
    }

    @Test fun words() {
        assertEquals("00:00:06", Plan.clock(6.4))
        assertEquals("01:02:03", Plan.clock(3723.0))
        assertEquals("83 KB", Plan.size(83_000))
        assertEquals("Saving a bid", Files.fromTitle("Saving a bid"))
        assertEquals("a b", Files.fromTitle("a/b"))
        assertEquals("Guide", Files.fromTitle(" .. "))
    }
}
