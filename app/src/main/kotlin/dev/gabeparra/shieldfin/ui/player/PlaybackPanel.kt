package dev.gabeparra.shieldfin.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.gabeparra.shieldfin.data.Settings
import dev.gabeparra.shieldfin.data.SubtitleSize
import dev.gabeparra.shieldfin.ui.components.tryRequestFocus
import dev.gabeparra.shieldfin.ui.theme.Palette
import kotlin.math.abs

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

/** "+0.3 s", "−150 ms", "0" */
internal fun formatDelay(ms: Int): String = when {
    ms == 0 -> "0"
    abs(ms) >= 1000 || ms % 100 == 0 && abs(ms) >= 300 -> (if (ms > 0) "+" else "−") + "%.1f s".format(abs(ms) / 1000f)
    else -> (if (ms > 0) "+" else "−") + "${abs(ms)} ms"
}

internal fun formatSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}×" else "${speed}×".replace(".0×", "×")

/** Steps a delay, faster while the key is held. */
internal fun stepDelay(current: Int, direction: Int, repeat: Int, small: Int, limit: Int): Int {
    val step = when {
        repeat > 20 -> small * 10
        repeat > 6 -> small * 4
        else -> small
    }
    return (current + direction * step).coerceIn(-limit, limit)
}

/**
 * Speed, lip sync and subtitle look, changed with left/right while watching.
 * Subtitle delay resets with each video; audio delay and the subtitle look are kept.
 */
@Composable
fun PlaybackPanel(
    sync: SyncState,
    settings: Settings,
    live: Boolean,
    styledSubtitleSelected: Boolean,
    onSpeed: (Float) -> Unit,
    onSubtitleDelay: (Int) -> Unit,
    onAudioDelay: (Int) -> Unit,
    onSubtitleSize: (SubtitleSize) -> Unit,
    onSubtitleBackground: (Boolean) -> Unit,
) {
    val first = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(420.dp)
                .background(Palette.Surface.copy(alpha = 0.97f))
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup()
                .padding(horizontal = 20.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Playback", style = MaterialTheme.typography.headlineSmall, color = Palette.Text, modifier = Modifier.padding(bottom = 8.dp))
            if (!live) {
                Stepper("Speed", formatSpeed(sync.speed), Modifier.focusRequester(first)) { dir, _ ->
                    val i = SPEEDS.indexOfFirst { it >= sync.speed }.coerceAtLeast(0)
                    onSpeed(SPEEDS[(i + dir).coerceIn(0, SPEEDS.lastIndex)])
                }
            }
            Stepper(
                "Subtitle delay",
                formatDelay(sync.subtitleDelayMs),
                if (live) Modifier.focusRequester(first) else Modifier,
                hint = if (styledSubtitleSelected) "Doesn't apply to styled (ASS) subtitles" else "← Earlier   Later →",
            ) { dir, repeat ->
                onSubtitleDelay(stepDelay(sync.subtitleDelayMs, dir, repeat, small = 100, limit = 30_000))
            }
            Stepper("Audio delay", formatDelay(sync.audioDelayMs), hint = "Sound ← earlier   later →") { dir, repeat ->
                onAudioDelay(stepDelay(sync.audioDelayMs, dir, repeat, small = 25, limit = 2_000))
            }
            Stepper("Subtitle size", settings.subtitleSize.label) { dir, _ ->
                val all = SubtitleSize.entries
                onSubtitleSize(all[(settings.subtitleSize.ordinal + dir).coerceIn(0, all.lastIndex)])
            }
            Stepper("Subtitle background", if (settings.subtitleBackground) "On" else "Off") { _, _ ->
                onSubtitleBackground(!settings.subtitleBackground)
            }
            Spacer(Modifier.weight(1f))
            Text(
                "Left and right change a setting. Audio delay and the subtitle look are kept for everything you watch.",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextMuted,
            )
        }
    }
    LaunchedEffect(Unit) {
        repeat(6) {
            if (first.tryRequestFocus()) return@LaunchedEffect
            kotlinx.coroutines.delay(16)
        }
    }
}

private val SubtitleSize.label get() = when (this) {
    SubtitleSize.Small -> "Small"
    SubtitleSize.Medium -> "Medium"
    SubtitleSize.Large -> "Large"
    SubtitleSize.Huge -> "Extra large"
}

@Composable
private fun Stepper(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    onStep: (direction: Int, repeat: Int) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = { onStep(1, 0) },
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionLeft -> { onStep(-1, e.nativeKeyEvent.repeatCount); true }
                    Key.DirectionRight -> { onStep(1, e.nativeKeyEvent.repeatCount); true }
                    else -> false
                }
            },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = Palette.SurfaceHighest,
            contentColor = Palette.Text,
            focusedContentColor = Palette.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (focused) Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(value, style = MaterialTheme.typography.titleMedium, color = if (focused) Palette.Text else Palette.TextMuted)
                if (focused) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(20.dp))
            }
            if (focused && hint != null) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = Palette.TextMuted)
            }
        }
    }
}
