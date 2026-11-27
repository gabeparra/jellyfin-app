package dev.gabeparra.shieldfin.ui.player

import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import dev.gabeparra.shieldfin.AppContainer
import dev.gabeparra.shieldfin.data.GuideProgram
import dev.gabeparra.shieldfin.data.SegmentAction
import dev.gabeparra.shieldfin.data.toGuideProgram
import dev.gabeparra.shieldfin.data.Settings
import dev.gabeparra.shieldfin.data.resumePositionMs
import dev.gabeparra.shieldfin.data.toDashedUuid
import dev.gabeparra.shieldfin.playback.PlaybackReporter
import dev.gabeparra.shieldfin.playback.PlayerBundle
import dev.gabeparra.shieldfin.playback.ResolvedStream
import dev.gabeparra.shieldfin.playback.Segment
import dev.gabeparra.shieldfin.playback.Segments
import dev.gabeparra.shieldfin.playback.StreamRequest
import dev.gabeparra.shieldfin.playback.SwitchKind
import dev.gabeparra.shieldfin.playback.TrackMapper
import dev.gabeparra.shieldfin.playback.Trickplay
import dev.gabeparra.shieldfin.ui.userMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaSegmentType
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** The display mode the screen should switch to before playback starts. */
data class DisplayRequest(val fps: Float?, val width: Int?, val height: Int?, val token: Int)

data class PlayerUi(
    val item: BaseItemDto? = null,
    val stream: ResolvedStream? = null,
    /** True until the first frame of the current item is ready. */
    val loading: Boolean = true,
    val buffering: Boolean = false,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val bufferedMs: Long = 0,
    val error: String? = null,
    /** A segment the user can skip right now (shown as a button). */
    val skip: Segment? = null,
    val nextUp: BaseItemDto? = null,
    /** Seconds until the next episode starts; null when the Up Next card isn't showing. */
    val nextCountdown: Int? = null,
    val audioIndex: Int? = null,
    val subtitleIndex: Int? = null,
    val trickplay: Trickplay? = null,
    /** Shown briefly after an automatic skip. */
    val toast: String? = null,
    /** Playback is over and nothing follows: the screen should close. */
    val finished: Boolean = false,
    /** Set while watching a Live TV channel. */
    val live: LiveInfo? = null,
)

/** Playback speed and the sync offsets, shown and changed in the Playback panel. */
data class SyncState(val speed: Float = 1f, val subtitleDelayMs: Int = 0, val audioDelayMs: Int = 0)

data class LiveInfo(
    val channel: BaseItemDto,
    val now: GuideProgram? = null,
    val next: GuideProgram? = null,
    /** Where channel up/down is heading while the remote is still being pressed. */
    val pending: BaseItemDto? = null,
    /** The channel banner shows until this time (epoch ms). */
    val bannerUntil: Long = 0,
)

@OptIn(UnstableApi::class)
class PlayerViewModel(private val container: AppContainer, itemId: String, private val startMs: Long?) : ViewModel() {
    private val api = container.sessions.requireSession().api
    private val reporter = PlaybackReporter(api, container.appScope)
    private val repo = container.repository

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui.asStateFlow()

    private val _player = MutableStateFlow<PlayerBundle?>(null)
    val player: StateFlow<PlayerBundle?> = _player.asStateFlow()

    private val _sync = MutableStateFlow(SyncState())
    val sync: StateFlow<SyncState> = _sync.asStateFlow()
    private var persistAudioDelay: Job? = null

    private val _display = MutableStateFlow<DisplayRequest?>(null)
    val display: StateFlow<DisplayRequest?> = _display.asStateFlow()

    private var settings = Settings()
    private var segments: List<Segment> = emptyList()
    private var handledSegments = mutableSetOf<Segment>()
    private var tracksApplied = false
    // Server reporting for the current stream: "start" once it plays, "stopped" exactly once after that.
    private var startReported = false
    private var stopReported = false
    private var retriedWithoutDirectPlay = false
    private var previousChannel: BaseItemDto? = null
    private var zapJob: Job? = null
    private var lastGuideCheck = 0L

