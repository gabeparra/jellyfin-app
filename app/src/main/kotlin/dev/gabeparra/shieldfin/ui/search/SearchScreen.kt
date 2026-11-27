package dev.gabeparra.shieldfin.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.MediaRepository
import dev.gabeparra.shieldfin.ui.components.PosterCard
import dev.gabeparra.shieldfin.ui.components.Spinner
import dev.gabeparra.shieldfin.ui.components.TvTextField
import dev.gabeparra.shieldfin.ui.components.tryRequestFocus
import dev.gabeparra.shieldfin.ui.nav.LocalNavigator
import dev.gabeparra.shieldfin.ui.shell.RailWidth
import dev.gabeparra.shieldfin.ui.theme.Palette
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind

class SearchViewModel(private val repo: MediaRepository) : ViewModel() {
    val query = MutableStateFlow("")
    val results = MutableStateFlow<List<BaseItemDto>>(emptyList())
    val searching = MutableStateFlow(false)

    init {
        @OptIn(FlowPreview::class)
        viewModelScope.launch {
            query.debounce(350).distinctUntilChanged().collectLatest { q ->
                if (q.isBlank()) {
                    results.value = emptyList()
                    return@collectLatest
                }
                searching.value = true
                results.value = runCatching { repo.search(q.trim()) }.getOrDefault(emptyList()).let(::rank)
                searching.value = false
            }
        }
    }

    /** Movies and shows before episodes and collections, keeping the server's order otherwise. */
    private fun rank(items: List<BaseItemDto>): List<BaseItemDto> = items.sortedBy {
        when (it.type) {
            BaseItemKind.MOVIE, BaseItemKind.SERIES -> 0
            BaseItemKind.BOX_SET -> 1
            else -> 2
        }
    }
}

@Composable
fun SearchScreen() {
    val container = LocalContext.current.appContainer
    val vm = viewModel { SearchViewModel(container.repository) }
    val query by vm.query.collectAsState()
    val results by vm.results.collectAsState()
    val searching by vm.searching.collectAsState()
    val navigator = LocalNavigator.current
    val field = remember { FocusRequester() }

    Column(Modifier.fillMaxSize().padding(start = RailWidth + 28.dp, end = 48.dp, top = 32.dp)) {
        Box {
            TvTextField(
                value = query,
                onValueChange = { vm.query.value = it },
                label = "Search movies, shows and episodes",
                imeAction = ImeAction.Search,
                modifier = Modifier.fillMaxWidth(0.6f).focusRequester(field),
            )
        }
        when {
            searching && results.isEmpty() -> Box(Modifier.padding(top = 40.dp)) { Spinner() }
            query.isNotBlank() && results.isEmpty() && !searching -> Text(
                "No results for \"$query\"",
                style = MaterialTheme.typography.titleMedium,
                color = Palette.TextMuted,
                modifier = Modifier.padding(top = 32.dp),
            )
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(6),
                contentPadding = PaddingValues(top = 24.dp, bottom = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(results, key = { it.id }) { item ->
                    PosterCard(item, onClick = { navigator.open(item) }, width = Dp.Unspecified)
                }
            }
        }
    }
    LaunchedEffect(Unit) { if (query.isEmpty()) field.tryRequestFocus() }
}
