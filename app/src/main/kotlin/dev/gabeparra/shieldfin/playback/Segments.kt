package dev.gabeparra.shieldfin.playback

import dev.gabeparra.shieldfin.data.SegmentAction
import dev.gabeparra.shieldfin.data.Settings
import dev.gabeparra.shieldfin.data.ticksToMs
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.mediaSegmentApi
import org.jellyfin.sdk.model.api.MediaSegmentType
import java.util.UUID

/** An intro, recap, credits or preview span the server detected (Jellyfin 10.10+ media segments). */
data class Segment(val type: MediaSegmentType, val startMs: Long, val endMs: Long) {
    val durationMs get() = endMs - startMs

    val label: String
        get() = when (type) {
            MediaSegmentType.INTRO -> "Skip intro"
            MediaSegmentType.OUTRO -> "Skip credits"
            MediaSegmentType.RECAP -> "Skip recap"
            MediaSegmentType.PREVIEW -> "Skip preview"
            MediaSegmentType.COMMERCIAL -> "Skip ad"
            else -> "Skip"
        }

    fun contains(positionMs: Long) = positionMs in startMs until endMs
}

object Segments {
    private val supported = listOf(
        MediaSegmentType.INTRO,
        MediaSegmentType.OUTRO,
        MediaSegmentType.RECAP,
        MediaSegmentType.PREVIEW,
        MediaSegmentType.COMMERCIAL,
    )

    suspend fun load(api: ApiClient, itemId: UUID): List<Segment> = runCatching {
        api.mediaSegmentApi.getItemSegments(itemId = itemId, includeSegmentTypes = supported).content.items
            .map { Segment(it.type, it.startTicks.ticksToMs(), it.endTicks.ticksToMs()) }
            .filter { it.durationMs >= 1_000 }
            .sortedBy { it.startMs }
    }.getOrDefault(emptyList())

    fun action(segment: Segment, settings: Settings): SegmentAction {
        val action = when (segment.type) {
            MediaSegmentType.INTRO -> settings.introAction
            MediaSegmentType.OUTRO -> settings.creditsAction
            MediaSegmentType.RECAP -> settings.recapAction
            MediaSegmentType.PREVIEW -> settings.previewAction
            MediaSegmentType.COMMERCIAL -> settings.introAction
            else -> SegmentAction.Off
        }
        // A button that would vanish before it could be pressed isn't worth showing.
        return if (action == SegmentAction.AskToSkip && segment.durationMs < 3_000) SegmentAction.Off else action
    }
}
