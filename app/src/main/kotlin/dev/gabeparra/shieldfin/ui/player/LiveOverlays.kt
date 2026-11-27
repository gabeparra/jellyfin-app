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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.gabeparra.shieldfin.data.GuideProgram
import dev.gabeparra.shieldfin.data.ImageRef
import dev.gabeparra.shieldfin.data.audioLabel
import dev.gabeparra.shieldfin.data.channelNumberText
import dev.gabeparra.shieldfin.data.toGuideProgram
import dev.gabeparra.shieldfin.ui.components.ActionButton
import dev.gabeparra.shieldfin.ui.components.Artwork
import dev.gabeparra.shieldfin.ui.components.RoundIconButton
import dev.gabeparra.shieldfin.ui.components.tryRequestFocus
import dev.gabeparra.shieldfin.ui.livetv.clock
import dev.gabeparra.shieldfin.ui.theme.Palette
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.ImageType
import java.time.Instant

private val LiveEdge = 48.dp

private fun BaseItemDto.logo(): ImageRef? =
    imageTags?.get(ImageType.PRIMARY)?.let { ImageRef(id, ImageType.PRIMARY, it, null) }

@Composable
private fun ChannelTitle(channel: BaseItemDto, big: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        channel.channelNumberText?.let {
            Text(
                it,
                style = if (big) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Palette.Text,
                modifier = Modifier.padding(end = 14.dp),
            )
        }
        Box(Modifier.size(width = if (big) 84.dp else 64.dp, height = if (big) 48.dp else 36.dp)) {
            Artwork(channel.logo(), Modifier.fillMaxSize(), crop = false, contentScale = ContentScale.Fit, showPlaceholder = false)
        }
        Text(
            channel.name.orEmpty(),
            style = if (big) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
            color = Palette.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 14.dp),
        )
    }
}

@Composable
private fun ProgramLines(now: GuideProgram?, next: GuideProgram?, at: Instant) {
    if (now == null) {
        Text("No guide information", style = MaterialTheme.typography.titleMedium, color = Palette.TextMuted)
        return
    }
    Text(now.title, style = MaterialTheme.typography.titleLarge, color = Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(now.start.clock(), style = MaterialTheme.typography.labelMedium, color = Palette.TextMuted)
        Box(Modifier.weight(1f).padding(horizontal = 10.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.2f))) {
            Box(Modifier.fillMaxWidth(now.progress(at)).fillMaxHeight().background(Palette.Cyan))
        }
        Text(now.end.clock(), style = MaterialTheme.typography.labelMedium, color = Palette.TextMuted)
    }
    next?.let {
        Text(
            "Next: ${it.title} at ${it.start.clock()}",
            style = MaterialTheme.typography.bodyMedium,
            color = Palette.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** Shown for a few seconds after changing channel, and while channel up/down is still being pressed. */
@Composable
fun ChannelBanner(live: LiveInfo) {
    val channel = live.pending ?: live.channel
    val zapping = live.pending != null
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(230.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f)))),
        )
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = LiveEdge, vertical = 32.dp)) {
            ChannelTitle(channel, big = true)
            Column(Modifier.width(720.dp).padding(top = 12.dp)) {
                when {
                    zapping -> {
                        val current = channel.currentProgram?.toGuideProgram()
                        Text(current?.title ?: " ", style = MaterialTheme.typography.titleLarge, color = Palette.TextMuted, maxLines = 1)
                    }
                    else -> ProgramLines(live.now, live.next, Instant.now())
                }
            }
        }
    }
}

