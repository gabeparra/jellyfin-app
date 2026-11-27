package dev.gabeparra.shieldfin.ui.components

import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.ui.focus.FocusRequester

/** Scrolls a vertical list so the focused row's top sits [topPx] below the list's top, always. */
class PivotSpec(private val topPx: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - topPx
}

/**
 * Keeps the focused card between the row's start padding and [endFraction] of
 * its width, so it never hides under the navigation rail and the next card
 * always peeks in from the right.
 */
class ComfortZoneSpec(private val startPx: Float, private val endFraction: Float = 0.82f) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val end = containerSize * endFraction
        return when {
            offset < startPx -> offset - startPx
            offset + size > end -> (offset + size - end).coerceAtMost(offset - startPx)
            else -> 0f
        }
    }
}

/** requestFocus that doesn't crash when the target isn't laid out yet. */
fun FocusRequester.tryRequestFocus(): Boolean = runCatching { requestFocus() }.isSuccess
