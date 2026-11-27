package dev.gabeparra.shieldfin.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextUpCountdownTest {
    /** Ticks every 250 ms like the player, from [fromMs] for [seconds], returning the last value. */
    private fun NextUpCountdown.play(fromMs: Long, seconds: Int, playing: Boolean = true): Int? {
        var left: Int? = null
        for (t in 0..seconds * 4) left = update(inCredits = true, playing = playing, nowMs = fromMs + t * 250L, totalSeconds = 10)
        return left
    }

    @Test
    fun resumingInsideTheCreditsStillGetsTheWholeCountdown() {
        // The bug: resuming 11 s past where the credits start went straight to the next episode.
        val c = NextUpCountdown()
        assertEquals(10, c.update(inCredits = true, playing = true, nowMs = 0, totalSeconds = 10))
        assertEquals(6, c.play(fromMs = 0, seconds = 4))
        assertEquals(0, c.play(fromMs = 4_000, seconds = 6))
    }

    @Test
    fun pausingHoldsTheCountdown() {
        val c = NextUpCountdown()
        assertEquals(7, c.play(fromMs = 0, seconds = 3))
        assertEquals(7, c.play(fromMs = 3_000, seconds = 60, playing = false))
        assertEquals(5, c.play(fromMs = 63_000, seconds = 2))
    }

    @Test
    fun goingBackBeforeTheCreditsResetsIt() {
        val c = NextUpCountdown()
        assertEquals(5, c.play(fromMs = 0, seconds = 5))
        assertNull(c.update(inCredits = false, playing = true, nowMs = 6_000, totalSeconds = 10))
        assertEquals(10, c.update(inCredits = true, playing = true, nowMs = 7_000, totalSeconds = 10))
    }

    @Test
    fun aLongGapBetweenTicksDoesNotEatTheCountdown() {
        val c = NextUpCountdown()
        c.update(inCredits = true, playing = true, nowMs = 0, totalSeconds = 10)
        assertEquals(9, c.update(inCredits = true, playing = true, nowMs = 30_000, totalSeconds = 10))
    }

    @Test
    fun resetStartsOverForTheNextEpisode() {
        val c = NextUpCountdown()
        c.play(fromMs = 0, seconds = 8)
        c.reset()
        assertEquals(10, c.update(inCredits = true, playing = true, nowMs = 9_000, totalSeconds = 10))
    }
}