    /** Every channel, for channel up/down and the channel list (empty unless watching live). */
    private val _channels = MutableStateFlow<List<BaseItemDto>>(emptyList())
    val channels: StateFlow<List<BaseItemDto>> = _channels.asStateFlow()
    private var nextDismissed = false
    private val nextCountdown = NextUpCountdown()
    private var pendingStartMs = 0L
    private var lastProgressReport = 0L
    private var displayToken = 0
    private var ticker: Job? = null

    init {
        viewModelScope.launch {
            settings = container.prefs.current()
            _player.value = container.playerFactory.create(settings).also { it.player.addListener(listener) }
            _sync.value = SyncState(audioDelayMs = settings.audioDelayMs)
            load(UUID.fromString(itemId.toDashedUuid()), startMs)
        }
    }

    /** Resolves [itemId] (a series or season plays its next episode) and asks the screen for the display mode. */
    private suspend fun load(itemId: UUID, requestedStartMs: Long?) {
        try {
            _ui.update { PlayerUi(loading = true) }
            retriedWithoutDirectPlay = false
            setSubtitleDelay(0)
            var item = repo.item(itemId)
            if (item.type == BaseItemKind.TV_CHANNEL) return tuneTo(item)
            if (item.type == BaseItemKind.SERIES || item.type == BaseItemKind.SEASON) {
                val episode = repo.episodeToPlay(item) ?: error("No episodes to play")
                item = repo.item(episode.id)
            }
            val start = requestedStartMs ?: item.resumePositionMs
            val segmentsJob = viewModelScope.async { Segments.load(api, item.id) }
            val nextJob = viewModelScope.async {
                if (item.type == BaseItemKind.EPISODE) runCatching { repo.nextEpisode(item) }.getOrNull() else null
            }
            val stream = container.playbackResolver.resolve(StreamRequest(item.id, startPositionMs = start))
            segments = segmentsJob.await()
            handledSegments = mutableSetOf()
            tracksApplied = false
            startReported = false
            stopReported = false
            nextDismissed = false
            nextCountdown.reset()
            pendingStartMs = start
            _ui.update {
                it.copy(
                    item = item,
                    stream = stream,
                    nextUp = nextJob.await(),
                    audioIndex = stream.audioStreamIndex,
                    subtitleIndex = stream.subtitleStreamIndex,
                    trickplay = Trickplay.of(api, item, stream.source.id),
                    durationMs = item.runTimeTicks?.div(10_000) ?: 0,
                    positionMs = start,
                )
            }
            Log.i(TAG, "Playing ${item.name}: ${stream.playMethod} ${stream.transcodeReasons} ${stream.mediaItem.localConfiguration?.uri}")
            val video = stream.videoStream
            _display.value = DisplayRequest(video?.realFrameRate ?: video?.averageFrameRate, video?.width, video?.height, ++displayToken)
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't start playback", e)
            _ui.update { it.copy(loading = false, error = e.userMessage()) }
        }
    }

    /** Called by the screen once the TV is in the right mode. */
    fun begin() {
        val stream = _ui.value.stream ?: return
        val p = _player.value?.player ?: return
        // Live streams start at the live edge, not at position 0 of the window.
        if (pendingStartMs == C.TIME_UNSET) p.setMediaItem(stream.mediaItem) else p.setMediaItem(stream.mediaItem, pendingStartMs)
        p.prepare()
        p.playWhenReady = true
        startTicker()
    }

    // ---- Live TV ----

