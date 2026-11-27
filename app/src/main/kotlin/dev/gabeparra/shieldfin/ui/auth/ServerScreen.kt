package dev.gabeparra.shieldfin.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.SavedServer
import dev.gabeparra.shieldfin.data.SessionManager
import dev.gabeparra.shieldfin.ui.components.ActionButton
import dev.gabeparra.shieldfin.ui.components.Spinner
import dev.gabeparra.shieldfin.ui.components.TvTextField
import dev.gabeparra.shieldfin.ui.theme.Palette
import dev.gabeparra.shieldfin.ui.userMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext

class ServerViewModel(private val sessions: SessionManager) : ViewModel() {
    private val discovered = MutableStateFlow<List<SavedServer>>(emptyList())
    val address = MutableStateFlow("")
    val connecting = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    /** Servers used before first, then any new ones found on the network. */
    val servers: StateFlow<List<SavedServer>> = combine(sessions.servers, discovered) { saved, found ->
        saved + found.filter { f -> saved.none { it.id == f.id } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch {
            runCatching {
                sessions.discoverLocal().collect { s -> discovered.update { (it + s).distinctBy(SavedServer::id) } }
            }
        }
    }

    fun connect(input: String, onConnected: (SavedServer) -> Unit) {
        if (input.isBlank() || connecting.value) return
        viewModelScope.launch {
            connecting.value = true
            error.value = null
            try {
                val server = sessions.probe(input.trim())
                sessions.rememberServer(server)
                onConnected(server)
            } catch (e: Exception) {
                error.value = e.userMessage()
            } finally {
                connecting.value = false
            }
        }
    }
}

@Composable
fun ServerScreen(onConnected: (SavedServer) -> Unit) {
    val container = LocalContext.current.appContainer
    val vm = viewModel { ServerViewModel(container.sessions) }
    val servers by vm.servers.collectAsState()
    val address by vm.address.collectAsState()
    val connecting by vm.connecting.collectAsState()
    val error by vm.error.collectAsState()
    val firstFocus = remember { FocusRequester() }

    Row(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(Palette.Background, Palette.Surface)))
            .padding(horizontal = 64.dp, vertical = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(56.dp),
    ) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
            Text("Shieldfin", style = MaterialTheme.typography.displayMedium, color = Palette.Text)
            Text(
                "Connect to your Jellyfin server",
                style = MaterialTheme.typography.headlineSmall,
                color = Palette.TextMuted,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                "Pick a server found on your network, or type its address. " +
                    "Just the IP works: the usual port and http/https are tried for you.",
                style = MaterialTheme.typography.bodyLarge,
                color = Palette.TextFaint,
                modifier = Modifier.padding(top = 16.dp),
            )
        }
        Column(Modifier.weight(1.1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
            if (servers.isNotEmpty()) {
                Text("Servers", style = MaterialTheme.typography.labelLarge, color = Palette.TextMuted)
                Column(Modifier.padding(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    servers.forEachIndexed { i, server ->
                        ListItem(
                            selected = false,
                            onClick = { vm.connect(server.address, onConnected) },
                            headlineContent = { Text(server.name) },
                            supportingContent = { Text(server.address) },
                            leadingContent = { Icon(Icons.Filled.Dns, contentDescription = null, Modifier.size(24.dp)) },
                            colors = ListItemDefaults.colors(containerColor = Palette.SurfaceHigh),
                            modifier = if (i == 0) Modifier.focusRequester(firstFocus) else Modifier,
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvTextField(
                    value = address,
                    onValueChange = { vm.address.value = it },
                    label = "Server address",
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                    onSubmit = { vm.connect(address, onConnected) },
                    modifier = Modifier
                        .weight(1f)
                        .then(if (servers.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier),
                )
                if (connecting) {
                    Box(Modifier.width(110.dp).padding(bottom = 4.dp), contentAlignment = Alignment.Center) { Spinner(size = 32.dp) }
                } else {
                    ActionButton("Connect", onClick = { vm.connect(address, onConnected) }, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
            error?.let {
                Text(
                    it,
                    color = Palette.Danger,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 12.dp).fillMaxWidth()
                        .background(Palette.Danger.copy(alpha = 0.1f), RoundedCornerShape(6.dp)).padding(10.dp),
                )
            }
        }
    }
    LaunchedEffect(servers.isEmpty()) { runCatching { firstFocus.requestFocus() } }
}
