package dev.gabeparra.shieldfin.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.MediaRepository
import dev.gabeparra.shieldfin.ui.Loadable
import dev.gabeparra.shieldfin.ui.components.Backdrop
import dev.gabeparra.shieldfin.ui.components.ComfortZoneSpec
import dev.gabeparra.shieldfin.ui.components.HeroInfo
import dev.gabeparra.shieldfin.ui.components.LandscapeCard
import dev.gabeparra.shieldfin.ui.components.LoadingState
import dev.gabeparra.shieldfin.ui.components.MessageState
import dev.gabeparra.shieldfin.ui.components.PivotSpec
import dev.gabeparra.shieldfin.ui.components.PosterCard
import dev.gabeparra.shieldfin.ui.components.RowHeading
import dev.gabeparra.shieldfin.ui.components.RowTitle
import dev.gabeparra.shieldfin.ui.components.tryRequestFocus
import dev.gabeparra.shieldfin.ui.nav.LocalNavigator
import dev.gabeparra.shieldfin.ui.shell.RailWidth
import dev.gabeparra.shieldfin.ui.userMessage
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.CollectionType
import dev.gabeparra.shieldfin.data.LiveTvRepository
import dev.gabeparra.shieldfin.data.TvHomeRows

enum class RowStyle { Poster, Landscape }

data class HomeRow(
    val key: String,
    val title: String,
    val style: RowStyle,
    val items: List<BaseItemDto>,
    /** Rows of things already in progress play on click; long-press opens details. */
    val playOnClick: Boolean = false,
)

class HomeViewModel(
    private val repo: MediaRepository,
    private val liveTv: LiveTvRepository,
    private val tvHome: TvHomeRows,
) : ViewModel() {
    val rows = MutableStateFlow<Loadable<List<HomeRow>>>(Loadable.Loading)

    /** Where focus was, to put it back after returning from a details page or the player. */
    var focusedRow = 0
    var focusedCol = 0

    /** Reloads in the background; what's on screen stays until the new rows arrive. */
    fun refresh() {
        viewModelScope.launch {
            runCatching { load() }
                .onSuccess { rows.value = Loadable.Ready(it) }
                .onFailure { if (rows.value !is Loadable.Ready) rows.value = Loadable.Failed(it) }
        }
    }

    private suspend fun load(): List<HomeRow> = coroutineScope {
        val resume = async { runCatching { repo.continueWatching() }.getOrDefault(emptyList()) }
        val next = async { runCatching { repo.nextUp() }.getOrDefault(emptyList()) }
        val all = repo.libraries()
        val libraries = all.filter { it.collectionType != CollectionType.BOXSETS && it.collectionType != CollectionType.LIVETV }
        val latest = libraries.map { lib -> async { lib to runCatching { repo.latest(lib) }.getOrDefault(emptyList()) } }
        val onNow = async {
            if (all.any { it.collectionType == CollectionType.LIVETV }) runCatching { liveTv.onNow() }.getOrDefault(emptyList()) else emptyList()
        }
        // The Android TV home screen shows the same Continue Watching and Next Up.
        tvHome.update(resume.await(), next.await())
        buildList {
            resume.await().takeIf { it.isNotEmpty() }?.let {
                add(HomeRow("resume", "Continue Watching", RowStyle.Landscape, it, playOnClick = true))
            }
            next.await().takeIf { it.isNotEmpty() }?.let {
                add(HomeRow("nextup", "Next Up", RowStyle.Landscape, it, playOnClick = true))
            }
            onNow.await().takeIf { it.isNotEmpty() }?.let {
                add(HomeRow("onnow", "On Now", RowStyle.Landscape, it, playOnClick = true))
            }
            latest.awaitAll().forEach { (lib, items) ->
                if (items.isNotEmpty()) add(HomeRow("latest:${lib.id}", "Recently Added in ${lib.name}", RowStyle.Poster, items))
            }
        }
    }
}

