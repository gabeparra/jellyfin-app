package dev.gabeparra.shieldfin.ui.details

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Tab
import androidx.tv.material3.TabRow
import androidx.tv.material3.TabRowDefaults
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.Images
import dev.gabeparra.shieldfin.data.endsAtText
import dev.gabeparra.shieldfin.data.formatClock
import dev.gabeparra.shieldfin.data.isPlayed
import dev.gabeparra.shieldfin.data.mediaBadges
import dev.gabeparra.shieldfin.data.metaLine
import dev.gabeparra.shieldfin.data.resumePositionMs
import dev.gabeparra.shieldfin.data.runtimeMs
import dev.gabeparra.shieldfin.ui.Loadable
import dev.gabeparra.shieldfin.ui.components.ActionButton
import dev.gabeparra.shieldfin.ui.components.Backdrop
import dev.gabeparra.shieldfin.ui.components.ComfortZoneSpec
import dev.gabeparra.shieldfin.ui.components.LandscapeCard
import dev.gabeparra.shieldfin.ui.components.LoadingState
import dev.gabeparra.shieldfin.ui.components.MessageState
import dev.gabeparra.shieldfin.ui.components.MetaLine
import dev.gabeparra.shieldfin.ui.components.PosterCard
import dev.gabeparra.shieldfin.ui.components.RoundIconButton
import dev.gabeparra.shieldfin.ui.components.RowHeading
import dev.gabeparra.shieldfin.ui.components.RowTitle
import dev.gabeparra.shieldfin.ui.components.TitleOrLogo
import dev.gabeparra.shieldfin.ui.components.tryRequestFocus
import dev.gabeparra.shieldfin.ui.nav.DetailsKey
import dev.gabeparra.shieldfin.ui.nav.LocalNavigator
import dev.gabeparra.shieldfin.ui.theme.Insets
import dev.gabeparra.shieldfin.ui.theme.Palette
import dev.gabeparra.shieldfin.ui.userMessage
import kotlinx.coroutines.delay
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.BaseItemPerson

private val Start = Insets.Horizontal + 16.dp

@Composable
fun DetailsScreen(key: DetailsKey) {
    val container = LocalContext.current.appContainer
    val vm = viewModel {
        DetailsViewModel(container.repository, DetailsViewModel.parse(key.itemId), key.seasonId?.let(DetailsViewModel::parse))
    }
    val state by vm.state.collectAsState()
    // Coming back from the player: reload so progress and watched state are current.
    LaunchedEffect(Unit) { if (state is Loadable.Ready) vm.load() }
    when (val s = state) {
        Loadable.Loading -> Box(Modifier.fillMaxSize().background(Palette.Background)) { LoadingState() }
        is Loadable.Failed -> MessageState("Couldn't load this title", s.error.userMessage(), "Try again" to vm::load)
        is Loadable.Ready -> DetailsContent(s.value, vm)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DetailsContent(s: DetailsState, vm: DetailsViewModel) {
    val navigator = LocalNavigator.current
    val item = s.item
    val playFocus = remember { FocusRequester() }
    val episodeFocus = remember { FocusRequester() }
    val density = LocalDensity.current
    val rowSpec = remember(density) { ComfortZoneSpec(with(density) { Start.toPx() }) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // While the header (play buttons) has focus the page sits at the top; rows below pin under their heading.
    var headerFocused by remember { mutableStateOf(true) }
    val listSpec = remember(density) {
        val heading = with(density) { RowHeading.toPx() }
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) =
                if (headerFocused) 0f else offset - heading
        }
    }
    val playTarget: BaseItemDto? = if (item.type == BaseItemKind.SERIES) s.nextUp ?: s.episodes.firstOrNull() else item

    Box(Modifier.fillMaxSize()) {
        Backdrop(item)
        CompositionLocalProvider(LocalBringIntoViewSpec provides listSpec) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().focusRestorer(),
                contentPadding = PaddingValues(bottom = 200.dp),
                verticalArrangement = Arrangement.spacedBy(26.dp),
            ) {
                item(key = "header") {
                    Header(
                        s = s,
                        playTarget = playTarget,
                        playFocus = playFocus,
                        onPlay = { fromStart -> playTarget?.let { vm.focusTarget = "play"; navigator.play(it, fromStart) } },
                        onPlayed = vm::togglePlayed,
                        onFavorite = vm::toggleFavorite,
                        onSeries = { item.seriesId?.let(navigator::openId) },
                        modifier = Modifier.onFocusChanged {
                            headerFocused = it.hasFocus
                            if (it.hasFocus) scope.launch { listState.animateScrollToItem(0) }
                        },
                    )
                }
                if (s.seasons.isNotEmpty()) {
                    item(key = "seasons") { SeasonTabs(s.seasons, s.selectedSeason, vm::selectSeason) }
                }
                if (s.episodes.isNotEmpty()) {
                    item(key = "episodes") {
                        CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
                            EpisodeRow(s, vm, episodeFocus) { ep, index ->
                                vm.focusTarget = "episode:$index"
                                if (item.type == BaseItemKind.EPISODE && ep.id == item.id) navigator.play(ep) else navigator.open(ep)
                            }
                        }
                    }
                }
                if (s.children.isNotEmpty()) {
                    item(key = "children") {
                        CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
                            PosterRow("In this collection", s.children) { navigator.open(it) }
                        }
                    }
                }
                val cast = item.people.orEmpty().filter { it.name != null }.take(24)
                if (cast.isNotEmpty()) {
                    item(key = "cast") {
                        CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
                            CastRow(cast) { navigator.openPerson(it.id.toString(), it.name.orEmpty()) }
                        }
                    }
                }
                if (s.similar.isNotEmpty()) {
                    item(key = "similar") {
                        CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
                            PosterRow("More like this", s.similar) { navigator.open(it) }
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val target = vm.focusTarget
        repeat(6) {
            val ok = if (target.startsWith("episode:")) episodeFocus.tryRequestFocus() || playFocus.tryRequestFocus()
            else playFocus.tryRequestFocus()
            if (ok) return@LaunchedEffect
            delay(32)
        }
    }
}

