package dev.gabeparra.shieldfin.playback

import dev.gabeparra.shieldfin.data.toDashedUuid
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.trickPlayApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.TrickplayInfoDto
import java.util.UUID
import kotlin.math.abs

/** Where one seek thumbnail sits inside a trickplay tile sheet. */
data class TrickplayFrame(val url: String, val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * The server's trickplay thumbnails (Jellyfin 10.9+): sheets of tileWidth x
 * tileHeight thumbnails, one every [TrickplayInfoDto.interval] ms.
 */
class Trickplay(private val api: ApiClient, private val itemId: UUID, private val mediaSourceId: String?, val info: TrickplayInfoDto) {
    fun frameAt(positionMs: Long): TrickplayFrame? {
        if (info.interval <= 0 || info.thumbnailCount <= 0) return null
        val thumb = (positionMs / info.interval).toInt().coerceIn(0, info.thumbnailCount - 1)
        val perSheet = info.tileWidth * info.tileHeight
        val sheet = thumb / perSheet
        val offset = thumb % perSheet
        return TrickplayFrame(
            url = api.trickPlayApi.getTrickplayTileImageUrl(
                itemId = itemId,
                width = info.width,
                index = sheet,
                mediaSourceId = mediaSourceId?.let { runCatching { UUID.fromString(it.toDashedUuid()) }.getOrNull() },
            ),
            x = (offset % info.tileWidth) * info.width,
            y = (offset / info.tileWidth) * info.height,
            width = info.width,
            height = info.height,
        )
    }

    companion object {
        /** The resolution closest to 320px wide (the server's default), if the item has any. */
        fun of(api: ApiClient, item: BaseItemDto, mediaSourceId: String?): Trickplay? {
            val byWidth = item.trickplay?.let { all -> mediaSourceId?.let { all[it] } ?: all.values.firstOrNull() } ?: return null
            val info = byWidth.values.minByOrNull { abs(it.width - 320) } ?: return null
            return Trickplay(api, item.id, mediaSourceId, info)
        }
    }
}
