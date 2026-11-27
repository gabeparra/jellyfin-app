package dev.gabeparra.shieldfin.ui.player

import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Size as CoilSize
import coil3.toBitmap
import dev.gabeparra.shieldfin.data.Images
import dev.gabeparra.shieldfin.data.audioLabel
import dev.gabeparra.shieldfin.data.endsAtText
import dev.gabeparra.shieldfin.data.episodeCode
import dev.gabeparra.shieldfin.data.formatClock
import dev.gabeparra.shieldfin.data.rangeLabel
import dev.gabeparra.shieldfin.playback.PlaybackReporter
import dev.gabeparra.shieldfin.playback.TrackMapper
import dev.gabeparra.shieldfin.playback.Trickplay
import dev.gabeparra.shieldfin.ui.components.ActionButton
import dev.gabeparra.shieldfin.ui.components.Artwork
import dev.gabeparra.shieldfin.ui.components.RoundIconButton
import dev.gabeparra.shieldfin.ui.components.Spinner
import dev.gabeparra.shieldfin.ui.components.TitleOrLogo
import dev.gabeparra.shieldfin.ui.components.tryRequestFocus
import dev.gabeparra.shieldfin.ui.theme.Palette
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val Edge = 48.dp

/** Before the first frame: the item's backdrop and logo with a spinner, instead of a black screen. */
@Composable
fun LoadingCover(ui: PlayerUi) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        ui.item?.let { item ->
            Images.backdrop(item)?.let { Artwork(it, Modifier.fillMaxSize(), crop = false) }
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.92f), Color.Black.copy(alpha = 0.55f)))))
            Column(Modifier.align(Alignment.CenterStart).padding(start = Edge * 1.5f).width(460.dp)) {
                TitleOrLogo(item, logoHeight = 90.dp)
                Spinner(Modifier.padding(top = 28.dp), size = 36.dp)
            }
        } ?: Spinner(Modifier.align(Alignment.Center))
    }
}

