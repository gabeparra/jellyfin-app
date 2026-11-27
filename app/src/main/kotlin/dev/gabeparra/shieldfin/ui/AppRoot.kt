package dev.gabeparra.shieldfin.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.SavedServer
import dev.gabeparra.shieldfin.data.SessionState
import dev.gabeparra.shieldfin.ui.auth.LoginScreen
import dev.gabeparra.shieldfin.ui.auth.ServerScreen
import dev.gabeparra.shieldfin.ui.components.Spinner
import dev.gabeparra.shieldfin.ui.details.DetailsScreen
import dev.gabeparra.shieldfin.ui.details.PersonScreen
import dev.gabeparra.shieldfin.ui.nav.DetailsKey
import dev.gabeparra.shieldfin.ui.nav.LocalNavigator
import dev.gabeparra.shieldfin.ui.nav.MainKey
import dev.gabeparra.shieldfin.ui.nav.Navigator
import dev.gabeparra.shieldfin.ui.nav.PersonKey
import dev.gabeparra.shieldfin.ui.nav.PlayerKey
import dev.gabeparra.shieldfin.ui.nav.withoutStalePlayers
import dev.gabeparra.shieldfin.ui.player.PlayerScreen
import dev.gabeparra.shieldfin.ui.shell.MainShell
import dev.gabeparra.shieldfin.ui.theme.Palette
import kotlinx.coroutines.flow.MutableStateFlow
import dev.gabeparra.shieldfin.playback.RemoteControl
import kotlinx.coroutines.delay

@Composable
fun AppRoot(deepLinks: MutableStateFlow<Uri?>) {
    val sessions = LocalContext.current.appContainer.sessions
    val state by sessions.state.collectAsState()
    val tvHome = LocalContext.current.appContainer.tvHome
    // Nobody signed in: nothing of theirs stays on the TV's home screen.
    LaunchedEffect(state) { if (state == SessionState.SignedOut) tvHome.clear() }
    Box(Modifier.fillMaxSize().background(Palette.Background)) {
        when (val s = state) {
            SessionState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner() }
            SessionState.SignedOut -> AuthFlow()
            // Keyed by user, so switching profiles starts a fresh back stack and fresh screens.
            is SessionState.SignedIn -> key(s.session.server.id, s.session.user.id) { SignedInApp(deepLinks) }
        }
    }
}

/** Server picker, then sign-in. Goes straight to sign-in when there's one known server. */
@Composable
private fun AuthFlow() {
    val sessions = LocalContext.current.appContainer.sessions
    val servers by sessions.servers.collectAsState(initial = null)
    val notice by sessions.notice.collectAsState()
    var picked by remember { mutableStateOf<SavedServer?>(null) }
    var choosing by remember { mutableStateOf(false) }
    val known = servers ?: return
    // Signed out by a server: go straight back to that server's sign-in.
    val server = picked ?: (known.find { it.id == notice?.serverId } ?: known.singleOrNull())?.takeIf { !choosing }
    if (server == null) {
        ServerScreen(onConnected = { picked = it; choosing = false })
    } else {
        LoginScreen(server, onBack = { picked = null; choosing = true })
    }
}

@Composable
private fun SignedInApp(deepLinks: MutableStateFlow<Uri?>) {
    val backStack = rememberNavBackStack(MainKey)
    // Before anything composes: never reopen into a player Android restored from an earlier run.
    remember(backStack) {
        val cleaned = withoutStalePlayers(backStack.toList())
        if (cleaned != backStack.toList()) {
            backStack.clear()
            backStack.addAll(cleaned)
        }
    }
    val navigator = remember(backStack) { Navigator(backStack) }
    val link by deepLinks.collectAsState()
    LaunchedEffect(link) {
        val uri = link ?: return@LaunchedEffect
        val id = uri.lastPathSegment
        if (id != null) {
            when (uri.host) {
                "item" -> navigator.push(DetailsKey(id))
                "play" -> navigator.push(PlayerKey(id, uri.getQueryParameter("t")?.toLongOrNull()))
            }
        }
        deepLinks.value = null
    }
    // "Play on" from another Jellyfin app.
    val remote = LocalContext.current.appContainer.remote
    var message by remember { mutableStateOf<RemoteControl.Event.Message?>(null) }
    LaunchedEffect(remote) {
        remote.events.collect { e ->
            when (e) {
                is RemoteControl.Event.Play -> {
                    val key = PlayerKey(e.itemId.toString(), e.startMs)
                    // Replace a player that's already open rather than stacking another on it.
                    if (backStack.lastOrNull() is PlayerKey) navigator.replaceTop(key) else navigator.push(key)
                }
                is RemoteControl.Event.Show -> navigator.push(DetailsKey(e.itemId.toString()))
                is RemoteControl.Event.Message -> message = e
                RemoteControl.Event.Home -> while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
                is RemoteControl.Event.Key -> Unit
            }
        }
    }
    LaunchedEffect(message) {
        val m = message ?: return@LaunchedEffect
        delay(m.timeoutMs.coerceIn(2_000, 30_000))
        message = null
    }
    CompositionLocalProvider(LocalNavigator provides navigator) {
        NavDisplay(
            backStack = backStack,
            onBack = { navigator.back() },
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
            popTransitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
            predictivePopTransitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
            entryProvider = entryProvider {
                entry<MainKey> { MainShell() }
                entry<DetailsKey> { DetailsScreen(it) }
                entry<PlayerKey> { PlayerScreen(it) }
                entry<PersonKey> { PersonScreen(it) }
            },
        )
        message?.let { RemoteMessage(it) }
    }
}

/** A message sent from another Jellyfin app ("Send message" on the dashboard or phone). */
@Composable
private fun RemoteMessage(m: RemoteControl.Event.Message) {
    Box(Modifier.fillMaxSize().padding(top = 36.dp), contentAlignment = Alignment.TopCenter) {
        androidx.compose.foundation.layout.Column(
            Modifier
                .background(Palette.Surface.copy(alpha = 0.96f), androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                .padding(horizontal = 28.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            m.header?.takeIf { it.isNotBlank() }?.let {
                androidx.tv.material3.Text(it, style = androidx.tv.material3.MaterialTheme.typography.titleMedium, color = Palette.TextMuted)
            }
            androidx.tv.material3.Text(m.text, style = androidx.tv.material3.MaterialTheme.typography.titleLarge, color = Palette.Text)
        }
    }
}
