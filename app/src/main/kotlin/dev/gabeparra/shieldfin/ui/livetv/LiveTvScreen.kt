package dev.gabeparra.shieldfin.ui.livetv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.GuideProgram
import dev.gabeparra.shieldfin.data.ImageRef
import dev.gabeparra.shieldfin.data.LiveTvRepository
import dev.gabeparra.shieldfin.data.channelNumberText
import dev.gabeparra.shieldfin.data.toGuideProgram
import dev.gabeparra.shieldfin.ui.Loadable
import dev.gabeparra.shieldfin.ui.components.Artwork
import dev.gabeparra.shieldfin.ui.components.LoadingState
import dev.gabeparra.shieldfin.ui.components.MessageState
import dev.gabeparra.shieldfin.ui.components.PivotSpec
import dev.gabeparra.shieldfin.ui.components.tryRequestFocus
import dev.gabeparra.shieldfin.ui.nav.LocalNavigator
import dev.gabeparra.shieldfin.ui.nav.PlayerKey
import dev.gabeparra.shieldfin.ui.shell.RailWidth
import dev.gabeparra.shieldfin.ui.theme.Palette
import dev.gabeparra.shieldfin.ui.userMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.ImageType
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.UUID

enum class GuideFilter(val label: String) { All("All channels"), WithGuide("With guide"), Favorites("Favorites") }

data class Guide(val channels: List<BaseItemDto>, val programs: Map<UUID, List<GuideProgram>>)

/** How much of the timeline is on screen, and how far ahead the guide is fetched. */
private val VISIBLE: Duration = Duration.ofHours(2)
private val FETCHED: Duration = Duration.ofHours(12)
private val SLOT: Duration = Duration.ofMinutes(30)

class LiveTvViewModel(private val repo: LiveTvRepository) : ViewModel() {
    val guide = MutableStateFlow<Loadable<Guide>>(Loadable.Loading)
    val now = MutableStateFlow(Instant.now())
    val filter = MutableStateFlow(GuideFilter.All)

    /** The guide's time cursor: which programme is highlighted in the focused row. */
    val cursor = MutableStateFlow(Instant.now())
    /** Left edge of the visible timeline, always on a half hour. */
    val viewStart = MutableStateFlow(floorToSlot(Instant.now()))
    var focusedChannel: UUID? = null
    private var fetchedAt = Instant.EPOCH

    init {
        refresh()
        viewModelScope.launch {
            while (true) {
                delay(30_000)
                val t = Instant.now()
                now.value = t
                if (cursor.value.isBefore(t)) cursor.value = t
                if (viewStart.value.isBefore(floorToSlot(t))) viewStart.value = floorToSlot(t)
                if (Duration.between(fetchedAt, t) > Duration.ofMinutes(10)) refresh()
            }
        }
    }

    fun refresh(force: Boolean = false) {
        viewModelScope.launch {
            runCatching {
                val from = floorToSlot(Instant.now())
                val channels = repo.channels(force)
                val programs = runCatching { repo.guide(from, from + FETCHED) }.getOrDefault(emptyMap())
                fetchedAt = Instant.now()
                Guide(channels, withCurrentPrograms(channels, programs))
            }.onSuccess { guide.value = Loadable.Ready(it) }
                .onFailure { if (guide.value !is Loadable.Ready) guide.value = Loadable.Failed(it) }
        }
    }

    /** Channels can report what's on even when the guide query has nothing for them. */
    private fun withCurrentPrograms(channels: List<BaseItemDto>, programs: Map<UUID, List<GuideProgram>>) =
        programs.toMutableMap().apply {
            channels.forEach { ch ->
                if (this[ch.id].isNullOrEmpty()) ch.currentProgram?.toGuideProgram()?.let { this[ch.id] = listOf(it) }
            }
        }

    fun visible(g: Guide, f: GuideFilter): List<BaseItemDto> = when (f) {
        GuideFilter.All -> g.channels
        GuideFilter.WithGuide -> g.channels.filter { !g.programs[it.id].isNullOrEmpty() }
        GuideFilter.Favorites -> g.channels.filter { it.userData?.isFavorite == true }
    }

