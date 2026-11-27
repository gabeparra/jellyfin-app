package dev.gabeparra.shieldfin.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.gabeparra.shieldfin.data.Images
import dev.gabeparra.shieldfin.data.metaLine
import dev.gabeparra.shieldfin.ui.theme.Palette
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind

/**
 * The item's backdrop across the top right of the screen, fading into the
 * background toward the left and bottom so text and rows stay legible.
 * Crossfades when [item] changes.
 */
@Composable
fun Backdrop(item: BaseItemDto?, modifier: Modifier = Modifier, dim: Float = 0f) {
    Box(modifier.fillMaxSize().background(Palette.Background)) {
        AnimatedContent(
            targetState = item?.let { Images.backdrop(it) },
            transitionSpec = { fadeIn(tween(400)) togetherWith fadeOut(tween(400)) },
            contentKey = { it?.tag },
            label = "backdrop",
            modifier = Modifier.align(Alignment.TopEnd).fillMaxWidth(0.78f).fillMaxHeight(0.82f),
        ) { image ->
            Box(Modifier.fillMaxSize()) {
                if (image != null) {
                    Artwork(image, Modifier.fillMaxSize(), crop = false, contentScale = ContentScale.Crop)
                }
            }
        }
        // Left and bottom fades, plus an optional overall dim.
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(
                    0.0f to Palette.Background,
                    0.30f to Palette.Background.copy(alpha = 0.92f),
                    0.55f to Palette.Background.copy(alpha = 0.35f),
                    1.0f to Color.Transparent,
                ),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.45f to Palette.Background.copy(alpha = 0.25f),
                    0.80f to Palette.Background,
                ),
            ),
        )
        if (dim > 0f) Box(Modifier.fillMaxSize().background(Palette.Background.copy(alpha = dim)))
    }
}

/** Logo (or title), metadata line, genres and overview for [item]. */
@Composable
fun HeroInfo(
    item: BaseItemDto?,
    modifier: Modifier = Modifier,
    overviewLines: Int = 3,
    logoHeight: Dp = 72.dp,
) {
    AnimatedContent(
        targetState = item,
        transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) },
        contentKey = { it?.id },
        label = "hero",
        modifier = modifier,
    ) { current ->
        if (current == null) return@AnimatedContent
        Column(Modifier.widthIn(max = 520.dp)) {
            TitleOrLogo(current, logoHeight)
            val meta = current.metaLine()
            if (meta.isNotEmpty()) MetaLine(meta, Modifier.padding(top = 12.dp))
            val genres = current.genres.orEmpty().take(3)
            if (genres.isNotEmpty() && current.type != BaseItemKind.EPISODE) {
                Text(
                    genres.joinToString("  ·  "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.TextFaint,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            current.overview?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Palette.TextMuted,
                    maxLines = overviewLines,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

/** The clear-logo if the item (or its series) has one, else the title in large type. */
@Composable
fun TitleOrLogo(item: BaseItemDto, logoHeight: Dp = 72.dp) {
    val logo = Images.logo(item)
    val title = if (item.type == BaseItemKind.EPISODE) item.seriesName ?: item.name.orEmpty() else item.name.orEmpty()
    if (logo != null) {
        Box(Modifier.height(logoHeight).widthIn(max = 340.dp)) {
            Artwork(
                logo,
                Modifier.heightIn(max = logoHeight).fillMaxHeight(),
                crop = false,
                contentScale = ContentScale.Fit,
                showPlaceholder = false,
                alignment = Alignment.CenterStart,
            )
        }
    } else {
        Text(
            title,
            style = MaterialTheme.typography.displaySmall,
            color = Palette.Text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (item.type == BaseItemKind.EPISODE && item.name != null) {
        Text(
            item.name!!,
            style = MaterialTheme.typography.headlineSmall,
            color = Palette.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