    private suspend fun tuneTo(channel: BaseItemDto) {
        try {
            retriedWithoutDirectPlay = false
            setSubtitleDelay(0)
            if (_sync.value.speed != 1f) setSpeed(1f)
            _ui.update {
                PlayerUi(
                    loading = true,
                    item = channel,
                    live = LiveInfo(channel, bannerUntil = System.currentTimeMillis() + BANNER_MS),
                )
            }
            if (_channels.value.isEmpty()) {
                viewModelScope.launch { _channels.value = runCatching { container.liveTv.channels() }.getOrDefault(emptyList()) }
            }
            val guide = viewModelScope.async { nowAndNext(channel) }
            val stream = container.playbackResolver.resolve(StreamRequest(channel.id))
            segments = emptyList()
            handledSegments = mutableSetOf()
            tracksApplied = false
            startReported = false
            stopReported = false
            nextDismissed = true
            pendingStartMs = C.TIME_UNSET
            val (now, next) = guide.await()
            _ui.update {
                it.copy(
                    stream = stream,
                    audioIndex = stream.audioStreamIndex,
                    subtitleIndex = stream.subtitleStreamIndex,
                    live = it.live?.copy(now = now, next = next),
                )
            }
            Log.i(TAG, "Tuning ${channel.name}: ${stream.playMethod} ${stream.transcodeReasons} ${stream.mediaItem.localConfiguration?.uri}")
            // No refresh-rate switch for live TV: each channel change would blank the TV for seconds.
            _display.value = DisplayRequest(null, null, null, ++displayToken)
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't tune ${channel.name}", e)
            _ui.update { it.copy(loading = false, error = e.userMessage()) }
        }
    }

    private suspend fun nowAndNext(channel: BaseItemDto): Pair<GuideProgram?, GuideProgram?> = runCatching {
        val t = Instant.now()
        val list = container.liveTv.guide(t, t.plus(Duration.ofHours(4)), listOf(channel.id))[channel.id].orEmpty()
        val current = list.firstOrNull { it.isOn(t) } ?: channel.currentProgram?.toGuideProgram()?.takeIf { it.isOn(t) }
        current to list.firstOrNull { !it.start.isBefore(current?.end ?: t) && it != current }
    }.getOrDefault(null to null)

    /** Channel up/down. Presses in quick succession add up; the tune happens once they stop. */
    fun channelStep(delta: Int) {
        val live = _ui.value.live ?: return
        val channels = _channels.value
        if (channels.isEmpty()) return
        val from = live.pending ?: live.channel
        val i = channels.indexOfFirst { it.id == from.id }.coerceAtLeast(0)
        val target = channels[Math.floorMod(i + delta, channels.size)]
        _ui.update { it.copy(live = it.live?.copy(pending = target, bannerUntil = System.currentTimeMillis() + BANNER_MS)) }
        zapJob?.cancel()
        zapJob = viewModelScope.launch {
            delay(ZAP_DELAY_MS)
            tune(target)
        }
    }

    /** Back to the channel watched before this one. */
    fun lastChannel() {
        val previous = previousChannel ?: return flash("No previous channel yet")
        tune(previous)
    }

    fun tune(channel: BaseItemDto) {
        val current = _ui.value.live?.channel ?: return
        zapJob?.cancel()
        if (channel.id == current.id) {
            _ui.update { it.copy(live = it.live?.copy(pending = null)) }
            return
        }
        previousChannel = current
        reportStop()
        _player.value?.player?.stop()
        ticker?.cancel()
        viewModelScope.launch { tuneTo(channel) }
    }

    fun showBanner() {
        _ui.update { it.copy(live = it.live?.copy(bannerUntil = System.currentTimeMillis() + BANNER_MS)) }
    }

