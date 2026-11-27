package dev.gabeparra.shieldfin.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.SubtitleDeliveryMethod

/** How a track change can be applied: instantly in the player, or only by asking the server for a new stream. */
enum class SwitchKind { Local, NeedsNewStream, Unavailable }

/**
 * Maps Jellyfin's stream indexes to ExoPlayer's track groups. Embedded
 * tracks line up by order within their type (both follow the file's order);
 * side-loaded subtitles carry an id we gave them.
 */
@OptIn(UnstableApi::class)
object TrackMapper {
    fun audioSwitch(stream: ResolvedStream, index: Int): SwitchKind = when {
        !stream.isDirectPlay -> SwitchKind.NeedsNewStream
        stream.audioStreams.any { it.index == index && !it.isExternal } -> SwitchKind.Local
        else -> SwitchKind.NeedsNewStream
    }

    fun subtitleSwitch(stream: ResolvedStream, index: Int): SwitchKind {
        if (index < 0) return SwitchKind.Local
        val sub = stream.subtitleStreams.firstOrNull { it.index == index } ?: return SwitchKind.Unavailable
        return when (sub.deliveryMethod) {
            SubtitleDeliveryMethod.EXTERNAL -> SwitchKind.Local
            SubtitleDeliveryMethod.EMBED, SubtitleDeliveryMethod.HLS -> SwitchKind.Local
            // Burned in, or not offered for this stream yet: ask the server again with it selected.
            else -> SwitchKind.NeedsNewStream
        }
    }

    fun selectAudio(player: Player, stream: ResolvedStream, index: Int?): Boolean {
        if (index == null) return false
        val embedded = stream.audioStreams.filterNot { it.isExternal }
        val ordinal = embedded.indexOfFirst { it.index == index }
        if (ordinal < 0) return false
        val group = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }.getOrNull(ordinal) ?: return false
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
            .build()
        return true
    }

    fun selectSubtitle(player: Player, stream: ResolvedStream, index: Int?): Boolean {
        val params = player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (index == null || index < 0) {
            player.trackSelectionParameters = params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            return true
        }
        val sub = stream.subtitleStreams.firstOrNull { it.index == index } ?: return false
        val textGroups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        val group: Tracks.Group? = when (sub.deliveryMethod) {
            SubtitleDeliveryMethod.EXTERNAL -> textGroups.firstOrNull { g ->
                (0 until g.length).any { TrackMapper.idMatches(g, it, index) }
            }
            SubtitleDeliveryMethod.EMBED, SubtitleDeliveryMethod.HLS -> {
                val embedded = stream.subtitleStreams.filter {
                    it.deliveryMethod == SubtitleDeliveryMethod.EMBED || it.deliveryMethod == SubtitleDeliveryMethod.HLS
                }
                val ordinal = embedded.indexOf(sub)
                textGroups.filterNot { g -> (0 until g.length).any { TrackIds.isExternal(g.getTrackFormat(it).id) } }
                    .getOrNull(ordinal)
            }
            else -> null
        }
        if (group == null) return false
        player.trackSelectionParameters = params
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .addOverride(TrackSelectionOverride(group.mediaTrackGroup, 0))
            .build()
        return true
    }

    private fun idMatches(group: Tracks.Group, track: Int, index: Int) =
        TrackIds.matchesExternal(group.getTrackFormat(track).id, index)

    /** "English · TrueHD 7.1 · Default" style labels, from what the server knows about the stream. */
    fun label(stream: MediaStream): String = stream.displayTitle ?: listOfNotNull(
        stream.language?.uppercase(),
        stream.codec?.uppercase(),
        stream.title,
    ).joinToString(" · ").ifEmpty { "Track ${stream.index}" }

    fun isText(stream: MediaStream) = stream.type == MediaStreamType.SUBTITLE && stream.isTextSubtitleStream == true
}
