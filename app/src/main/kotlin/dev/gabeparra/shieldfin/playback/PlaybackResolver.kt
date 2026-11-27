package dev.gabeparra.shieldfin.playback

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import dev.gabeparra.shieldfin.data.Prefs
import dev.gabeparra.shieldfin.data.SessionManager
import dev.gabeparra.shieldfin.data.msToTicks
import org.jellyfin.sdk.api.client.extensions.mediaInfoApi
import org.jellyfin.sdk.api.client.extensions.videoApi
import org.jellyfin.sdk.model.api.MediaProtocol
import org.jellyfin.sdk.model.api.MediaSourceInfo
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamProtocol
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.PlaybackInfoDto
import org.jellyfin.sdk.model.api.SubtitleDeliveryMethod
import java.util.UUID

data class StreamRequest(
    val itemId: UUID,
    val startPositionMs: Long = 0,
    val mediaSourceId: String? = null,
    /** Jellyfin stream index; null lets the server pick from the user's language preferences. */
    val audioStreamIndex: Int? = null,
    /** Jellyfin stream index, -1 for off; null lets the server pick. */
    val subtitleStreamIndex: Int? = null,
    val allowDirectPlay: Boolean = true,
    val allowDirectStream: Boolean = true,
)

/** A stream the server agreed to, ready to hand to ExoPlayer. */
data class ResolvedStream(
    val request: StreamRequest,
    val source: MediaSourceInfo,
    val playSessionId: String?,
    val playMethod: PlayMethod,
    val mediaItem: MediaItem,
    val audioStreamIndex: Int?,
    val subtitleStreamIndex: Int?,
    /** Why the server isn't sending the original file, from the transcode URL ("AudioCodecNotSupported", ...). */
    val transcodeReasons: List<String>,
) {
    val streams: List<MediaStream> get() = source.mediaStreams.orEmpty()
    val videoStream: MediaStream? get() = streams.firstOrNull { it.type == MediaStreamType.VIDEO }
    val audioStreams: List<MediaStream> get() = streams.filter { it.type == MediaStreamType.AUDIO }
    val subtitleStreams: List<MediaStream> get() = streams.filter { it.type == MediaStreamType.SUBTITLE }
    val isDirectPlay get() = playMethod == PlayMethod.DIRECT_PLAY
}

class PlaybackException(message: String) : Exception(message)

/**
 * A live channel whose stream is HLS from somewhere other than the Jellyfin server:
 * returns that URL, which the Shield can play itself (see [PlaybackResolver.resolve]).
 */
fun providerHlsUrl(source: MediaSourceInfo, serverBase: String): String? {
    val path = source.path.orEmpty()
    val isHls = source.container.equals("hls", ignoreCase = true) || ".m3u8" in path
    val external = path.startsWith("http") && (serverBase.isEmpty() || !path.startsWith(serverBase))
    return path.takeIf { source.isInfiniteStream == true && source.protocol == MediaProtocol.HTTP && isHls && external }
}