/** The Live TV version of the controls: what's on, no seek bar, and the channel tools. */
@Composable
fun LiveControls(
    ui: PlayerUi,
    focus: FocusRequester,
    onTogglePlay: () -> Unit,
    onLastChannel: () -> Unit,
    onPanel: (Panel) -> Unit,
    panelButtons: Map<Panel, FocusRequester>,
    panelOpen: Boolean,
) {
    val live = ui.live ?: return
    Box(Modifier.fillMaxSize().focusProperties { onEnter = { if (panelOpen) cancelFocusChange() }; canFocus = !panelOpen }.focusGroup()) {
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(320.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.93f)))),
        )
        Column(Modifier.align(Alignment.TopEnd).padding(end = LiveEdge, top = 28.dp), horizontalAlignment = Alignment.End) {
            Text(Instant.now().clock(), style = MaterialTheme.typography.headlineSmall, color = Palette.Text)
            Text("LIVE", style = MaterialTheme.typography.labelLarge, color = Palette.Danger, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = LiveEdge, vertical = 26.dp)) {
            ChannelTitle(live.channel, big = false)
            Column(Modifier.width(720.dp).padding(top = 10.dp)) {
                ProgramLines(live.now, live.next, Instant.now())
                live.now?.overview?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = Palette.Text.copy(alpha = 0.8f), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundIconButton(
                    if (ui.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (ui.playing) "Pause" else "Play",
                    onTogglePlay,
                    modifier = Modifier.focusRequester(focus),
                )
                ActionButton(
                    "Channels",
                    onClick = { onPanel(Panel.Channels) },
                    icon = Icons.AutoMirrored.Filled.List,
                    modifier = Modifier.focusRequester(panelButtons.getValue(Panel.Channels)),
                )
                ActionButton("Last channel", onClick = onLastChannel, icon = Icons.Filled.History)
                Spacer(Modifier.weight(1f))
                val stream = ui.stream
                if (stream?.subtitleStreams.orEmpty().isNotEmpty()) {
                    val sub = stream?.subtitleStreams?.firstOrNull { it.index == ui.subtitleIndex }
                    ActionButton(
                        sub?.language?.uppercase() ?: if (sub != null) "On" else "Off",
                        onClick = { onPanel(Panel.Subtitles) },
                        icon = Icons.Filled.Subtitles,
                        modifier = Modifier.focusRequester(panelButtons.getValue(Panel.Subtitles)),
                    )
                }
                if (stream?.audioStreams.orEmpty().size > 1) {
                    val audio = stream?.audioStreams?.firstOrNull { it.index == ui.audioIndex }
                    ActionButton(
                        audio?.let(::audioLabel) ?: "Audio",
                        onClick = { onPanel(Panel.Audio) },
                        icon = Icons.Filled.Audiotrack,
                        modifier = Modifier.focusRequester(panelButtons.getValue(Panel.Audio)),
                    )
                }
                RoundIconButton(
                    Icons.Filled.Tune,
                    "Sync and subtitle size",
                    { onPanel(Panel.Playback) },
                    modifier = Modifier.focusRequester(panelButtons.getValue(Panel.Playback)),
                )
                RoundIconButton(
                    Icons.Filled.Info,
                    "Playback info",
                    { onPanel(Panel.Info) },
                    modifier = Modifier.focusRequester(panelButtons.getValue(Panel.Info)),
                )
            }
        }
    }
}

/** Every channel with what's on, to jump straight to one while watching. */
@Composable
fun ChannelsPanel(channels: List<BaseItemDto>, current: BaseItemDto, onPick: (BaseItemDto) -> Unit) {
    val first = remember { FocusRequester() }
    val start = channels.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (start - 3).coerceAtLeast(0))
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(460.dp)
                .background(Palette.Surface.copy(alpha = 0.97f))
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup()
                .padding(horizontal = 20.dp, vertical = 28.dp),
        ) {
            Text("Channels", style = MaterialTheme.typography.headlineSmall, color = Palette.Text, modifier = Modifier.padding(bottom = 14.dp))
            LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(channels, key = { _, ch -> ch.id }) { i, ch ->
                    val isCurrent = ch.id == current.id
                    ListItem(
                        selected = isCurrent,
                        onClick = { onPick(ch) },
                        leadingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(ch.channelNumberText.orEmpty(), style = MaterialTheme.typography.titleSmall, modifier = Modifier.width(36.dp))
                                Box(Modifier.size(width = 48.dp, height = 28.dp)) {
                                    Artwork(ch.logo(), Modifier.fillMaxSize(), crop = false, contentScale = ContentScale.Fit, showPlaceholder = false)
                                }
                            }
                        },
                        headlineContent = { Text(ch.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = ch.currentProgram?.name?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent, selectedContainerColor = Palette.SurfaceHigh),
                        modifier = if (i == start) Modifier.focusRequester(first) else Modifier,
                    )
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        repeat(10) {
            if (first.tryRequestFocus()) return@LaunchedEffect
            kotlinx.coroutines.delay(16)
        }
    }
}
