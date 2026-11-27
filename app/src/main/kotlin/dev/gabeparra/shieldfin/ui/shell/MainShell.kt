package dev.gabeparra.shieldfin.ui.shell

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.Icon
import androidx.tv.material3.ModalNavigationDrawer
import androidx.tv.material3.NavigationDrawerItem
import androidx.tv.material3.NavigationDrawerScope
import androidx.tv.material3.Text
import androidx.tv.material3.rememberDrawerState
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.MediaRepository
import dev.gabeparra.shieldfin.ui.home.HomeScreen
import dev.gabeparra.shieldfin.ui.library.LibraryScreen
import dev.gabeparra.shieldfin.ui.livetv.LiveTvScreen
import dev.gabeparra.shieldfin.ui.search.SearchScreen
import dev.gabeparra.shieldfin.ui.settings.SettingsScreen
import dev.gabeparra.shieldfin.ui.theme.Palette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.CollectionType

/** Width the collapsed rail takes on the left; section content starts after it. */
val RailWidth = 72.dp

class ShellViewModel(private val repo: MediaRepository) : ViewModel() {
    val libraries = MutableStateFlow<List<BaseItemDto>>(emptyList())

    init {
        viewModelScope.launch { libraries.value = runCatching { repo.libraries() }.getOrDefault(emptyList()) }
    }
}

private const val HOME = "home"
private const val SEARCH = "search"
private const val SETTINGS = "settings"
private const val LIBRARY = "library:"

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun MainShell() {
    val container = LocalContext.current.appContainer
    val vm = viewModel { ShellViewModel(container.repository) }
    val libraries by vm.libraries.collectAsState()
    var section by rememberSaveable { mutableStateOf(HOME) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val activity = LocalActivity.current
    // Each section keeps its scroll position and focus while you visit others.
    val sectionStates = rememberSaveableStateHolder()
    // Entering the rail lands on the section you're in, not whichever item is nearest.
    val selectedItem = remember { FocusRequester() }

    BackHandler {
        if (section != HOME) section = HOME else activity?.finish()
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        scrimBrush = Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.92f), Color.Black.copy(alpha = 0.4f))),
        drawerContent = { value ->
            BoxWithConstraints(
                Modifier
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(
                            listOf(Palette.Background.copy(alpha = if (value == DrawerValue.Open) 0f else 0.85f), Color.Transparent),
                        ),
                    ),
            ) {
                // Settings sits at the bottom while everything fits. With more libraries than
                // the screen holds (about eight on a 1080p TV), the whole rail scrolls instead
                // of piling the last ones on top of Settings.
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight)
                        .padding(horizontal = 12.dp, vertical = 24.dp)
                        // Entering the rail from the content lands on the current section, not the nearest item.
                        .focusProperties {
                            @Suppress("DEPRECATION")
                            enter = { selectedItem }
                        }
                        .focusGroup()
                        .selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RailItem(SEARCH, section, "Search", Icons.Filled.Search, selectedItem) { section = it }
                    RailItem(HOME, section, "Home", Icons.Filled.Home, selectedItem) { section = it }
                    libraries.forEach { lib ->
                        RailItem(LIBRARY + lib.id, section, lib.name.orEmpty(), iconFor(lib.collectionType), selectedItem) { section = it }
                    }
                    Spacer(Modifier.weight(1f))
                    RailItem(SETTINGS, section, "Settings", Icons.Filled.Settings, selectedItem) { section = it }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            sectionStates.SaveableStateProvider(section) {
                when {
                    section == HOME -> HomeScreen()
                    section == SEARCH -> SearchScreen()
                    section == SETTINGS -> SettingsScreen()
                    section.startsWith(LIBRARY) -> {
                        val id = section.removePrefix(LIBRARY)
                        libraries.firstOrNull { it.id.toString() == id }?.let {
                            if (it.collectionType == CollectionType.LIVETV) LiveTvScreen() else LibraryScreen(it)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigationDrawerScope.RailItem(
    key: String,
    current: String,
    label: String,
    icon: ImageVector,
    selectedItem: FocusRequester,
    onSelect: (String) -> Unit,
) {
    NavigationDrawerItem(
        selected = current == key,
        onClick = { onSelect(key) },
        modifier = if (current == key) Modifier.focusRequester(selectedItem) else Modifier,
        leadingContent = { Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp)) },
    ) {
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun iconFor(type: CollectionType?): ImageVector = when (type) {
    CollectionType.MOVIES -> Icons.Filled.Movie
    CollectionType.TVSHOWS -> Icons.Filled.Tv
    CollectionType.BOXSETS -> Icons.Filled.VideoLibrary
    CollectionType.LIVETV -> Icons.Filled.LiveTv
    CollectionType.HOMEVIDEOS, CollectionType.MUSICVIDEOS -> Icons.Filled.Videocam
    else -> Icons.Filled.Folder
}