@Composable
fun ControlsOverlay(
    ui: PlayerUi,
    scrubTarget: Long?,
    focus: FocusRequester,
    onInteraction: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onScrub: (forward: Boolean, repeat: Int) -> Unit,
    onSkip: () -> Unit,
    onNext: () -> Unit,
    onPanel: (Panel) -> Unit,
    panelButtons: Map<Panel, FocusRequester>,
    panelOpen: Boolean = false,
) {
    val item = ui.item
    Box(Modifier.fillMaxSize().focusProperties { onEnter = { if (panelOpen) cancelFocusChange() }; canFocus = !panelOpen }.focusGroup()) {
        Box(Modifier.fillMaxWidth().height(170.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.85f), Color.Transparent))))
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(280.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f)))),
        )
        Column(Modifier.padding(start = Edge, top = 28.dp, end = 300.dp)) {
            val title = if (item?.type == BaseItemKind.EPISODE) item.seriesName ?: item.name else item?.name
            Text(title.orEmpty(), style = MaterialTheme.typography.headlineMedium, color = Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item?.type == BaseItemKind.EPISODE) {
                Text(listOfNotNull(item.episodeCode, item.name).joinToString(" · "), style = MaterialTheme.typography.titleMedium, color = Palette.TextMuted)
            }
        }
        Column(Modifier.align(Alignment.TopEnd).padding(end = Edge, top = 28.dp), horizontalAlignment = Alignment.End) {
            Text(LocalTime.now().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)), style = MaterialTheme.typography.headlineSmall, color = Palette.Text)
            if (ui.durationMs > 0) {
                Text(endsAtText(ui.durationMs - ui.positionMs), style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted)
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = Edge, vertical = 26.dp)) {
            SeekBar(ui, scrubTarget, focusable = true, onScrub = onScrub, onCommit = { scrubTarget?.let(onSeek) }, onInteraction = onInteraction)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text(formatClock(scrubTarget ?: ui.positionMs), style = MaterialTheme.typography.titleSmall, color = Palette.Text)
                Spacer(Modifier.weight(1f))
                Text("-" + formatClock(ui.durationMs - (scrubTarget ?: ui.positionMs)), style = MaterialTheme.typography.titleSmall, color = Palette.TextMuted)
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ui.skip?.let { ActionButton(it.label, onClick = onSkip, icon = Icons.Filled.SkipNext) }
                RoundIconButton(
                    if (ui.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (ui.playing) "Pause" else "Play",
                    onTogglePlay,
                    modifier = Modifier.focusRequester(focus),
                )
                RoundIconButton(Icons.Filled.Replay10, "Back 10 seconds", { onSeek(ui.positionMs - 10_000) })
                RoundIconButton(Icons.Filled.Forward30, "Forward 30 seconds", { onSeek(ui.positionMs + 30_000) })
                if (ui.nextUp != null) ActionButton("Next episode", onClick = onNext, icon = Icons.Filled.SkipNext)
                Spacer(Modifier.weight(1f))
                val stream = ui.stream
                val sub = stream?.subtitleStreams?.firstOrNull { it.index == ui.subtitleIndex }
                ActionButton(
                    sub?.language?.uppercase() ?: if (sub != null) "On" else "Off",
                    onClick = { onPanel(Panel.Subtitles) },
                    icon = Icons.Filled.Subtitles,
                    modifier = Modifier.focusRequester(panelButtons.getValue(Panel.Subtitles)),
                )
                val audio = stream?.audioStreams?.firstOrNull { it.index == ui.audioIndex }
                ActionButton(
                    audio?.let(::audioLabel) ?: "Audio",
                    onClick = { onPanel(Panel.Audio) },
                    icon = Icons.Filled.Audiotrack,
                    modifier = Modifier.focusRequester(panelButtons.getValue(Panel.Audio)),
                )
                RoundIconButton(
                    Icons.Filled.Tune,
                    "Speed, sync and subtitle size",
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

/**
 * Progress, buffered range and, while scrubbing, the target position with a
 * trickplay thumbnail above it. Left/right scrub when focused.
 */
@Composable
fun SeekBar(
    ui: PlayerUi,
    scrubTarget: Long?,
    focusable: Boolean,
    onScrub: (forward: Boolean, repeat: Int) -> Unit = { _, _ -> },
    onCommit: () -> Unit = {},
    onInteraction: () -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val duration = ui.durationMs.coerceAtLeast(1)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val barWidth = maxWidth
        if (scrubTarget != null && ui.trickplay != null) {
            val fraction = (scrubTarget.toFloat() / duration).coerceIn(0f, 1f)
            val thumbWidth = 240.dp
            val x = (barWidth * fraction - thumbWidth / 2).coerceIn(0.dp, barWidth - thumbWidth)
            TrickplayThumb(ui.trickplay, scrubTarget, Modifier.offset(x = x, y = (-150).dp).width(thumbWidth))
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(if (focused) 10.dp else 6.dp)
                .then(
                    if (focusable) {
                        Modifier
                            .onPreviewKeyEvent { e ->
                                onInteraction()
                                when (e.key) {
                                    Key.DirectionLeft, Key.DirectionRight -> {
                                        if (e.type == KeyEventType.KeyDown) onScrub(e.key == Key.DirectionRight, e.nativeKeyEvent.repeatCount)
                                        true
                                    }
                                    Key.DirectionCenter, Key.Enter -> {
                                        if (e.type == KeyEventType.KeyUp) onCommit()
                                        scrubTarget != null
                                    }
                                    else -> false
                                }
                            }
                            .focusable(interactionSource = interaction)
                    } else {
                        Modifier
                    },
                ),
        ) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(Color.White.copy(alpha = 0.22f), cornerRadius = r)
            drawRoundRect(Color.White.copy(alpha = 0.35f), size = Size(size.width * (ui.bufferedMs.toFloat() / duration).coerceIn(0f, 1f), size.height), cornerRadius = r)
            drawRoundRect(
                brush = Brush.horizontalGradient(listOf(Palette.Violet, Palette.Cyan)),
                size = Size(size.width * (ui.positionMs.toFloat() / duration).coerceIn(0f, 1f), size.height),
                cornerRadius = r,
            )
            val markerAt = scrubTarget ?: if (focused) ui.positionMs else null
            if (markerAt != null) {
                val cx = size.width * (markerAt.toFloat() / duration).coerceIn(0f, 1f)
                drawCircle(Color.White, radius = size.height * 1.3f, center = Offset(cx, size.height / 2))
            }
        }
    }
}

/** One thumbnail cut out of the server's trickplay tile sheet. */
@Composable
fun TrickplayThumb(trickplay: Trickplay, positionMs: Long, modifier: Modifier = Modifier) {
    val frame = trickplay.frameAt(positionMs) ?: return
    val context = LocalContext.current
    val sheets = remember(trickplay) { mutableStateMapOf<String, ImageBitmap>() }
    LaunchedEffect(frame.url) {
        if (frame.url in sheets) return@LaunchedEffect
        val request = ImageRequest.Builder(context).data(frame.url).size(CoilSize.ORIGINAL).build()
        val result = context.imageLoader.execute(request)
        (result as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()?.let { sheets[frame.url] = it }
    }
    val sheet = sheets[frame.url]
    Box(
        modifier
            .aspectRatio(frame.width.toFloat() / frame.height.coerceAtLeast(1))
            .clip(RoundedCornerShape(6.dp))
            .background(Palette.Surface)
            .border(2.dp, Color.White, RoundedCornerShape(6.dp)),
    ) {
        if (sheet != null) {
            Canvas(Modifier.fillMaxSize()) {
                drawImage(
                    sheet,
                    srcOffset = IntOffset(frame.x, frame.y),
                    srcSize = IntSize(frame.width, frame.height),
                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                )
            }
        }
        Text(
            formatClock(positionMs),
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

/** Scrubbing with the controls hidden: just the bar, the target time and the thumbnail. */
@Composable
fun ScrubOverlay(ui: PlayerUi, target: Long) {
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                .padding(horizontal = Edge, vertical = 32.dp),
        ) {
            if (ui.trickplay == null) {
                Text(formatClock(target), style = MaterialTheme.typography.headlineSmall, color = Palette.Text, modifier = Modifier.padding(bottom = 10.dp))
            }
            SeekBar(ui, target, focusable = false)
        }
    }
}

/** Skip-segment pill and the Up Next card, answered with OK while the controls are hidden. */
@Composable
fun PromptOverlay(ui: PlayerUi) {
    Box(Modifier.fillMaxSize().padding(end = Edge, bottom = 40.dp)) {
        val next = ui.nextUp
        when {
            ui.nextCountdown != null && next != null -> Row(
                Modifier.align(Alignment.BottomEnd).width(460.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Palette.Surface.copy(alpha = 0.94f))
                    .border(1.dp, Palette.SurfaceHighest, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(Modifier.width(170.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp))) {
                    Artwork(Images.landscape(next), Modifier.fillMaxSize())
                }
                Column(Modifier.weight(1f)) {
                    Text("Up next in ${ui.nextCountdown}s", style = MaterialTheme.typography.labelLarge, color = Palette.Cyan)
                    Text(listOfNotNull(next.episodeCode, next.name).joinToString(" · "), style = MaterialTheme.typography.titleMedium, color = Palette.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("OK to play now · Back to keep watching", style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint, modifier = Modifier.padding(top = 6.dp))
                }
            }
            ui.skip != null -> Row(
                Modifier.align(Alignment.BottomEnd)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(ui.skip.label, style = MaterialTheme.typography.titleMedium, color = Color.Black)
                Icon(Icons.Filled.SkipNext, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
                Text("OK", style = MaterialTheme.typography.labelMedium, color = Color.Black.copy(alpha = 0.55f))
            }
        }
    }
}

@Composable
fun Toast(text: String) {
    Box(Modifier.fillMaxSize().padding(top = 32.dp), contentAlignment = Alignment.TopCenter) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = Palette.Text,
            modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(Palette.Surface.copy(alpha = 0.92f)).padding(horizontal = 18.dp, vertical = 8.dp),
        )
    }
}

/** Audio and subtitle choices, or playback diagnostics, in a panel on the right. */
@OptIn(UnstableApi::class)
@Composable
fun SidePanel(panel: Panel, ui: PlayerUi, onAudio: (Int) -> Unit, onSubtitle: (Int) -> Unit, player: ExoPlayer?) {
    val first = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
        Column(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(400.dp)
                .background(Palette.Surface.copy(alpha = 0.97f))
                // D-pad stays inside the panel until it's closed.
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup()
                .padding(horizontal = 20.dp, vertical = 28.dp),
        ) {
            Text(
                when (panel) {
                    Panel.Audio -> "Audio"
                    Panel.Subtitles -> "Subtitles"
                    Panel.Info -> "Playback info"
                    Panel.Channels -> "Channels"
                    Panel.Playback -> "Playback"
                },
                style = MaterialTheme.typography.headlineSmall,
                color = Palette.Text,
                modifier = Modifier.padding(bottom = 14.dp),
            )
            val stream = ui.stream
            when (panel) {
                Panel.Audio -> Options(
                    options = stream?.audioStreams.orEmpty().map { it.index to (audioLabel(it) to TrackMapper.label(it)) },
                    selected = ui.audioIndex,
                    first = first,
                    onPick = onAudio,
                )
                Panel.Subtitles -> Options(
                    options = listOf(-1 to ("Off" to null)) + stream?.subtitleStreams.orEmpty().map {
                        it.index to (TrackMapper.label(it) to null)
                    },
                    selected = ui.subtitleIndex ?: -1,
                    first = first,
                    onPick = onSubtitle,
                )
                Panel.Info -> InfoRows(ui, player, first)
                Panel.Channels, Panel.Playback -> Unit
            }
        }
    }
    LaunchedEffect(panel) {
        repeat(6) {
            if (first.tryRequestFocus()) return@LaunchedEffect
            kotlinx.coroutines.delay(16)
        }
    }
}

@Composable
private fun Options(options: List<Pair<Int, Pair<String, String?>>>, selected: Int?, first: FocusRequester, onPick: (Int) -> Unit) {
    // A plain column: every row exists on the first frame, so focus can land on the selected one.
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (index, labels) ->
            val isSelected = index == selected
            ListItem(
                selected = isSelected,
                onClick = { onPick(index) },
                headlineContent = { Text(labels.first, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = labels.second?.takeIf { it.isNotBlank() && it != labels.first }?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                trailingContent = if (isSelected) ({ Icon(Icons.Filled.Check, contentDescription = "Selected", modifier = Modifier.size(20.dp)) }) else null,
                colors = ListItemDefaults.colors(containerColor = Color.Transparent, selectedContainerColor = Palette.SurfaceHigh),
                modifier = if (isSelected || (selected == null && index == options.first().first)) Modifier.focusRequester(first) else Modifier,
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun InfoRows(ui: PlayerUi, player: ExoPlayer?, first: FocusRequester) {
    val stream = ui.stream ?: return
    val video = stream.videoStream
    val audio = stream.audioStreams.firstOrNull { it.index == ui.audioIndex }
    val counters = player?.videoDecoderCounters
    val rows = buildList {
        add("Method" to PlaybackReporter.methodLabel(stream.playMethod))
        if (stream.transcodeReasons.isNotEmpty()) add("Why" to stream.transcodeReasons.joinToString { it.replace(Regex("([a-z])([A-Z])"), "$1 $2") })
        add("Container" to (stream.source.container ?: "?"))
        stream.source.bitrate?.let { add("Bitrate" to "%.1f Mbps".format(it / 1_000_000.0)) }
        video?.let { v ->
            add("Video" to listOfNotNull(v.codec?.uppercase(), v.profile, v.width?.let { "${it}x${v.height}" }, rangeLabel(v.videoRangeType)).joinToString(" · "))
            (v.realFrameRate ?: v.averageFrameRate)?.let { add("Frame rate" to "%.3f fps".format(it)) }
        }
        player?.videoFormat?.let { add("Decoding" to (it.sampleMimeType ?: "?") + (it.codecs?.let { c -> " ($c)" } ?: "")) }
        audio?.let { add("Audio" to audioLabel(it)) }
        player?.audioFormat?.let { add("Audio out" to (it.sampleMimeType ?: "?") + " · ${it.channelCount}ch") }
        counters?.let { add("Dropped frames" to "${it.droppedBufferCount}") }
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        rows.forEachIndexed { i, row ->
            ListItem(
                selected = false,
                onClick = {},
                headlineContent = { Text(row.second, maxLines = 2) },
                overlineContent = { Text(row.first) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
            )
        }
    }
}

@Composable
fun ErrorOverlay(message: String, onRetry: () -> Unit, onBack: () -> Unit) {
    val focus = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.85f)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(52.dp).clip(CircleShape).background(Palette.Danger.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                Text("!", style = MaterialTheme.typography.headlineMedium, color = Palette.Danger)
            }
            Text("Can't play this", style = MaterialTheme.typography.headlineSmall, color = Palette.Text, modifier = Modifier.padding(top = 14.dp))
            Text(message, style = MaterialTheme.typography.bodyLarge, color = Palette.TextMuted, modifier = Modifier.padding(top = 6.dp).width(520.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionButton("Try again", onClick = onRetry, modifier = Modifier.focusRequester(focus))
                ActionButton("Back", onClick = onBack)
            }
        }
    }
    LaunchedEffect(Unit) { focus.tryRequestFocus() }
}