    /** Right: on to the next programme in this row (or the next half hour when there's no guide). */
    fun cursorForward(programs: List<GuideProgram>) {
        val at = cursor.value
        val current = programs.firstOrNull { it.isOn(at) }
        val next = current?.end ?: programs.firstOrNull { it.start.isAfter(at) }?.start ?: (floorToSlot(at) + SLOT)
        val limit = floorToSlot(now.value) + FETCHED - SLOT
        cursor.value = minOf(next, limit)
        while (cursor.value >= viewStart.value + VISIBLE - Duration.ofMinutes(15)) viewStart.value = viewStart.value + SLOT
    }

    /** Left: back one programme; false when already at "now" (focus goes on to the rail). */
    fun cursorBack(programs: List<GuideProgram>): Boolean {
        val at = cursor.value
        val t = now.value
        if (!at.isAfter(t)) return false
        val current = programs.firstOrNull { it.isOn(at) }
        val prev = when {
            current != null && current.start.isAfter(t) -> programs.lastOrNull { it.end <= current.start }?.start ?: current.start.minusMillis(1)
            current != null -> t
            else -> programs.lastOrNull { it.end <= at }?.start ?: (floorToSlot(at.minusMillis(1)))
        }
        cursor.value = maxOf(prev, t)
        while (cursor.value.isBefore(viewStart.value) && viewStart.value.isAfter(floorToSlot(t))) viewStart.value = viewStart.value - SLOT
        if (cursor.value == t) viewStart.value = floorToSlot(t)
        return true
    }

    fun toggleFavorite(channel: BaseItemDto) {
        viewModelScope.launch {
            val fav = channel.userData?.isFavorite != true
            runCatching { repo.setFavorite(channel, fav) }.onSuccess { refresh(force = true) }
        }
    }

    companion object {
        fun floorToSlot(t: Instant): Instant {
            val m = t.truncatedTo(ChronoUnit.MINUTES)
            val minute = m.atZone(ZoneId.systemDefault()).minute
            return m.minus(Duration.ofMinutes((minute % 30).toLong()))
        }
    }
}

private val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
fun Instant.clock(): String = atZone(ZoneId.systemDefault()).format(timeFormat)