    /** When the programme on now ends, look up what's on next. */
    private fun checkLiveGuide() {
        val live = _ui.value.live ?: return
        val ended = live.now?.end?.isBefore(Instant.now()) == true
        val now = System.currentTimeMillis()
        if ((ended || live.now == null) && now - lastGuideCheck > 60_000) {
            lastGuideCheck = now
            viewModelScope.launch {
                val (cur, next) = nowAndNext(live.channel)
                _ui.update { u -> u.copy(live = u.live?.takeIf { it.channel.id == live.channel.id }?.copy(now = cur, next = next) ?: u.live) }
            }
        }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (isActive) {
                tick()
                delay(250)
            }
        }
    }

    private fun tick() {
        val p = _player.value?.player ?: return
        val pos = p.currentPosition
        val duration = p.duration.takeIf { it > 0 } ?: _ui.value.durationMs
        _ui.update { it.copy(positionMs = pos, durationMs = duration, bufferedMs = p.bufferedPosition) }
        if (!_ui.value.loading) {
            if (_ui.value.live != null) {
                checkLiveGuide()
            } else {
                checkSegments(pos)
                checkNextUp(pos, duration, p.isPlaying)
            }
        }
        // The server ends a session that hasn't checked in for 5 minutes, so a paused
        // player still checks in, just less often.
        val now = System.currentTimeMillis()
        val every = if (p.isPlaying) 10_000 else 60_000
        if (startReported && !stopReported && now - lastProgressReport > every) {
            lastProgressReport = now
            snapshot()?.let(reporter::progress)
        }
    }

    private fun checkSegments(pos: Long) {
        val current = segments.firstOrNull { it.contains(pos) }
        val offered = _ui.value.skip
        if (offered != null && (current != offered || pos > offered.startMs + ASK_VISIBLE_MS)) {
            _ui.update { it.copy(skip = null) }
        }
        if (current == null || current in handledSegments) return
        handledSegments += current
        // Credits with an episode after them: the Up Next card takes over.
        if (current.type == MediaSegmentType.OUTRO && _ui.value.nextUp != null && settings.autoplayNextEpisode) return
        when (Segments.action(current, settings)) {
            SegmentAction.AutoSkip -> {
                seekTo(current.endMs)
                flash(current.label.replace("Skip", "Skipped"))
            }
            SegmentAction.AskToSkip -> _ui.update { it.copy(skip = current) }
            SegmentAction.Off -> Unit
        }
    }

    /**
     * Shows Up Next when the credits start (or 30 s before the end without
     * credits detection), counting down to the next episode.
     */
    private fun checkNextUp(pos: Long, duration: Long, playing: Boolean) {
        val next = _ui.value.nextUp ?: return
        if (!settings.autoplayNextEpisode || nextDismissed || duration <= 0) return
        val outro = segments.firstOrNull { it.type == MediaSegmentType.OUTRO && it.endMs >= duration - 60_000 }
        val showAt = outro?.startMs ?: (duration - 30_000)
        val remaining = nextCountdown.update(pos >= showAt, playing, SystemClock.elapsedRealtime(), settings.nextEpisodeCountdownSeconds)
        when {
            remaining == null -> if (_ui.value.nextCountdown != null) _ui.update { it.copy(nextCountdown = null) }
            remaining == 0 -> playNext(next)
            _ui.value.nextCountdown != remaining -> _ui.update { it.copy(nextCountdown = remaining) }
        }
    }

    fun dismissNextUp() {
        nextDismissed = true
        _ui.update { it.copy(nextCountdown = null) }
    }

    fun playNextNow() {
        _ui.value.nextUp?.let(::playNext)
    }

    private fun playNext(next: BaseItemDto) {
        val p = _player.value?.player ?: return
        reportStop()
        p.stop()
        ticker?.cancel()
        viewModelScope.launch { load(next.id, next.resumePositionMs.takeIf { it > 0 } ?: 0L) }
    }

    fun skipSegment() {
        val seg = _ui.value.skip ?: return
        _ui.update { it.copy(skip = null) }
        seekTo(seg.endMs)
    }

    fun togglePlay() {
        val p = _player.value?.player ?: return
        if (p.isPlaying) p.pause() else p.play()
    }

    fun pause() {
        _player.value?.player?.pause()
    }

    // ---- Playback panel: speed, sync, subtitle look ----

    fun setSpeed(speed: Float) {
        _player.value?.player?.setPlaybackSpeed(speed)
        _sync.update { it.copy(speed = speed) }
    }

    /** Per video: a new one starts at 0. */
    fun setSubtitleDelay(ms: Int) {
        _player.value?.sync?.subtitleUs?.set(ms * 1000L)
        _sync.update { it.copy(subtitleDelayMs = ms) }
    }

    /** Kept for every video, since it depends on the TV and speakers, not the file. */
    fun setAudioDelay(ms: Int) {
        _player.value?.sync?.audioUs?.set(ms * 1000L)
        _sync.update { it.copy(audioDelayMs = ms) }
        persistAudioDelay?.cancel()
        persistAudioDelay = viewModelScope.launch {
            delay(800)
            container.prefs.update { it.copy(audioDelayMs = ms) }
        }
    }

    fun setSubtitleLook(size: dev.gabeparra.shieldfin.data.SubtitleSize? = null, background: Boolean? = null) {
        viewModelScope.launch {
            container.prefs.update { s -> s.copy(subtitleSize = size ?: s.subtitleSize, subtitleBackground = background ?: s.subtitleBackground) }
        }
    }

    fun resume() {
        _player.value?.player?.play()
    }

    fun seekTo(positionMs: Long) {
        val p = _player.value?.player ?: return
        val max = p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        p.seekTo(positionMs.coerceIn(0, max))
        _ui.update { it.copy(positionMs = positionMs.coerceIn(0, max)) }
    }

    fun seekBy(deltaMs: Long) {
        val p = _player.value?.player ?: return
        seekTo(p.currentPosition + deltaMs)
    }

    fun selectAudio(index: Int) {
        val stream = _ui.value.stream ?: return
        val p = _player.value?.player ?: return
        when (TrackMapper.audioSwitch(stream, index)) {
            SwitchKind.Local -> if (TrackMapper.selectAudio(p, stream, index)) _ui.update { it.copy(audioIndex = index) }
            SwitchKind.NeedsNewStream -> restream(stream.request.copy(audioStreamIndex = index, subtitleStreamIndex = _ui.value.subtitleIndex))
            SwitchKind.Unavailable -> Unit
        }
        reportProgress()
    }

    fun selectSubtitle(index: Int) {
        val stream = _ui.value.stream ?: return
        val p = _player.value?.player ?: return
        when (TrackMapper.subtitleSwitch(stream, index)) {
            SwitchKind.Local -> if (TrackMapper.selectSubtitle(p, stream, index)) _ui.update { it.copy(subtitleIndex = index) }
            SwitchKind.NeedsNewStream -> restream(stream.request.copy(subtitleStreamIndex = index, audioStreamIndex = _ui.value.audioIndex))
            SwitchKind.Unavailable -> Unit
        }
        reportProgress()
    }

    /** Asks the server for a new stream at the current position (track change it must handle, or a fallback). */
    private fun restream(request: StreamRequest) {
        val p = _player.value?.player ?: return
        val position = p.currentPosition
        viewModelScope.launch {
            try {
                _ui.update { it.copy(buffering = true) }
                val stream = container.playbackResolver.resolve(request.copy(startPositionMs = position))
                reportStop()
                tracksApplied = false
                startReported = false
                stopReported = false
                _ui.update { it.copy(stream = stream, audioIndex = stream.audioStreamIndex, subtitleIndex = stream.subtitleStreamIndex) }
                p.setMediaItem(stream.mediaItem, position)
                p.prepare()
                p.playWhenReady = true
            } catch (e: Exception) {
                _ui.update { it.copy(error = e.userMessage()) }
            }
        }
    }

    private fun flash(message: String) {
        viewModelScope.launch {
            _ui.update { it.copy(toast = message) }
            delay(2_500)
            _ui.update { if (it.toast == message) it.copy(toast = null) else it }
        }
    }

    fun retry() {
        val item = _ui.value.item ?: return
        _ui.update { it.copy(error = null) }
        viewModelScope.launch { load(item.id, _player.value?.player?.currentPosition ?: 0) }
    }

    private fun snapshot(): PlaybackReporter.Snapshot? {
        val ui = _ui.value
        val item = ui.item ?: return null
        val stream = ui.stream ?: return null
        val p = _player.value?.player ?: return null
        return PlaybackReporter.Snapshot(item.id, stream, p.currentPosition, !p.isPlaying, ui.audioIndex, ui.subtitleIndex)
    }

    private val listener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            val stream = _ui.value.stream ?: return
            val p = _player.value?.player ?: return
            if (tracksApplied || tracks.isEmpty) return
            tracksApplied = true
            // Apply the server's choice (the user's language preferences) to the file's tracks.
            if (stream.isDirectPlay) TrackMapper.selectAudio(p, stream, _ui.value.audioIndex)
            TrackMapper.selectSubtitle(p, stream, _ui.value.subtitleIndex)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _ui.update { it.copy(playing = isPlaying) }
            val s = snapshot() ?: return
            if (isPlaying && !startReported) {
                startReported = true
                stopReported = false
                lastProgressReport = System.currentTimeMillis()
                reporter.start(s)
            } else if (startReported && !stopReported) {
                reporter.progress(s)
            }
        }

        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_BUFFERING -> _ui.update { it.copy(buffering = true) }
                Player.STATE_READY -> _ui.update { it.copy(buffering = false, loading = false) }
                Player.STATE_ENDED -> onEnded()
                Player.STATE_IDLE -> Unit
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Playback error ${error.errorCodeName}", error)
            // Paused too long on a live stream: jump back to the live edge.
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                _player.value?.player?.let { it.seekToDefaultPosition(); it.prepare() }
                return
            }
            val stream = _ui.value.stream
            // Direct play failed (decoder, container quirk): let the server convert it instead.
            if (stream != null && stream.isDirectPlay && !retriedWithoutDirectPlay) {
                retriedWithoutDirectPlay = true
                flash("Couldn't play the original file, asking the server to convert it")
                restream(stream.request.copy(allowDirectPlay = false, audioStreamIndex = _ui.value.audioIndex, subtitleStreamIndex = _ui.value.subtitleIndex))
                return
            }
            _ui.update { it.copy(error = "Playback failed (${error.errorCodeName})", loading = false) }
        }
    }

    private fun onEnded() {
        val next = _ui.value.nextUp
        reportStop()
        if (next != null && settings.autoplayNextEpisode && !nextDismissed) {
            playNext(next)
        } else {
            _ui.update { it.copy(finished = true) }
        }
    }

    /**
     * The app went to the background: pause and tell the server we stopped, so the
     * position is saved and the episode doesn't stay "playing on the Shield" (which
     * hides it from Continue Watching on other devices). Pressing play again later
     * reports a fresh start.
     */
    fun onStop() {
        _player.value?.player?.pause()
        reportStop()
        startReported = false
    }

    private fun reportProgress() {
        if (startReported && !stopReported) snapshot()?.let(reporter::progress)
    }

    /** Sends "stopped" for the current stream, once. A stream that never started playing
     *  still gets one, so the server can end a conversion it began for it. */
    private fun reportStop() {
        if (stopReported) return
        val s = snapshot() ?: return
        stopReported = true
        reporter.stop(s)
        // Once the server has saved the position, bring the TV home screen rows up to date.
        if (_ui.value.live == null) container.tvHome.refresh(delayMs = 3_000)
    }

    override fun onCleared() {
        ticker?.cancel()
        reportStop()
        _player.value?.let {
            it.player.removeListener(listener)
            it.release()
        }
        _player.value = null
    }

    val exoPlayer: ExoPlayer? get() = _player.value?.player

    private companion object {
        const val TAG = "ShieldfinPlayer"
        const val ASK_VISIBLE_MS = 10_000L
        const val BANNER_MS = 4_000L
        const val ZAP_DELAY_MS = 700L
    }
}
