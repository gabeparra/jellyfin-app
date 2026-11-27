package dev.gabeparra.shieldfin.data

import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageFormat
import org.jellyfin.sdk.model.api.ImageType
import java.util.UUID

/** An image the server can render at any size, plus its BlurHash for an instant placeholder. */
data class ImageRef(val itemId: UUID, val type: ImageType, val tag: String, val blurHash: String?)

/**
 * Picks which of an item's images (or its series') to show, and builds URLs
 * sized to the card so the server never sends more pixels than are drawn.
 */
object Images {
    fun poster(item: BaseItemDto): ImageRef? = when {
        item.type == BaseItemKind.EPISODE && item.seriesId != null && item.seriesPrimaryImageTag != null ->
            ImageRef(item.seriesId!!, ImageType.PRIMARY, item.seriesPrimaryImageTag!!, null)
        else -> own(item, ImageType.PRIMARY)
    }

    /** 16:9 artwork: an episode's still, a movie's thumb, else a backdrop. */
    fun landscape(item: BaseItemDto): ImageRef? = when (item.type) {
        BaseItemKind.EPISODE -> own(item, ImageType.PRIMARY) ?: parentThumb(item) ?: backdrop(item)
        BaseItemKind.PROGRAM -> own(item, ImageType.THUMB) ?: own(item, ImageType.PRIMARY) ?: channelLogo(item)
        BaseItemKind.TV_CHANNEL -> own(item, ImageType.PRIMARY)
        else -> own(item, ImageType.THUMB) ?: backdrop(item) ?: parentThumb(item)
    }

    fun backdrop(item: BaseItemDto): ImageRef? {
        item.backdropImageTags?.firstOrNull()?.let { tag ->
            return ImageRef(item.id, ImageType.BACKDROP, tag, blurHash(item, ImageType.BACKDROP, tag))
        }
        val parentId = item.parentBackdropItemId ?: return null
        val tag = item.parentBackdropImageTags?.firstOrNull() ?: return null
        return ImageRef(parentId, ImageType.BACKDROP, tag, blurHash(item, ImageType.BACKDROP, tag))
    }

    fun logo(item: BaseItemDto): ImageRef? =
        own(item, ImageType.LOGO) ?: item.parentLogoItemId?.let { id ->
            item.parentLogoImageTag?.let { ImageRef(id, ImageType.LOGO, it, null) }
        }

    private fun channelLogo(item: BaseItemDto): ImageRef? {
        val id = item.channelId ?: return null
        val tag = item.channelPrimaryImageTag ?: return null
        return ImageRef(id, ImageType.PRIMARY, tag, null)
    }

    private fun parentThumb(item: BaseItemDto): ImageRef? {
        val id = item.parentThumbItemId ?: return null
        val tag = item.parentThumbImageTag ?: return null
        return ImageRef(id, ImageType.THUMB, tag, null)
    }

    private fun own(item: BaseItemDto, type: ImageType): ImageRef? {
        val tag = item.imageTags?.get(type) ?: return null
        return ImageRef(item.id, type, tag, blurHash(item, type, tag))
    }

    private fun blurHash(item: BaseItemDto, type: ImageType, tag: String): String? =
        item.imageBlurHashes?.get(type)?.get(tag)

    /** URL for [ref] filling exactly [width]x[height] pixels (cropped to fit), or scaled to [width] if no height. */
    fun url(api: ApiClient, ref: ImageRef, width: Int, height: Int? = null): String =
        if (height != null) {
            api.imageApi.getItemImageUrl(
                itemId = ref.itemId,
                imageType = ref.type,
                fillWidth = width,
                fillHeight = height,
                quality = 90,
                tag = ref.tag,
                format = ImageFormat.WEBP,
            )
        } else {
            api.imageApi.getItemImageUrl(
                itemId = ref.itemId,
                imageType = ref.type,
                maxWidth = width,
                quality = 90,
                tag = ref.tag,
                format = if (ref.type == ImageType.LOGO) ImageFormat.PNG else ImageFormat.WEBP,
            )
        }

    fun personUrl(api: ApiClient, personId: UUID, tag: String, size: Int): String =
        api.imageApi.getItemImageUrl(
            itemId = personId,
            imageType = ImageType.PRIMARY,
            fillWidth = size,
            fillHeight = size,
            quality = 90,
            tag = tag,
            format = ImageFormat.WEBP,
        )

    fun userUrl(api: ApiClient, userId: UUID, tag: String?): String =
        api.imageApi.getUserImageUrl(userId = userId, tag = tag)
}
