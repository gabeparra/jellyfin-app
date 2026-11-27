package dev.gabeparra.shieldfin.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackPanelTest {
    @Test
    fun delaysReadNaturally() {
        assertEquals("0", formatDelay(0))
        assertEquals("+25 ms", formatDelay(25))
        assertEquals("−150 ms", formatDelay(-150))
        assertEquals("+0.3 s", formatDelay(300))
        assertEquals("−2.5 s", formatDelay(-2500))
    }

    @Test
    fun speedsReadNaturally() {
        assertEquals("1×", formatSpeed(1f))
        assertEquals("1.25×", formatSpeed(1.25f))
        assertEquals("2×", formatSpeed(2f))
    }

    @Test
    fun holdingAKeySpeedsUpTheStepAndStopsAtTheLimit() {
        assertEquals(100, stepDelay(0, 1, repeat = 0, small = 100, limit = 30_000))
        assertEquals(400, stepDelay(0, 1, repeat = 10, small = 100, limit = 30_000))
        assertEquals(-1000, stepDelay(0, -1, repeat = 30, small = 100, limit = 30_000))
        assertEquals(2_000, stepDelay(1_990, 1, repeat = 0, small = 25, limit = 2_000))
    }
}
