package dev.gabeparra.shieldfin.playback

import android.content.Context
import android.media.AudioManager
import android.util.Log
import dev.gabeparra.shieldfin.data.SessionManager
import dev.gabeparra.shieldfin.data.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.jellyfin.sdk.api.client.extensions.sessionApi
import org.jellyfin.sdk.api.sockets.subscribe
import org.jellyfin.sdk.api.sockets.subscribeGeneralCommands
import org.jellyfin.sdk.model.api.ClientCapabilitiesDto
import org.jellyfin.sdk.model.api.GeneralCommandMessage
import org.jellyfin.sdk.model.api.GeneralCommandType
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.api.PlayCommand
import org.jellyfin.sdk.model.api.PlayMessage
import org.jellyfin.sdk.model.api.PlaystateMessage
import org.jellyfin.sdk.model.api.PlaystateRequest
import java.util.UUID

/**
 * Makes this TV a "Play on" target for the other Jellyfin apps (the phone):
 * they can start something here, and pause, seek, change tracks, change channel
 * or use the phone as a D-pad. Connected only while Shieldfin is on screen, since
 * Android won't let a background app bring itself to the front.
 */
class RemoteControl(
    private val context: Context,
    private val sessions: SessionManager,
    private val scope: CoroutineScope,
) {
    sealed interface Event {
        /** Play [itemId] (a movie, episode, series or channel) from [startMs], or resume when null. */
        data class Play(val itemId: UUID, val startMs: Long?, val audioIndex: Int?, val subtitleIndex: Int?) : Event
        data class Show(val itemId: UUID) : Event
        data class Message(val header: String?, val text: String, val timeoutMs: Long) : Event
        /** A remote D-pad key, to replay through the app as if pressed on the TV remote. */
        data class Key(val keyCode: Int) : Event
        data object Home : Event
    }

    /** What the player should do: pause, seek, next, track and channel changes. */
    sealed interface PlayerCommand {
        data class State(val request: PlaystateRequest) : PlayerCommand
        data class Audio(val index: Int) : PlayerCommand
        data class Subtitle(val index: Int) : PlayerCommand
        data class Channel(val delta: Int) : PlayerCommand
    }

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 16)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private val _player = MutableSharedFlow<PlayerCommand>(extraBufferCapacity = 16)
    val playerCommands: SharedFlow<PlayerCommand> = _player.asSharedFlow()

    private val foreground = MutableStateFlow(false)
    private var job: Job? = null

    fun setForeground(visible: Boolean) {
        foreground.value = visible
    }

    init {
        scope.launch {
            combine(sessions.state, foreground) { state, fg -> (state as? SessionState.SignedIn)?.session?.takeIf { fg } }
                .distinctUntilChanged { a, b -> a?.user?.token == b?.user?.token }
                .collect { session ->
                    job?.cancel()
                    job = session?.let { s -> scope.launch { connect(s.api) } }
                }
        }
    }

    private suspend fun connect(api: org.jellyfin.sdk.api.client.ApiClient) {
        runCatching {
            api.sessionApi.postFullCapabilities(
                data = ClientCapabilitiesDto(
                    playableMediaTypes = listOf(MediaType.VIDEO),
                    supportedCommands = SUPPORTED,
                    supportsMediaControl = true,
                    supportsPersistentIdentifier = true,
                ),
            )
        }.onFailure { Log.w(TAG, "couldn't register as a remote-control target", it) }

        val socket = api.webSocket
        scope.launch {
            socket.subscribe<PlayMessage>().collect { msg ->
                val req = msg.data ?: return@collect
                if (req.playCommand == PlayCommand.PLAY_NEXT || req.playCommand == PlayCommand.PLAY_LAST) {
                    _events.tryEmit(Event.Message(null, "Shieldfin can't queue items yet, so this didn't start.", 4_000))
                    return@collect
                }
                val index = (req.startIndex ?: 0).coerceIn(0, (req.itemIds?.size ?: 1) - 1)
                val id = req.itemIds?.getOrNull(index) ?: return@collect
                _events.tryEmit(Event.Play(id, req.startPositionTicks?.div(10_000), req.audioStreamIndex, req.subtitleStreamIndex))
            }
        }
        scope.launch {
            socket.subscribe<PlaystateMessage>().collect { msg -> msg.data?.let { _player.tryEmit(PlayerCommand.State(it)) } }
        }
        socket.subscribeGeneralCommands().collect(::onGeneralCommand)
    }

    private fun onGeneralCommand(msg: GeneralCommandMessage) {
        val cmd = msg.data ?: return
        val args = cmd.arguments
        when (cmd.name) {
            GeneralCommandType.DISPLAY_CONTENT ->
                args["ItemId"]?.let { runCatching { UUID.fromString(it.toDashed()) }.getOrNull() }?.let { _events.tryEmit(Event.Show(it)) }
            GeneralCommandType.DISPLAY_MESSAGE -> {
                val text = args["Text"] ?: return
                _events.tryEmit(Event.Message(args["Header"], text, args["TimeoutMs"]?.toLongOrNull() ?: 5_000))
            }
            GeneralCommandType.SET_AUDIO_STREAM_INDEX -> args["Index"]?.toIntOrNull()?.let { _player.tryEmit(PlayerCommand.Audio(it)) }
            GeneralCommandType.SET_SUBTITLE_STREAM_INDEX -> args["Index"]?.toIntOrNull()?.let { _player.tryEmit(PlayerCommand.Subtitle(it)) }
            GeneralCommandType.CHANNEL_UP -> _player.tryEmit(PlayerCommand.Channel(1))
            GeneralCommandType.CHANNEL_DOWN -> _player.tryEmit(PlayerCommand.Channel(-1))
            GeneralCommandType.GO_HOME -> _events.tryEmit(Event.Home)
            GeneralCommandType.MOVE_UP -> key(android.view.KeyEvent.KEYCODE_DPAD_UP)
            GeneralCommandType.MOVE_DOWN -> key(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
            GeneralCommandType.MOVE_LEFT -> key(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
            GeneralCommandType.MOVE_RIGHT -> key(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
            GeneralCommandType.SELECT -> key(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
            GeneralCommandType.BACK -> key(android.view.KeyEvent.KEYCODE_BACK)
            GeneralCommandType.VOLUME_UP -> volume(AudioManager.ADJUST_RAISE)
            GeneralCommandType.VOLUME_DOWN -> volume(AudioManager.ADJUST_LOWER)
            GeneralCommandType.MUTE -> volume(AudioManager.ADJUST_MUTE)
            GeneralCommandType.UNMUTE -> volume(AudioManager.ADJUST_UNMUTE)
            GeneralCommandType.TOGGLE_MUTE -> volume(AudioManager.ADJUST_TOGGLE_MUTE)
            GeneralCommandType.SET_VOLUME -> args["Volume"]?.toIntOrNull()?.let(::setVolume)
            else -> Log.i(TAG, "ignoring remote command ${cmd.name}")
        }
    }

    private fun key(code: Int) {
        _events.tryEmit(Event.Key(code))
    }

    private val audio get() = context.getSystemService(AudioManager::class.java)

    private fun volume(direction: Int) {
        runCatching { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI) }
    }

    private fun setVolume(percent: Int) {
        runCatching {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (percent.coerceIn(0, 100) * max + 50) / 100, AudioManager.FLAG_SHOW_UI)
        }
    }

    private fun String.toDashed(): String =
        if (length == 32 && '-' !in this) "${substring(0, 8)}-${substring(8, 12)}-${substring(12, 16)}-${substring(16, 20)}-${substring(20)}" else this

    companion object {
        private const val TAG = "ShieldfinRemote"

        val SUPPORTED = listOf(
            GeneralCommandType.DISPLAY_CONTENT,
            GeneralCommandType.DISPLAY_MESSAGE,
            GeneralCommandType.SET_AUDIO_STREAM_INDEX,
            GeneralCommandType.SET_SUBTITLE_STREAM_INDEX,
            GeneralCommandType.CHANNEL_UP,
            GeneralCommandType.CHANNEL_DOWN,
            GeneralCommandType.GO_HOME,
            GeneralCommandType.MOVE_UP,
            GeneralCommandType.MOVE_DOWN,
            GeneralCommandType.MOVE_LEFT,
            GeneralCommandType.MOVE_RIGHT,
            GeneralCommandType.SELECT,
            GeneralCommandType.BACK,
            GeneralCommandType.VOLUME_UP,
            GeneralCommandType.VOLUME_DOWN,
            GeneralCommandType.MUTE,
            GeneralCommandType.UNMUTE,
            GeneralCommandType.TOGGLE_MUTE,
            GeneralCommandType.SET_VOLUME,
            GeneralCommandType.PLAY,
            GeneralCommandType.PLAY_STATE,
        )
    }
}
