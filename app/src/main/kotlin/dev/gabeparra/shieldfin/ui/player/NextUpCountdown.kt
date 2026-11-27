package dev.gabeparra.shieldfin.ui.player

/**
 * The Up Next countdown. It counts playing time from the moment the credits
 * are reached, not from where the credits start, so resuming or seeking into
 * the credits still gets the whole countdown instead of jumping straight to the
 * next episode. Pausing or buffering holds it; going back before the credits
 * resets it.
 */
class NextUpCountdown {
    private var playedMs = -1L // -1: not counting
    private var lastTickMs = 0L

    /** Seconds left (0 means play the next episode now), or null when not in the credits. */
    fun update(inCredits: Boolean, playing: Boolean, nowMs: Long, totalSeconds: Int): Int? {
        if (!inCredits) {
            playedMs = -1
            return null
        }
        if (playedMs < 0) playedMs = 0
        else if (playing) playedMs += (nowMs - lastTickMs).coerceIn(0, MAX_STEP_MS)
        lastTickMs = nowMs
        return (totalSeconds - (playedMs / 1000).toInt()).coerceAtLeast(0)
    }

    fun reset() {
        playedMs = -1
    }

    private companion object {
        // The player ticks every 250 ms; a longer gap (app in the background) shouldn't eat the countdown.
        const val MAX_STEP_MS = 1_000L
    }
}
