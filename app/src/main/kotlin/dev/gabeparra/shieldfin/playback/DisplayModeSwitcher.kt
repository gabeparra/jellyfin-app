package dev.gabeparra.shieldfin.playback

import android.view.Display
import android.view.Window
import dev.gabeparra.shieldfin.data.FrameRateMatching
import kotlin.math.abs

/** A display mode as plain numbers, so mode selection can be tested off-device. */
data class ModeInfo(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

private fun Display.Mode.info() = ModeInfo(modeId, physicalWidth, physicalHeight, refreshRate)

/**
 * Switches the HDMI output to the content's frame rate (23.976 film at
 * 23.976 Hz instead of 60) so motion doesn't judder, and back afterwards.
 * The Shield applies window.preferredDisplayModeId with a short HDMI resync.
 */
class DisplayModeSwitcher(private val window: Window, private val display: Display) {
    private var switched = false

    /** Returns true if the mode is changing, so playback should wait for the TV to resync. */
    fun match(fps: Float?, width: Int?, height: Int?, matching: FrameRateMatching): Boolean {
        if (fps == null) return false
        val current = display.mode.info()
        val best = bestMode(display.supportedModes.map { it.info() }, current, fps, width ?: 0, height ?: 0, matching)
            ?: return false
        if (best.id == current.id) return false
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.id }
        switched = true
        return true
    }

    fun restore() {
        if (!switched) return
        window.attributes = window.attributes.apply { preferredDisplayModeId = 0 }
        switched = false
    }

    companion object {
        /**
         * The mode whose refresh rate equals the content's frame rate (or exactly
         * twice it), at the current resolution, or for [FrameRateMatching.FrameRateAndResolution]
         * at the smallest resolution that still fits the video. 23.976 and 24 are
         * different rates: matching the wrong one still judders once a minute.
         */
        fun bestMode(
            modes: List<ModeInfo>,
            current: ModeInfo,
            fps: Float,
            width: Int,
            height: Int,
            matching: FrameRateMatching,
        ): ModeInfo? {
            if (matching == FrameRateMatching.Off || fps < 10f) return null
            fun rateScore(mode: ModeInfo): Int {
                val hz = mode.refreshRate
                return when {
                    abs(hz - fps) < 0.01f -> 2
                    abs(hz - 2 * fps) < 0.02f -> 1
                    else -> 0
                }
            }
            val sized = modes.filter { m ->
                when (matching) {
                    FrameRateMatching.FrameRate -> m.width == current.width && m.height == current.height
                    FrameRateMatching.FrameRateAndResolution -> m.width >= width && m.height >= height && m.width >= 1280
                    FrameRateMatching.Off -> false
                }
            }
            // Best rate match first; between equal matches, the smallest resolution that fits.
            return sized.filter { rateScore(it) > 0 }.maxWithOrNull(
                compareBy<ModeInfo>({ rateScore(it) }, { -(it.width.toLong() * it.height) }),
            )
        }
    }
}
