package dev.gabeparra.shieldfin.playback

import android.util.Log
import dev.gabeparra.shieldfin.data.msToTicks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.sessionApi
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.PlaybackOrder
import org.jellyfin.sdk.model.api.PlaybackProgressInfo
import org.jellyfin.sdk.model.api.PlaybackStartInfo
import org.jellyfin.sdk.model.api.PlaybackStopInfo
import org.jellyfin.sdk.model.api.RepeatMode
import java.util.UUID

/**
 * Tells the server what's playing, so resume points, watched state and the
 * dashboard stay current. Runs on the app scope so the final "stopped"
 * report survives the player screen closing.
 */
class PlaybackReporter(private val api: ApiClient, private val scope: CoroutineScope) {
    data class Snapshot(
        val itemId: UUID,
        val stream: ResolvedStream,
        val positionMs: Long,
        val paused: Boolean,
        val audioIndex: Int?,
        val subtitleIndex: Int?,
    )

    fun start(s: Snapshot) = send("start") {
        api.sessionApi.reportPlaybackStart(
            PlaybackStartInfo(
                itemId = s.itemId,
                canSeek = true,
                isPaused = s.paused,
                isMuted = false,
                positionTicks = s.positionMs.msToTicks(),
                mediaSourceId = s.stream.source.id,
                playSessionId = s.stream.playSessionId,
                liveStreamId = s.stream.source.liveStreamId,
                playMethod = s.stream.playMethod,
                audioStreamIndex = s.audioIndex,
                subtitleStreamIndex = s.subtitleIndex,
                repeatMode = RepeatMode.REPEAT_NONE,
                playbackOrder = PlaybackOrder.DEFAULT,
            ),
        )
    }

    fun progress(s: Snapshot) = send("progress") {
        api.sessionApi.reportPlaybackProgress(
            PlaybackProgressInfo(
                itemId = s.itemId,
                canSeek = true,
                isPaused = s.paused,
                isMuted = false,
                positionTicks = s.positionMs.msToTicks(),
                mediaSourceId = s.stream.source.id,
                playSessionId = s.stream.playSessionId,
                liveStreamId = s.stream.source.liveStreamId,
                playMethod = s.stream.playMethod,
                audioStreamIndex = s.audioIndex,
                subtitleStreamIndex = s.subtitleIndex,
                repeatMode = RepeatMode.REPEAT_NONE,
                playbackOrder = PlaybackOrder.DEFAULT,
            ),
        )
    }

    fun stop(s: Snapshot, failed: Boolean = false) = send("stop") {
        api.sessionApi.reportPlaybackStopped(
            PlaybackStopInfo(
                itemId = s.itemId,
                positionTicks = s.positionMs.msToTicks(),
                mediaSourceId = s.stream.source.id,
                playSessionId = s.stream.playSessionId,
                liveStreamId = s.stream.source.liveStreamId,
                failed = failed,
            ),
        )
    }

    private fun send(what: String, call: suspend () -> Unit) {
        scope.launch {
            runCatching { call() }.onFailure { Log.w("Shieldfin", "playback $what report failed", it) }
        }
    }

    companion object {
        fun methodLabel(method: PlayMethod) = when (method) {
            PlayMethod.DIRECT_PLAY -> "Direct play"
            PlayMethod.DIRECT_STREAM -> "Direct stream (remux)"
            PlayMethod.TRANSCODE -> "Transcode"
        }
    }
}
