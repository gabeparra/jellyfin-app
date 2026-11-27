package dev.gabeparra.shieldfin.ui.details

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.MediaRepository
import dev.gabeparra.shieldfin.ui.Loadable
import dev.gabeparra.shieldfin.ui.components.LoadingState
import dev.gabeparra.shieldfin.ui.components.MessageState
import dev.gabeparra.shieldfin.ui.components.PosterCard
import dev.gabeparra.shieldfin.ui.nav.LocalNavigator
import dev.gabeparra.shieldfin.ui.nav.PersonKey
import dev.gabeparra.shieldfin.ui.theme.Palette
import dev.gabeparra.shieldfin.ui.userMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto

class PersonViewModel(private val repo: MediaRepository, private val personId: String) : ViewModel() {
    val items = MutableStateFlow<Loadable<List<BaseItemDto>>>(Loadable.Loading)

    init {
        viewModelScope.launch {
            items.value = runCatching { repo.personItems(DetailsViewModel.parse(personId)) }
                .fold({ Loadable.Ready(it) }, { Loadable.Failed(it) })
        }
    }
}

/** Everything in the library a person appears in. */
@Composable
fun PersonScreen(key: PersonKey) {
    val container = LocalContext.current.appContainer
    val vm = viewModel { PersonViewModel(container.repository, key.personId) }
    val state by vm.items.collectAsState()
    val navigator = LocalNavigator.current
    when (val s = state) {
        Loadable.Loading -> LoadingState()
        is Loadable.Failed -> MessageState("Couldn't load ${key.name}", s.error.userMessage())
        is Loadable.Ready -> LazyVerticalGrid(
            columns = GridCells.Fixed(7),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 64.dp, vertical = 36.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.padding(bottom = 8.dp)) {
                    Text(key.name, style = MaterialTheme.typography.headlineLarge, color = Palette.Text)
                }
            }
            items(s.value, key = { it.id }) { PosterCard(it, onClick = { navigator.open(it) }, width = Dp.Unspecified) }
        }
    }
}