@Composable
fun HomeScreen() {
    val container = LocalContext.current.appContainer
    val vm = viewModel { HomeViewModel(container.repository, container.liveTv, container.tvHome) }
    val state by vm.rows.collectAsState()
    // Every visit refreshes, so Continue Watching reflects what was just watched.
    LaunchedEffect(Unit) { vm.refresh() }

    when (val s = state) {
        Loadable.Loading -> LoadingState()
        is Loadable.Failed -> MessageState("Couldn't load your home screen", s.error.userMessage(), "Try again" to vm::refresh)
        is Loadable.Ready -> if (s.value.isEmpty()) {
            MessageState("Nothing here yet", "Add some movies or shows to your Jellyfin libraries.")
        } else {
            HomeContent(s.value, vm)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeContent(rows: List<HomeRow>, vm: HomeViewModel) {
    val navigator = LocalNavigator.current
    val focused = remember { mutableStateOf<BaseItemDto?>(rows.firstOrNull()?.items?.firstOrNull()) }
    val restore = remember { FocusRequester() }
    val density = LocalDensity.current
    val rowSpec = remember(density) { ComfortZoneSpec(with(density) { (RailWidth + 28.dp).toPx() }) }
    val listSpec = remember(density) { PivotSpec(with(density) { RowHeading.toPx() }) }
    val listState = rememberLazyListState()

    Box(Modifier.fillMaxSize()) {
        HeroArea(focused)
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(232.dp))
            CompositionLocalProvider(LocalBringIntoViewSpec provides listSpec) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().focusRestorer(),
                    contentPadding = PaddingValues(bottom = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    itemsIndexed(rows, key = { _, row -> row.key }, contentType = { _, row -> row.style }) { rowIndex, row ->
                        Column {
                            RowTitle(row.title, Modifier.padding(start = RailWidth + 28.dp))
                            CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
                                LazyRow(
                                    modifier = Modifier.fillMaxWidth().focusRestorer(),
                                    contentPadding = PaddingValues(start = RailWidth + 28.dp, end = 48.dp),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    itemsIndexed(row.items, key = { _, item -> item.id }) { col, item ->
                                        val modifier = Modifier
                                            .then(if (rowIndex == vm.focusedRow && col == vm.focusedCol) Modifier.focusRequester(restore) else Modifier)
                                            .onKeyEvent {
                                                // The remote's play button plays the focused item from anywhere.
                                                if (it.type == KeyEventType.KeyUp && (it.key == Key.MediaPlayPause || it.key == Key.MediaPlay)) {
                                                    navigator.play(item); true
                                                } else {
                                                    false
                                                }
                                            }
                                        val onFocused = {
                                            vm.focusedRow = rowIndex
                                            vm.focusedCol = col
                                            focused.value = item
                                        }
                                        val onClick = { if (row.playOnClick) navigator.play(item) else navigator.open(item) }
                                        when (row.style) {
                                            RowStyle.Poster -> PosterCard(
                                                item,
                                                onClick = onClick,
                                                onLongClick = { navigator.open(item) },
                                                onFocused = onFocused,
                                                modifier = modifier,
                                            )
                                            RowStyle.Landscape -> LandscapeCard(
                                                item,
                                                onClick = onClick,
                                                onLongClick = { navigator.open(item) },
                                                onFocused = onFocused,
                                                modifier = modifier,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        // Scroll the remembered row into view, then focus the remembered card in it.
        if (vm.focusedRow >= rows.size) {
            vm.focusedRow = 0
            vm.focusedCol = 0
        }
        if (listState.firstVisibleItemIndex != vm.focusedRow) listState.scrollToItem(vm.focusedRow)
        repeat(5) {
            if (restore.tryRequestFocus()) return@LaunchedEffect
            delay(32)
        }
    }
}

/**
 * Backdrop and info for the focused item. Updates after focus settles for a
 * moment, so flicking along a row doesn't load a backdrop per card.
 */
@Composable
private fun HeroArea(focused: MutableState<BaseItemDto?>) {
    var shown by remember { mutableStateOf(focused.value) }
    val target = focused.value
    LaunchedEffect(target) {
        if (shown != null) delay(220)
        shown = target
    }
    Backdrop(shown)
    HeroInfo(
        shown,
        Modifier.padding(start = RailWidth + 28.dp, top = 32.dp, end = 380.dp).height(200.dp),
    )
}
