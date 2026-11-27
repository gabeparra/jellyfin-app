package dev.gabeparra.shieldfin.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.ImageRef
import dev.gabeparra.shieldfin.data.Images
import dev.gabeparra.shieldfin.ui.theme.Palette
import kotlin.math.roundToInt

/**
 * A server image sized to exactly the pixels it occupies, with its BlurHash
 * drawn underneath until it arrives.
 *
 * @param crop true to request an image cropped to this box's aspect ratio (cards);
 *   false to scale it to the box's width and keep its own aspect (backdrops, logos).
 */
@Composable
fun Artwork(
    image: ImageRef?,
    modifier: Modifier = Modifier,
    crop: Boolean = true,
    contentScale: ContentScale = ContentScale.Crop,
    showPlaceholder: Boolean = true,
    alignment: Alignment = Alignment.Center,
) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        // Round sizes up to steps of 40px so near-identical cards share cache entries.
        val w = with(density) { maxWidth.toPx() }.roundUp()
        val h = with(density) { maxHeight.toPx() }.takeIf { it.isFinite() && it > 0 }?.roundUp()
        if (image == null) {
            if (showPlaceholder) Box(Modifier.fillMaxSize().background(Palette.SurfaceHigh))
            return@BoxWithConstraints
        }
        val blur = remember(image.blurHash) { image.blurHash?.let { BlurHash.bitmap(it)?.asImageBitmap() } }
        if (showPlaceholder) {
            if (blur != null) {
                Image(blur, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            } else {
                Box(Modifier.fillMaxSize().background(Palette.SurfaceHigh))
            }
        }
        val context = LocalContext.current
        val session = context.appContainer.sessions.current ?: return@BoxWithConstraints
        val url = remember(image, w, h, crop) {
            Images.url(session.api, image, width = w, height = if (crop) h else null)
        }
        AsyncImage(
            model = remember(url) { ImageRequest.Builder(context).data(url).build() },
            contentDescription = null,
            contentScale = contentScale,
            alignment = alignment,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private fun Float.roundUp(step: Int = 40): Int = ((this / step).roundToInt().coerceAtLeast(1)) * step
