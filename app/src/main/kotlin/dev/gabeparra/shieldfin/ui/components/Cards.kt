package dev.gabeparra.shieldfin.ui.components

import org.jellyfin.sdk.model.api.BaseItemKind

import androidx.compose.ui.layout.ContentScale

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.gabeparra.shieldfin.data.Images
import dev.gabeparra.shieldfin.data.cardSubtitle
import dev.gabeparra.shieldfin.data.cardTitle
import dev.gabeparra.shieldfin.data.isPlayed
import dev.gabeparra.shieldfin.data.progress
import dev.gabeparra.shieldfin.data.unplayedCount
import dev.gabeparra.shieldfin.ui.theme.Palette
import org.jellyfin.sdk.model.api.BaseItemDto

val PosterWidth = 132.dp
val LandscapeWidth = 236.dp
private val CardShape = RoundedCornerShape(6.dp)

@Composable
private fun FocusCard(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    onFocused: () -> Unit,
    interaction: MutableInteractionSource,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Card(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.onFocusChanged { if (it.isFocused) onFocused() },
        shape = CardDefaults.shape(CardShape),
        scale = CardDefaults.scale(focusedScale = 1.08f),
        border = CardDefaults.border(
            focusedBorder = Border(BorderStroke(2.5.dp, Palette.Focus), shape = CardShape),
        ),
        colors = CardDefaults.colors(containerColor = Palette.SurfaceHigh),
        interactionSource = interaction,
    ) { content() }
}

/** 2:3 poster with title and year underneath. */
@Composable
fun PosterCard(
    item: BaseItemDto,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = PosterWidth,
    onFocused: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    showText: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // Unspecified width: fill the cell (grids).
    Column(if (width.isSpecified) modifier.width(width) else modifier.fillMaxWidth()) {
        FocusCard(onClick, onLongClick, onFocused, interaction, Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            Box(Modifier.fillMaxSize()) {
                Artwork(Images.poster(item), Modifier.fillMaxSize())
                Badges(item, Modifier.align(Alignment.TopEnd).padding(6.dp))
                item.progress?.let { ProgressBar(it, Modifier.align(Alignment.BottomCenter)) }
            }
        }
        if (showText) CardText(item.cardTitle, item.cardSubtitle, focused)
    }
}

/** 16:9 still or thumb with title underneath; used for episodes and Continue Watching. */
@Composable
fun LandscapeCard(
    item: BaseItemDto,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = LandscapeWidth,
    onFocused: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    title: String = item.cardTitle,
    subtitle: String? = item.cardSubtitle,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(modifier.width(width)) {
        FocusCard(onClick, onLongClick, onFocused, interaction, Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            Box(Modifier.fillMaxSize()) {
                val art = Images.landscape(item)
                if (art != null && art.itemId != item.id && (item.type == BaseItemKind.PROGRAM)) {
                    // Only the channel's logo: show it whole on a plain card instead of cropping it.
                    Box(Modifier.fillMaxSize().background(Palette.SurfaceHigh).padding(horizontal = 40.dp, vertical = 24.dp)) {
                        Artwork(art, Modifier.fillMaxSize(), crop = false, contentScale = ContentScale.Fit, showPlaceholder = false)
                    }
                } else {
                    Artwork(art, Modifier.fillMaxSize())
                }
                Badges(item, Modifier.align(Alignment.TopEnd).padding(6.dp))
                item.progress?.let { ProgressBar(it, Modifier.align(Alignment.BottomCenter)) }
            }
        }
        CardText(title, subtitle, focused)
    }
}

@Composable
private fun CardText(title: String, subtitle: String?, focused: Boolean) {
    Column(Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = if (focused) Palette.Text else Palette.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Watched check or unwatched-episode count in the corner of a card. */
@Composable
private fun Badges(item: BaseItemDto, modifier: Modifier = Modifier) {
    val count = item.unplayedCount
    when {
        item.isPlayed -> Box(
            modifier.size(20.dp).clip(CircleShape).background(Palette.Violet),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Check, contentDescription = "Watched", tint = Color.White, modifier = Modifier.size(14.dp))
        }
        count != null -> Box(
            modifier.clip(RoundedCornerShape(10.dp)).background(Palette.Violet).padding(horizontal = 7.dp, vertical = 1.dp),
        ) {
            Text("$count", style = MaterialTheme.typography.labelMedium, color = Color.White)
        }
    }
}

@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier, height: Dp = 4.dp) {
    Box(modifier.fillMaxWidth().height(height).background(Color.Black.copy(alpha = 0.55f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height).background(Palette.Accent))
    }
}

/** Height a row's heading takes above its cards; lists pin rows so it stays visible. */
val RowHeading = 36.dp

/** A row's heading. */
@Composable
fun RowTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        color = Palette.Text,
        modifier = modifier.padding(bottom = 10.dp),
    )
}

/** Dots between the parts of a metadata line. */
@Composable
fun MetaLine(parts: List<String>, modifier: Modifier = Modifier, color: Color = Palette.TextMuted) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        parts.forEachIndexed { i, part ->
            if (i > 0) Box(Modifier.size(3.dp).clip(CircleShape).background(Palette.TextFaint))
            Text(part, style = MaterialTheme.typography.titleSmall, color = color, maxLines = 1)
        }
    }
}

/** A dark gradient used to keep text legible over artwork. */
fun scrim(vararg stops: Pair<Float, Color>) = Brush.verticalGradient(colorStops = stops)

@Composable
fun Gap(size: Dp) = Spacer(Modifier.size(size))
