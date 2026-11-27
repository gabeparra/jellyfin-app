package dev.gabeparra.shieldfin.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.LibraryFilter
import dev.gabeparra.shieldfin.data.LibrarySort
import dev.gabeparra.shieldfin.data.MediaRepository
import dev.gabeparra.shieldfin.ui.components.ActionButton
import dev.gabeparra.shieldfin.ui.components.Backdrop
import dev.gabeparra.shieldfin.ui.components.LoadingState
import dev.gabeparra.shieldfin.ui.components.MessageState
import dev.gabeparra.shieldfin.ui.components.PosterCard
import dev.gabeparra.shieldfin.ui.components.tryRequestFocus
import dev.gabeparra.shieldfin.ui.nav.LocalNavigator
import dev.gabeparra.shieldfin.ui.shell.RailWidth
import dev.gabeparra.shieldfin.ui.theme.Palette
import dev.gabeparra.shieldfin.ui.userMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto

private const val PAGE = 100
private const val COLUMNS = 6

class LibraryViewModel(private val repo: MediaRepository, val library: BaseItemDto) : ViewModel() {
    val sort = MutableStateFlow(LibrarySort.Title)
    val filter = MutableStateFlow(LibraryFilter.All)
    val items = MutableStateFlow<List<BaseItemDto>>(emptyList())
    val total = MutableStateFlow<Int?>(null)
    val error = MutableStateFlow<Throwable?>(null)
    var focusedIndex = 0
    private var loading: Job? = null

    init {
        reload()
    }

    fun cycleSort() {
        sort.value = LibrarySort.entries[(sort.value.ordinal + 1) % LibrarySort.entries.size]
        reload()
    }

    fun cycleFilter() {
        filter.value = LibraryFilter.entries[(filter.value.ordinal + 1) % LibraryFilter.entries.size]
        reload()
    }

    fun reload() {
        loading?.cancel()
        items.value = emptyList()
        total.value = null
        error.value = null
        focusedIndex = 0
        loadMore()
    }

    /** Fetches the next page when the focused card gets within a few rows of the end. */
    fun onFocused(index: Int) {
        focusedIndex = index
        val count = items.value.size
        if (index >= count - COLUMNS * 4 && count < (total.value ?: Int.MAX_VALUE)) loadMore()
    }

    private fun loadMore() {
        if (loading?.isActive == true) return
        loading = viewModelScope.launch {
            runCatching { repo.libraryPage(library, sort.value, filter.value, items.value.size, PAGE) }
                .onSuccess { page ->
                    items.value = items.value + page.items
                    total.value = page.total
                }
                .onFailure { error.value = it }
        }
    }
}

@Composable
fun LibraryScreen(library: BaseItemDto) {
    val container = LocalContext.current.appContainer
    val vm = viewModel(key = "library:${library.id}") { LibraryViewModel(container.repository, library) }
    val items by vm.items.collectAsState()
    val total by vm.total.collectAsState()
    val error by vm.error.collectAsState()
    val sort by vm.sort.collectAsState()
    val filter by vm.filter.collectAsState()
    val navigator = LocalNavigator.current
    var focused by remember { mutableStateOf<BaseItemDto?>(null) }
    val restore = remember { FocusRequester() }
    val gridState = rememberLazyGridState()

    Box(Modifier.fillMaxSize()) {
        Backdrop(focused, dim = 0.45f)
        when {
            error != null && items.isEmpty() -> MessageState("Couldn't load ${library.name}", error!!.userMessage(), "Try again" to vm::reload)
            total == null -> LoadingState()
            items.isEmpty() -> MessageState(
                if (filter == LibraryFilter.All) "${library.name} is empty" else "Nothing matches \"${filter.label}\"",
                action = if (filter != LibraryFilter.All) "Show all" to vm::cycleFilter else null,
            )
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(COLUMNS),
                state = gridState,
                modifier = Modifier.fillMaxSize().focusRestorer(),
                contentPadding = PaddingValues(start = RailWidth + 28.dp, end = 48.dp, top = 28.dp, bottom = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(bottom = 4.dp),
                    ) {
                        Text(library.name.orEmpty(), style = MaterialTheme.typography.headlineLarge, color = Palette.Text)
                        Text(
                            "${total ?: 0} titles",
                            style = MaterialTheme.typography.titleMedium,
                            color = Palette.TextMuted,
                            modifier = Modifier.padding(end = 12.dp).weight(1f),
                        )
                        ActionButton("Sort: ${sort.label}", onClick = vm::cycleSort, icon = Icons.AutoMirrored.Filled.Sort)
                        ActionButton(filter.label, onClick = vm::cycleFilter, icon = Icons.Filled.FilterList)
                    }
                }
                itemsIndexed(items, key = { _, item -> item.id }, contentType = { _, _ -> "poster" }) { index, item ->
                    PosterCard(
                        item,
                        onClick = { navigator.open(item) },
                        onFocused = {
                            focused = item
                            vm.onFocused(index)
                        },
                        width = androidx.compose.ui.unit.Dp.Unspecified,
                        modifier = if (index == vm.focusedIndex) Modifier.focusRequester(restore) else Modifier,
                    )
                }
            }
        }
    }

    LaunchedEffect(items.isNotEmpty()) {
        if (items.isEmpty()) return@LaunchedEffect
        // +1: the header occupies the grid's first slot.
        if (vm.focusedIndex > 0) gridState.scrollToItem(vm.focusedIndex + 1)
        repeat(5) {
            if (restore.tryRequestFocus()) return@LaunchedEffect
            delay(32)
        }
    }
}
