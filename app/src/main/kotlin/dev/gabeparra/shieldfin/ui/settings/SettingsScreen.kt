package dev.gabeparra.shieldfin.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.gabeparra.shieldfin.BuildConfig
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.FrameRateMatching
import dev.gabeparra.shieldfin.data.SegmentAction
import dev.gabeparra.shieldfin.data.Settings
import dev.gabeparra.shieldfin.data.SubtitleSize
import dev.gabeparra.shieldfin.ui.components.tryRequestFocus
import dev.gabeparra.shieldfin.ui.shell.RailWidth
import dev.gabeparra.shieldfin.ui.theme.Palette
import kotlinx.coroutines.launch

private val bitrates = listOf(0, 120, 80, 60, 40, 20, 10, 6, 3)

private fun <E : Enum<E>> E.next(values: Array<E>): E = values[(ordinal + 1) % values.size]

private fun onOff(on: Boolean) = if (on) "On" else "Off"

private fun SegmentAction.label() = when (this) {
    SegmentAction.Off -> "Don't skip"
    SegmentAction.AskToSkip -> "Show skip button"
    SegmentAction.AutoSkip -> "Skip automatically"
}

private fun FrameRateMatching.label() = when (this) {
    FrameRateMatching.Off -> "Off"
    FrameRateMatching.FrameRate -> "Frame rate"
    FrameRateMatching.FrameRateAndResolution -> "Frame rate and resolution"
}

@Composable
fun SettingsScreen() {
    val container = LocalContext.current.appContainer
    val s by container.prefs.settings.collectAsState(initial = Settings())
    val scope = rememberCoroutineScope()
    val session = container.sessions.current
    val device = remember { runCatching { container.capabilities.summary() }.getOrDefault(emptyList()) }
    val first = remember { FocusRequester() }
    fun update(f: (Settings) -> Settings) {
        scope.launch { container.prefs.update(f) }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = RailWidth + 28.dp, end = 160.dp, top = 32.dp, bottom = 64.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item { Text("Settings", style = MaterialTheme.typography.headlineLarge, color = Palette.Text, modifier = Modifier.padding(bottom = 12.dp)) }

        item { Header("Playback") }
        item {
            Row(
                "Maximum streaming quality",
                if (s.maxBitrateMbps == 0) "Original (no limit)" else "${s.maxBitrateMbps} Mbps",
                "Above this the server converts video to a lower bitrate. Leave at Original on your home network.",
                Modifier.focusRequester(first),
            ) { update { it.copy(maxBitrateMbps = bitrates[(bitrates.indexOf(it.maxBitrateMbps) + 1) % bitrates.size]) } }
        }
        item {
            Row("Audio passthrough", onOff(s.audioPassthrough), "Send Dolby Digital, DD+ and Atmos as-is to your TV or receiver when it supports them.") {
                update { it.copy(audioPassthrough = !it.audioPassthrough) }
            }
        }
        item {
            Row(
                "Decode DTS and TrueHD on this device",
                onOff(s.decodeAudioOnDevice),
                "Formats your TV can't take are decoded here to multichannel PCM, instead of the server converting the audio.",
            ) { update { it.copy(decodeAudioOnDevice = !it.decodeAudioOnDevice) } }
        }
        item {
            Row("Match frame rate", s.frameRateMatching.label(), "Switch the TV to the video's frame rate (24p film at 23.976 Hz) so motion is smooth.") {
                update { it.copy(frameRateMatching = it.frameRateMatching.next(FrameRateMatching.entries.toTypedArray())) }
            }
        }
        item {
            Row("Play next episode automatically", onOff(s.autoplayNextEpisode), "With a ${s.nextEpisodeCountdownSeconds}-second countdown you can cancel.") {
                update { it.copy(autoplayNextEpisode = !it.autoplayNextEpisode) }
            }
        }
        item {
            Row("Skip forward/back step", "${s.seekStepSeconds} seconds", "How far left and right jump while watching.") {
                update { it.copy(seekStepSeconds = listOf(5, 10, 15, 30)[(listOf(5, 10, 15, 30).indexOf(it.seekStepSeconds) + 1) % 4]) }
            }
        }

        item { Header("Skipping (needs intro/credits detection on the server)") }
        item { Row("Intros", s.introAction.label()) { update { it.copy(introAction = it.introAction.next(SegmentAction.entries.toTypedArray())) } } }
        item { Row("Credits", s.creditsAction.label()) { update { it.copy(creditsAction = it.creditsAction.next(SegmentAction.entries.toTypedArray())) } } }
        item { Row("Recaps", s.recapAction.label()) { update { it.copy(recapAction = it.recapAction.next(SegmentAction.entries.toTypedArray())) } } }
        item { Row("Previews", s.previewAction.label()) { update { it.copy(previewAction = it.previewAction.next(SegmentAction.entries.toTypedArray())) } } }

        item { Header("Subtitles") }
        item {
            Row("Styled subtitles (ASS/SSA)", onOff(s.styledSubtitles), "Render anime-style subtitles with their fonts, colors and positions.") {
                update { it.copy(styledSubtitles = !it.styledSubtitles) }
            }
        }
        item { Row("Size", s.subtitleSize.name) { update { it.copy(subtitleSize = it.subtitleSize.next(SubtitleSize.entries.toTypedArray())) } } }
        item { Row("Background box", onOff(s.subtitleBackground)) { update { it.copy(subtitleBackground = !it.subtitleBackground) } } }

        item { Header("Account") }
        if (session != null) {
            item {
                Row("Switch user", "${session.user.name} on ${session.server.name}") {
                    scope.launch { container.sessions.switchUser() }
                }
            }
            item {
                Row("Sign out", "Forget this user's sign-in on this device") {
                    scope.launch { container.sessions.signOut() }
                }
            }
        }

        item { Header("This device") }
        items(device) { (k, v) -> Row(k, v) {} }
        item { Row("Shieldfin", "Version ${BuildConfig.VERSION_NAME}") {} }
    }
    LaunchedEffect(Unit) { first.tryRequestFocus() }
}

@Composable
private fun Header(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = Palette.VioletBright,
        modifier = Modifier.padding(top = 18.dp, bottom = 4.dp),
    )
}

@Composable
private fun Row(
    title: String,
    value: String,
    description: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier,
        headlineContent = { Text(title) },
        supportingContent = description?.let { { Text(it, maxLines = 2) } },
        trailingContent = { Text(value, style = MaterialTheme.typography.titleSmall, color = Palette.Cyan) },
        colors = ListItemDefaults.colors(containerColor = Palette.Surface.copy(alpha = 0.6f)),
    )
}