private val ChannelColumn = 210.dp
private val RowHeight = 54.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiveTvScreen() {
    val container = LocalContext.current.appContainer
    val vm = viewModel { LiveTvViewModel(container.liveTv) }
    val state by vm.guide.collectAsState()
    when (val s = state) {
        Loadable.Loading -> LoadingState()
        is Loadable.Failed -> MessageState("Couldn't load Live TV", s.error.userMessage(), "Try again" to { vm.refresh(force = true) })
        is Loadable.Ready -> if (s.value.channels.isEmpty()) {
            MessageState("No channels", "Add a tuner or an M3U playlist under Live TV in Jellyfin's dashboard.")
        } else {
            GuideContent(s.value, vm)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GuideContent(guide: Guide, vm: LiveTvViewModel) {
    val navigator = LocalNavigator.current
    val now by vm.now.collectAsState()
    val cursor by vm.cursor.collectAsState()
    val viewStart by vm.viewStart.collectAsState()
    val filter by vm.filter.collectAsState()
    val channels = remember(guide, filter) { vm.visible(guide, filter) }
    var focused by remember { mutableStateOf(channels.firstOrNull { it.id == vm.focusedChannel } ?: channels.firstOrNull()) }
    val restore = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val pivot = remember(density) { PivotSpec(with(density) { (RowHeight * 2).toPx() }) }

    val focusedPrograms = focused?.let { guide.programs[it.id] }.orEmpty()
    val highlighted = focusedPrograms.firstOrNull { it.isOn(cursor) }

    Column(Modifier.fillMaxSize().padding(start = RailWidth + 24.dp, end = 32.dp, top = 24.dp)) {
        InfoPanel(focused, highlighted, now)
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GuideFilter.entries.forEach { f ->
                val count = vm.visible(guide, f).size
                if (f == GuideFilter.All || count > 0) {
                    FilterChip("${f.label} · $count", selected = f == filter) { vm.filter.value = f }
                }
            }
            Spacer(Modifier.weight(1f))
            Text(now.clock(), style = MaterialTheme.typography.titleMedium, color = Palette.TextMuted)
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val timelineWidth = maxWidth - ChannelColumn
            val dpPerMinute = timelineWidth / VISIBLE.toMinutes().toFloat()
            Column {
                TimeRuler(viewStart, now, timelineWidth, dpPerMinute)
                CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(bottom = 200.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        itemsIndexed(channels, key = { _, ch -> ch.id }) { _, channel ->
                            val programs = guide.programs[channel.id].orEmpty()
                            ChannelRow(
                                channel = channel,
                                programs = programs,
                                isFocusedRow = focused?.id == channel.id,
                                cursor = cursor,
                                now = now,
                                viewStart = viewStart,
                                timelineWidth = timelineWidth,
                                dpPerMinute = dpPerMinute,
                                modifier = Modifier
                                    .then(if (channel.id == vm.focusedChannel) Modifier.focusRequester(restore) else Modifier)
                                    .onFocusChanged {
                                        if (it.isFocused) {
                                            focused = channel
                                            vm.focusedChannel = channel.id
                                        }
                                    }
                                    .onPreviewKeyEvent { e ->
                                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                        when (e.key) {
                                            Key.DirectionRight -> { vm.cursorForward(programs); true }
                                            Key.DirectionLeft -> vm.cursorBack(programs)
                                            else -> false
                                        }
                                    },
                                onClick = { navigator.push(PlayerKey(channel.id.toString())) },
                                onLongClick = { vm.toggleFavorite(channel) },
                            )
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val index = channels.indexOfFirst { it.id == vm.focusedChannel }
        if (index > 0) listState.scrollToItem(index)
        repeat(5) {
            if (restore.tryRequestFocus()) return@LaunchedEffect
            delay(32)
        }
    }
}

@Composable
private fun InfoPanel(channel: BaseItemDto?, program: GuideProgram?, now: Instant) {
    Row(Modifier.fillMaxWidth().height(132.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(
                listOfNotNull(channel?.channelNumberText, channel?.name).joinToString("  "),
                style = MaterialTheme.typography.labelLarge,
                color = Palette.TextMuted,
            )
            Text(
                program?.title ?: if (channel != null) "No guide information" else "",
                style = MaterialTheme.typography.headlineSmall,
                color = Palette.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (program != null) {
                val timing = when {
                    program.isOn(now) -> "${program.start.clock()} – ${program.end.clock()} · ${Duration.between(now, program.end).toMinutes() + 1} min left"
                    else -> "${program.start.clock()} – ${program.end.clock()} · starts in ${formatIn(Duration.between(now, program.start))}"
                }
                Text(
                    listOfNotNull(timing, program.category, program.subtitle).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                program.overview?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Text.copy(alpha = 0.85f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            } else if (channel != null) {
                Text("Press OK to watch.", style = MaterialTheme.typography.bodyMedium, color = Palette.TextMuted)
            }
        }
    }
}

private fun formatIn(d: Duration): String {
    val m = d.toMinutes().coerceAtLeast(1)
    return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}

@Composable
private fun FilterChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Palette.SurfaceHighest else Color.Transparent,
            contentColor = if (selected) Palette.Text else Palette.TextMuted,
            focusedContainerColor = Palette.Focus,
            focusedContentColor = Color.Black,
        ),
        border = ClickableSurfaceDefaults.border(),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
    }
}

@Composable
private fun TimeRuler(viewStart: Instant, now: Instant, width: Dp, dpPerMinute: Dp) {
    Row(Modifier.fillMaxWidth().height(26.dp)) {
        Spacer(Modifier.width(ChannelColumn))
        Box(Modifier.width(width).fillMaxHeight().clip(RoundedCornerShape(0.dp))) {
            for (i in 0 until (VISIBLE.toMinutes() / 30).toInt()) {
                val t = viewStart + SLOT.multipliedBy(i.toLong())
                Text(
                    t.clock(),
                    style = MaterialTheme.typography.labelMedium,
                    color = Palette.TextMuted,
                    modifier = Modifier.offset(x = dpPerMinute * (30f * i) + 6.dp),
                )
            }
            val nowOffset = Duration.between(viewStart, now).toMinutes()
            if (nowOffset in 0..VISIBLE.toMinutes()) {
                Box(Modifier.offset(x = dpPerMinute * nowOffset.toFloat()).width(2.dp).fillMaxHeight().background(Palette.Cyan))
            }
        }
    }
}

@Composable
private fun ChannelRow(
    channel: BaseItemDto,
    programs: List<GuideProgram>,
    isFocusedRow: Boolean,
    cursor: Instant,
    now: Instant,
    viewStart: Instant,
    timelineWidth: Dp,
    dpPerMinute: Dp,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.fillMaxWidth().height(RowHeight),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = Palette.SurfaceHigh,
            contentColor = Palette.Text,
            focusedContentColor = Palette.Text,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            ChannelCell(channel, isFocusedRow)
            Box(Modifier.width(timelineWidth).fillMaxHeight().padding(vertical = 4.dp).clip(RoundedCornerShape(6.dp))) {
                val viewEnd = viewStart + VISIBLE
                val shown = programs.filter { it.end.isAfter(viewStart) && it.start.isBefore(viewEnd) }
                if (shown.isEmpty()) {
                    ProgramCell("No guide information", null, highlighted = isFocusedRow, airing = true, x = 0.dp, width = timelineWidth)
                } else {
                    shown.forEach { p ->
                        val from = maxOf(p.start, viewStart)
                        val to = minOf(p.end, viewEnd)
                        val x = dpPerMinute * Duration.between(viewStart, from).toMinutes().toFloat()
                        val w = dpPerMinute * Duration.between(from, to).toMinutes().toFloat()
                        ProgramCell(
                            title = p.title,
                            time = if (p.start.isBefore(viewStart)) null else p.start.clock(),
                            highlighted = isFocusedRow && p.isOn(cursor),
                            airing = p.isOn(now),
                            x = x,
                            width = w,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelCell(channel: BaseItemDto, focusedRow: Boolean) {
    Row(Modifier.width(ChannelColumn).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            channel.channelNumberText.orEmpty(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (focusedRow) Palette.Text else Palette.TextMuted,
            modifier = Modifier.width(34.dp),
        )
        val logo = channel.imageTags?.get(ImageType.PRIMARY)?.let { ImageRef(channel.id, ImageType.PRIMARY, it, null) }
        Box(Modifier.size(width = 52.dp, height = 32.dp)) {
            Artwork(logo, Modifier.fillMaxSize(), crop = false, contentScale = ContentScale.Fit, showPlaceholder = false)
        }
        Text(
            channel.name.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = if (focusedRow) Palette.Text else Palette.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp).weight(1f),
        )
        if (channel.userData?.isFavorite == true) {
            Icon(Icons.Filled.Star, contentDescription = "Favorite", tint = Palette.Warning, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun ProgramCell(title: String, time: String?, highlighted: Boolean, airing: Boolean, x: Dp, width: Dp) {
    val bg = when {
        highlighted -> Palette.Focus
        airing -> Palette.SurfaceHighest
        else -> Palette.Surface
    }
    val fg = if (highlighted) Color.Black else Palette.Text
    Box(
        Modifier
            .offset(x = x)
            .width((width - 2.dp).coerceAtLeast(1.dp))
            .fillMaxHeight()
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .then(if (airing && !highlighted) Modifier.border(1.dp, Palette.Cyan.copy(alpha = 0.35f), RoundedCornerShape(6.dp)) else Modifier)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Column {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            time?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.7f), maxLines = 1) }
        }
    }
}
