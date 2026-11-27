package dev.gabeparra.shieldfin.ui.player

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.Settings
import dev.gabeparra.shieldfin.playback.DisplayModeSwitcher
import dev.gabeparra.shieldfin.playback.RemoteControl
import org.jellyfin.sdk.model.api.PlaystateCommand
import dev.gabeparra.shieldfin.ui.components.tryRequestFocus
import dev.gabeparra.shieldfin.ui.nav.LocalNavigator
import dev.gabeparra.shieldfin.ui.nav.PlayerKey
import io.github.peerless2012.ass.media.widget.AssSubtitleView
import kotlinx.coroutines.delay

enum class Panel { Audio, Subtitles, Info, Channels, Playback }

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(key: PlayerKey) {
    val container = LocalContext.current.appContainer
    val vm = viewModel { PlayerViewModel(container, key.itemId, key.startMs) }
    val ui by vm.ui.collectAsState()
    val bundle by vm.player.collectAsState()
    val displayRequest by vm.display.collectAsState()
    val settings by container.prefs.settings.collectAsState(initial = Settings())
    val channels by vm.channels.collectAsState()
    val sync by vm.sync.collectAsState()
    val navigator = LocalNavigator.current
    val activity = LocalActivity.current
    val view = LocalView.current

    var controls by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var interaction by remember { mutableLongStateOf(0L) }
    var scrub by remember { mutableStateOf<Long?>(null) }
    var scrubInput by remember { mutableLongStateOf(0L) }
    val rootFocus = remember { FocusRequester() }
    val controlsFocus = remember { FocusRequester() }
    // The button that opened a side panel gets focus back when it closes.
    val panelButtons = remember { Panel.entries.associateWith { FocusRequester() } }
    var lastPanel by remember { mutableStateOf<Panel?>(null) }

    fun showControls() {
        controls = true
        interaction = System.currentTimeMillis()
    }

    var panelClosedAt by remember { mutableLongStateOf(0L) }

    /** Closes a side panel; a key-up arriving right after can't reopen it. */
    fun closePanel() {
        panel = null
        panelClosedAt = System.currentTimeMillis()
        showControls()
    }

    fun hideOverlays() {
        controls = false
        panel = null
        rootFocus.tryRequestFocus()
    }

    // Keep the TV awake while this screen is up.
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // Frame-rate matching: switch the HDMI mode, give the TV a moment to resync, then start.
    val switcher = remember(activity) { activity?.let { DisplayModeSwitcher(it.window, it.windowManager.defaultDisplay) } }
    LaunchedEffect(displayRequest?.token) {
        val req = displayRequest ?: return@LaunchedEffect
        val switching = switcher?.match(req.fps, req.width, req.height, settings.frameRateMatching) == true
        if (switching) delay(1_800)
        vm.begin()
    }
    DisposableEffect(switcher) { onDispose { switcher?.restore() } }

    // Pause when the app goes to the background (Home button, screensaver).
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) vm.onStop() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(ui.finished) { if (ui.finished) navigator.back() }

    // Live TV: the channel banner shows for a few seconds after a change, and while zapping.
    var banner by remember { mutableStateOf(false) }
    val live = ui.live
    LaunchedEffect(live?.bannerUntil, live?.pending) {
        val until = live?.bannerUntil ?: 0
        banner = live?.pending != null || until > System.currentTimeMillis()
        if (live?.pending == null && until > System.currentTimeMillis()) {
            delay(until - System.currentTimeMillis())
            banner = false
        }
    }

    // Controls hide after 5 seconds without input while playing.
    LaunchedEffect(controls, interaction, ui.playing, panel) {
        if (controls && ui.playing && panel == null) {
            delay(5_000)
            hideOverlays()
        }
    }
    LaunchedEffect(controls) {
        if (controls) {
            delay(50)
            controlsFocus.tryRequestFocus()
        }
    }
    LaunchedEffect(panel) {
        if (panel != null) {
            lastPanel = panel
        } else if (controls) {
            delay(50)
            (lastPanel?.let { panelButtons[it] } ?: controlsFocus).tryRequestFocus()
        }
    }
    // A scrub commits after a short pause in key presses.
    LaunchedEffect(scrub, scrubInput) {
        val target = scrub ?: return@LaunchedEffect
        delay(750)
        vm.seekTo(target)
        scrub = null
    }

    fun scrubStep(forward: Boolean, repeat: Int) {
        val step = when {
            repeat > 40 -> 120_000L
            repeat > 20 -> 60_000L
            repeat > 6 -> 30_000L
            else -> settings.seekStepSeconds * 1_000L
        }
        val base = scrub ?: ui.positionMs
        scrub = (base + if (forward) step else -step).coerceIn(0, ui.durationMs.coerceAtLeast(0))
        scrubInput = System.currentTimeMillis()
    }

    fun onKey(event: KeyEvent): Boolean {
        val down = event.type == KeyEventType.KeyDown
        val live = ui.live
        if (live != null) {
            when (event.key) {
                Key.ChannelUp, Key.MediaNext -> { if (down) vm.channelStep(1); return true }
                Key.ChannelDown, Key.MediaPrevious -> { if (down) vm.channelStep(-1); return true }
                Key.LastChannel -> { if (down) vm.lastChannel(); return true }
                Key.MediaFastForward, Key.MediaRewind -> return true
            }
            if (!controls && panel == null) {
                // Watching live, nothing on screen: up/down change channel, left goes back to
                // the last one, right lists every channel, OK shows what's on.
                when (event.key) {
                    Key.DirectionUp -> { if (down) vm.channelStep(1); return true }
                    Key.DirectionDown -> { if (down) vm.channelStep(-1); return true }
                    Key.DirectionLeft -> { if (down) vm.lastChannel(); return true }
                    Key.DirectionRight -> { if (down) panel = Panel.Channels; return true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (event.type == KeyEventType.KeyUp) {
                            val pending = live.pending
                            if (pending != null) vm.tune(pending) else showControls()
                        }
                        return true
                    }
                }
            }
        }
        when (event.key) {
            Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> {
                if (down) { vm.togglePlay(); showControls() }
                return true
            }
            Key.MediaFastForward -> { if (down) vm.seekBy(30_000); return true }
            Key.MediaRewind -> { if (down) vm.seekBy(-10_000); return true }
            Key.MediaNext -> { if (down) vm.playNextNow(); return true }
            Key.Captions -> { if (down) { panel = Panel.Subtitles; showControls() }; return true }
        }
        if (controls || panel != null) {
            interaction = System.currentTimeMillis()
            return false
        }
        // Controls hidden: the remote drives playback directly.
        when (event.key) {
            Key.DirectionLeft, Key.DirectionRight -> {
                if (down) scrubStep(event.key == Key.DirectionRight, event.nativeKeyEvent.repeatCount)
                return true
            }
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                if (event.type == KeyEventType.KeyUp) {
                    when {
                        scrub != null -> { vm.seekTo(scrub!!); scrub = null }
                        ui.skip != null -> vm.skipSegment()
                        ui.nextCountdown != null -> vm.playNextNow()
                        else -> { vm.togglePlay(); showControls() }
                    }
                }
                return true
            }
            Key.DirectionUp, Key.DirectionDown -> {
                if (down) showControls()
                return true
            }
        }
        return false
    }

    BackHandler {
        when {
            ui.live?.pending != null -> ui.live?.let { vm.tune(it.channel) }
            panel == Panel.Channels -> { panel = null; panelClosedAt = System.currentTimeMillis(); rootFocus.tryRequestFocus() }
            panel != null -> closePanel()
            scrub != null -> scrub = null
            controls -> hideOverlays()
            ui.nextCountdown != null -> vm.dismissNextUp()
            else -> navigator.back()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .onPreviewKeyEvent(::onKey)
            .focusable(),
    ) {
        val exo = bundle?.player
        val presentation = rememberPresentationState(exo)
        val videoArea = Modifier.align(Alignment.Center).resizeWithContentScale(ContentScale.Fit, presentation.videoSizeDp)
        PlayerSurface(player = exo, surfaceType = SURFACE_TYPE_SURFACE_VIEW, modifier = videoArea)
        // Subtitles rise above the controls while they're showing.
        val lift by animateFloatAsState(if (controls) 1f else 0f, label = "subtitleLift")
        val liftPx = with(LocalDensity.current) { 150.dp.toPx() }
        Subtitles(bundle, settings, videoArea.graphicsLayer { translationY = -lift * liftPx })

        if (ui.loading || presentation.coverSurface) LoadingCover(ui)

        if (ui.live != null) {
            AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut()) {
                LiveControls(
                    ui = ui,
                    focus = controlsFocus,
                    onTogglePlay = vm::togglePlay,
                    onLastChannel = { vm.lastChannel(); hideOverlays() },
                    onPanel = { if (System.currentTimeMillis() - panelClosedAt > 400) panel = it },
                    panelButtons = panelButtons,
                    panelOpen = panel != null,
                )
            }
            if (!controls && panel == null && banner) ui.live?.let { ChannelBanner(it) }
        } else AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut()) {
            ControlsOverlay(
                ui = ui,
                scrubTarget = scrub,
                focus = controlsFocus,
                onInteraction = { interaction = System.currentTimeMillis() },
                onTogglePlay = vm::togglePlay,
                onSeek = { vm.seekTo(it) },
                onScrub = { forward, repeat -> scrubStep(forward, repeat) },
                onSkip = vm::skipSegment,
                onNext = vm::playNextNow,
                onPanel = { if (System.currentTimeMillis() - panelClosedAt > 400) panel = it },
                panelButtons = panelButtons,
                panelOpen = panel != null,
            )
        }
        if (!controls && scrub != null && ui.live == null) ScrubOverlay(ui, scrub!!)
        if (!controls && ui.live == null) PromptOverlay(ui)
        ui.toast?.let { Toast(it) }
        val liveChannel = ui.live?.channel
        if (panel == Panel.Playback) {
            val sub = ui.stream?.subtitleStreams?.firstOrNull { it.index == ui.subtitleIndex }
            PlaybackPanel(
                sync = sync,
                settings = settings,
                live = ui.live != null,
                styledSubtitleSelected = settings.styledSubtitles && sub?.codec?.lowercase() in setOf("ass", "ssa"),
                onSpeed = vm::setSpeed,
                onSubtitleDelay = vm::setSubtitleDelay,
                onAudioDelay = vm::setAudioDelay,
                onSubtitleSize = { vm.setSubtitleLook(size = it) },
                onSubtitleBackground = { vm.setSubtitleLook(background = it) },
            )
        } else if (panel == Panel.Channels && liveChannel != null) {
            ChannelsPanel(channels, liveChannel) { picked ->
                panel = null
                panelClosedAt = System.currentTimeMillis()
                rootFocus.tryRequestFocus()
                vm.tune(picked)
            }
        } else panel?.let { p ->
            SidePanel(
                panel = p,
                ui = ui,
                onAudio = { vm.selectAudio(it); closePanel() },
                onSubtitle = { vm.selectSubtitle(it); closePanel() },
                player = exo,
            )
        }
        ui.error?.let { ErrorOverlay(it, onRetry = vm::retry, onBack = navigator::back) }
    }

    LaunchedEffect(Unit) { rootFocus.tryRequestFocus() }

    // Commands from another Jellyfin app controlling this TV.
    LaunchedEffect(vm) {
        container.remote.playerCommands.collect { cmd ->
            val isLive = vm.ui.value.live != null
            when (cmd) {
                is RemoteControl.PlayerCommand.State -> when (cmd.request.command) {
                    PlaystateCommand.PAUSE -> vm.pause()
                    PlaystateCommand.UNPAUSE -> vm.resume()
                    PlaystateCommand.PLAY_PAUSE -> vm.togglePlay()
                    PlaystateCommand.STOP -> navigator.back()
                    PlaystateCommand.SEEK -> cmd.request.seekPositionTicks?.let { if (!isLive) vm.seekTo(it / 10_000) }
                    PlaystateCommand.NEXT_TRACK -> if (isLive) vm.channelStep(1) else vm.playNextNow()
                    PlaystateCommand.PREVIOUS_TRACK -> if (isLive) vm.channelStep(-1) else vm.seekTo(0)
                    PlaystateCommand.FAST_FORWARD -> if (!isLive) vm.seekBy(30_000)
                    PlaystateCommand.REWIND -> if (!isLive) vm.seekBy(-10_000)
                }
                is RemoteControl.PlayerCommand.Audio -> vm.selectAudio(cmd.index)
                is RemoteControl.PlayerCommand.Subtitle -> vm.selectSubtitle(cmd.index)
                is RemoteControl.PlayerCommand.Channel -> if (isLive) vm.channelStep(cmd.delta)
            }
        }
    }
}

/**
 * Text and bitmap subtitles (SRT, PGS, ...) through Media3's SubtitleView, and
 * ASS/SSA through libass drawn in an overlay on top, both sized to the video.
 */
@OptIn(UnstableApi::class)
@Composable
private fun Subtitles(bundle: dev.gabeparra.shieldfin.playback.PlayerBundle?, settings: Settings, modifier: Modifier) {
    val player = bundle?.player ?: return
    val subtitleView = remember(bundle) { mutableStateOf<SubtitleView?>(null) }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            SubtitleView(context).apply {
                bundle.ass?.let { addView(AssSubtitleView(context, it)) }
                subtitleView.value = this
            }
        },
        update = { view ->
            view.setApplyEmbeddedStyles(true)
            view.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * settings.subtitleSize.scale)
            view.setStyle(
                CaptionStyleCompat(
                    android.graphics.Color.WHITE,
                    if (settings.subtitleBackground) 0x99000000.toInt() else android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT,
                    CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW,
                    android.graphics.Color.BLACK,
                    null,
                ),
            )
        },
    )
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onCues(cueGroup: CueGroup) {
                subtitleView.value?.setCues(cueGroup.cues)
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
}