@Composable
private fun Header(
    s: DetailsState,
    playTarget: BaseItemDto?,
    playFocus: FocusRequester,
    onPlay: (fromStart: Boolean) -> Unit,
    onPlayed: () -> Unit,
    onFavorite: () -> Unit,
    onSeries: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val item = s.item
    Column(modifier.padding(start = Start, top = 64.dp, end = 300.dp).widthIn(max = 620.dp)) {
        TitleOrLogo(item, logoHeight = 96.dp)
        MetaLine(item.metaLine(), Modifier.padding(top = 14.dp))
        val badges = item.mediaBadges()
        if (badges.isNotEmpty()) {
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                badges.forEach { Badge(it) }
            }
        }
        val genres = item.genres.orEmpty().take(4)
        if (genres.isNotEmpty() && item.type != BaseItemKind.EPISODE) {
            Text(genres.joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium, color = Palette.TextFaint, modifier = Modifier.padding(top = 8.dp))
        }
        item.taglines?.firstOrNull()?.let {
            Text(it, style = MaterialTheme.typography.titleMedium, color = Palette.Text, modifier = Modifier.padding(top = 12.dp))
        }
        item.overview?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.TextMuted,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        Row(
            Modifier.padding(top = 22.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (playTarget != null) {
                val resumeMs = playTarget.resumePositionMs
                val label = when {
                    item.type == BaseItemKind.SERIES && resumeMs > 0 -> "Resume ${episodeShort(playTarget)}"
                    item.type == BaseItemKind.SERIES -> "Play ${episodeShort(playTarget)}"
                    resumeMs > 0 -> "Resume from ${formatClock(resumeMs)}"
                    else -> "Play"
                }
                ActionButton(label, onClick = { onPlay(false) }, icon = Icons.Filled.PlayArrow, modifier = Modifier.focusRequester(playFocus))
                if (resumeMs > 0) ActionButton("From start", onClick = { onPlay(true) }, icon = Icons.Filled.Replay)
            }
            if (item.type == BaseItemKind.EPISODE && item.seriesId != null) {
                ActionButton("Series", onClick = onSeries, icon = Icons.Filled.Tv)
            }
            RoundIconButton(Icons.Filled.Check, if (item.isPlayed) "Mark unwatched" else "Mark watched", onPlayed, active = item.isPlayed)
            val fav = item.userData?.isFavorite == true
            RoundIconButton(if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Favorite", onFavorite, active = fav)
        }
        val remaining = item.runtimeMs?.let { it - item.resumePositionMs }
        if (remaining != null && item.type != BaseItemKind.SERIES) {
            Text(endsAtText(remaining), style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

private fun episodeShort(ep: BaseItemDto): String =
    listOfNotNull(ep.parentIndexNumber?.let { "S$it" }, ep.indexNumber?.let { "E$it" }).joinToString(":").ifEmpty { ep.name.orEmpty() }

@Composable
private fun Badge(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = Palette.Text,
        modifier = Modifier
            .border(1.dp, Palette.TextFaint, RoundedCornerShape(4.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun SeasonTabs(seasons: List<BaseItemDto>, selected: Int, onSelect: (Int) -> Unit) {
    TabRow(
        selectedTabIndex = selected,
        modifier = Modifier.padding(start = Start).focusRestorer(),
        separator = { Box(Modifier.width(8.dp)) },
        indicator = { positions, focused ->
            positions.getOrNull(selected)?.let { TabRowDefaults.PillIndicator(currentTabPosition = it, doesTabRowHaveFocus = focused) }
        },
    ) {
        seasons.forEachIndexed { i, season ->
            Tab(selected = i == selected, onFocus = { onSelect(i) }, onClick = { onSelect(i) }) {
                Text(
                    season.name ?: "Season ${season.indexNumber}",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun EpisodeRow(s: DetailsState, vm: DetailsViewModel, focus: FocusRequester, onClick: (BaseItemDto, Int) -> Unit) {
    val target = vm.focusTarget.removePrefix("episode:").toIntOrNull()
    val current = if (s.item.type == BaseItemKind.EPISODE) s.episodes.indexOfFirst { it.id == s.item.id } else -1
    val start = target ?: current.takeIf { it >= 0 } ?: s.episodes.indexOfFirst { it.id == s.nextUp?.id }.coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
    Column {
        RowTitle(if (s.item.type == BaseItemKind.EPISODE) "Episodes in this season" else "Episodes", Modifier.padding(start = Start))
        LazyRow(
            state = state,
            modifier = Modifier.fillMaxWidth().focusRestorer(),
            contentPadding = PaddingValues(start = Start, end = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            itemsIndexed(s.episodes, key = { _, ep -> ep.id }) { index, ep ->
                LandscapeCard(
                    ep,
                    onClick = { onClick(ep, index) },
                    title = listOfNotNull(ep.indexNumber?.let { "$it." }, ep.name).joinToString(" "),
                    subtitle = ep.runtimeMs?.let { dev.gabeparra.shieldfin.data.formatDuration(it) },
                    modifier = if (index == start) Modifier.focusRequester(focus) else Modifier,
                )
            }
        }
    }
}

@Composable
private fun PosterRow(title: String, items: List<BaseItemDto>, onClick: (BaseItemDto) -> Unit) {
    Column {
        RowTitle(title, Modifier.padding(start = Start))
        LazyRow(
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(start = Start, end = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(items, key = { it.id }) { PosterCard(it, onClick = { onClick(it) }) }
        }
    }
}

@Composable
private fun CastRow(people: List<BaseItemPerson>, onClick: (BaseItemPerson) -> Unit) {
    val api = LocalContext.current.appContainer.sessions.current?.api
    Column {
        RowTitle("Cast & crew", Modifier.padding(start = Start))
        LazyRow(
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(start = Start, end = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            items(people, key = { "${it.id}-${it.role}-${it.type}" }) { person ->
                Column(Modifier.width(96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        onClick = { onClick(person) },
                        modifier = Modifier.size(80.dp),
                        shape = ClickableSurfaceDefaults.shape(CircleShape),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f),
                        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.5.dp, Palette.Focus), shape = CircleShape)),
                        colors = ClickableSurfaceDefaults.colors(containerColor = Palette.SurfaceHigh, focusedContainerColor = Palette.SurfaceHigh),
                    ) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(person.name.orEmpty().take(1), style = MaterialTheme.typography.headlineSmall, color = Palette.TextMuted)
                            val tag = person.primaryImageTag
                            if (api != null && tag != null) {
                                AsyncImage(
                                    model = Images.personUrl(api, person.id, tag, 200),
                                    contentDescription = null,
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                                )
                            }
                        }
                    }
                    Text(person.name.orEmpty(), style = MaterialTheme.typography.labelLarge, color = Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                    person.role?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.TextFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