class PlaybackResolver(
    private val sessions: SessionManager,
    private val prefs: Prefs,
    private val capabilities: DeviceCapabilities,
) {
    private val playbackCaps by lazy { DeviceProfileFactory.capabilitiesOf(capabilities) }

    @OptIn(UnstableApi::class)
    suspend fun resolve(request: StreamRequest): ResolvedStream {
        val session = sessions.requireSession()
        val api = session.api
        val profile = DeviceProfileFactory.build(playbackCaps, prefs.current())
        val response = api.mediaInfoApi.getPostedPlaybackInfo(
            itemId = request.itemId,
            data = PlaybackInfoDto(
                userId = session.userId,
                maxStreamingBitrate = profile.maxStreamingBitrate,
                startTimeTicks = request.startPositionMs.msToTicks(),
                audioStreamIndex = request.audioStreamIndex,
                subtitleStreamIndex = request.subtitleStreamIndex,
                mediaSourceId = request.mediaSourceId,
                deviceProfile = profile,
                enableDirectPlay = request.allowDirectPlay,
                enableDirectStream = request.allowDirectStream,
                enableTranscoding = true,
                allowVideoStreamCopy = true,
                allowAudioStreamCopy = true,
                autoOpenLiveStream = true,
                alwaysBurnInSubtitleWhenTranscoding = false,
            ),
        ).content
        response.errorCode?.let { throw PlaybackException("The server can't play this: $it") }
        val source = response.mediaSources.firstOrNull { request.mediaSourceId == null || it.id == request.mediaSourceId }
            ?: response.mediaSources.firstOrNull()
            ?: throw PlaybackException("The server returned no playable version of this item")

        // Live HLS from an internet provider (most IPTV lists): the server can't relay HLS, so it
        // would run the channel through ffmpeg. The Shield plays HLS itself, so it fetches the
        // provider's stream directly; if that fails, the usual fallback asks the server instead.
        val providerUrl = providerHlsUrl(source, api.baseUrl.orEmpty())
        val fromProvider = request.allowDirectPlay && !source.supportsDirectPlay && providerUrl != null

        val (method, url) = when {
            fromProvider -> PlayMethod.DIRECT_PLAY to providerUrl!!
            request.allowDirectPlay && source.supportsDirectPlay -> PlayMethod.DIRECT_PLAY to api.videoApi.getVideoStreamUrl(
                itemId = request.itemId,
                container = source.container,
                static = true,
                mediaSourceId = source.id,
                tag = source.eTag,
                playSessionId = response.playSessionId,
                liveStreamId = source.liveStreamId,
            )
            source.transcodingUrl != null -> {
                val m = if (source.supportsDirectStream && request.allowDirectStream) PlayMethod.DIRECT_STREAM else PlayMethod.TRANSCODE
                m to api.createUrl(source.transcodingUrl!!, ignorePathParameters = true)
            }
            else -> throw PlaybackException("This item can't be played or transcoded")
        }

        val audioIndex = request.audioStreamIndex ?: source.defaultAudioStreamIndex
        val subtitleIndex = request.subtitleStreamIndex ?: source.defaultSubtitleStreamIndex ?: -1
        val externalSubs = source.mediaStreams.orEmpty()
            .filter { it.type == MediaStreamType.SUBTITLE && it.deliveryMethod == SubtitleDeliveryMethod.EXTERNAL && it.deliveryUrl != null }
            .map { stream ->
                var flags = 0
                if (stream.isDefault) flags = flags or C.SELECTION_FLAG_DEFAULT
                if (stream.isForced) flags = flags or C.SELECTION_FLAG_FORCED
                MediaItem.SubtitleConfiguration.Builder(api.createUrl(stream.deliveryUrl!!, ignorePathParameters = true).toUri())
                    .setId(TrackIds.external(stream.index))
                    .setMimeType(subtitleMime(stream))
                    .setLanguage(stream.language)
                    .setLabel(stream.displayTitle)
                    .setSelectionFlags(flags)
                    .build()
            }

        val hls = fromProvider || (method != PlayMethod.DIRECT_PLAY && source.transcodingSubProtocol == MediaStreamProtocol.HLS)
        val mediaItem = MediaItem.Builder()
            .setUri(url)
            .setMediaId(request.itemId.toString())
            .apply { if (hls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .setSubtitleConfigurations(externalSubs)
            .build()

        return ResolvedStream(
            request = request,
            source = source,
            playSessionId = response.playSessionId,
            playMethod = method,
            mediaItem = mediaItem,
            audioStreamIndex = audioIndex,
            subtitleStreamIndex = subtitleIndex,
            transcodeReasons = if (method == PlayMethod.DIRECT_PLAY) emptyList() else source.transcodingUrl?.toUri()?.getQueryParameter("TranscodeReasons")
                ?.split(',')?.filter { it.isNotBlank() }.orEmpty(),
        )
    }

    @OptIn(UnstableApi::class)
    private fun subtitleMime(stream: MediaStream): String {
        val ext = stream.deliveryUrl?.substringBefore('?')?.substringAfterLast('.', "")?.lowercase()
        return when (ext?.ifEmpty { null } ?: stream.codec?.lowercase()) {
            "srt", "subrip" -> MimeTypes.APPLICATION_SUBRIP
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "vtt", "webvtt" -> MimeTypes.TEXT_VTT
            "ttml" -> MimeTypes.APPLICATION_TTML
            "pgs", "pgssub", "sup" -> MimeTypes.APPLICATION_PGS
            else -> MimeTypes.APPLICATION_SUBRIP
        }
    }
}

/** Ids we give side-loaded subtitle tracks so they can be found again in ExoPlayer's track list. */
object TrackIds {
    private const val PREFIX = "jfsub-"
    fun external(index: Int) = "$PREFIX$index"
    fun isExternal(id: String?) = id != null && (id.startsWith(PREFIX) || id.contains(":$PREFIX"))
    fun matchesExternal(id: String?, index: Int) = id != null && (id == external(index) || id.endsWith(":${external(index)}"))
}
