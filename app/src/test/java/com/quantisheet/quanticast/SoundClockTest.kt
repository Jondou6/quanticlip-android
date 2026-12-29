package com.quantisheet.quanticast

import com.quantisheet.quanticast.core.SoundClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundClockTest {
    private val rate = 48_000

    @Test fun inStepNeedsNothing() {
        val c = SoundClock(rate, frame0Us = 1_000_000)
        c.wrote(48_000) // one second written, one second read
        // Android says sample 48,000 sat at 2.0 s: exactly where we stamped it.
        assertEquals(0, c.correction(atNs = 2_000_000_000, position = 48_000, read = 48_000, most = 1024))
    }

    @Test fun lostSamplesAreFilledWithSilence() {
        val c = SoundClock(rate, frame0Us = 1_000_000)
        c.wrote(48_000)
        // The device really reached this point 100 ms later than our count says: 4,800 samples went missing.
        assertEquals(4_800, c.correction(atNs = 2_100_000_000, position = 48_000, read = 48_000, most = 1024))
    }

    @Test fun aFastMicrophoneClockIsTrimmed() {
        val c = SoundClock(rate, frame0Us = 1_000_000)
        c.wrote(48_000 * 3600) // an hour
        // Over the hour the microphone ran 0.05% fast: 1.8 s of sound is stamped later than it happened.
        val fix = c.correction(atNs = (1_000_000 + 3600L * 1_000_000 - 1_800_000) * 1000, position = 48_000L * 3600, read = 48_000L * 3600, most = 1024)
        assertEquals(-1024, fix) // at most one chunk is left out each time, so the catch-up is gradual and never audible as a jump
    }

    @Test fun smallWobbleIsLeftAlone() {
        val c = SoundClock(rate, frame0Us = 0)
        c.wrote(4800)
        assertEquals(0, c.correction(atNs = 120_000_000, position = 4800, read = 4800, most = 1024)) // 20 ms off: within tolerance
        assertTrue(c.stampUs() == 100_000L)
    }
}
