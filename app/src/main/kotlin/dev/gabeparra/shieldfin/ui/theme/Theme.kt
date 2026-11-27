package dev.gabeparra.shieldfin.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme
import dev.gabeparra.shieldfin.R

object Palette {
    val Background = Color(0xFF07090E)
    val Surface = Color(0xFF121621)
    val SurfaceHigh = Color(0xFF1B2030)
    val SurfaceHighest = Color(0xFF262D40)
    val Text = Color(0xFFF1F3F8)
    val TextMuted = Color(0xFFA9B0C2)
    val TextFaint = Color(0xFF6E7589)
    val Violet = Color(0xFF7B5CFF)
    val VioletBright = Color(0xFFA08BFF)
    val Cyan = Color(0xFF00C2FF)
    val Focus = Color(0xFFFFFFFF)
    val Danger = Color(0xFFFF5C6C)
    val Success = Color(0xFF3DDC97)
    val Warning = Color(0xFFFFC857)

    val Accent = Brush.horizontalGradient(listOf(Violet, Cyan))
}

/** Screen-edge padding: TV overscan-safe margins (48dp sides, 27dp top/bottom on a 960x540dp screen). */
object Insets {
    val Horizontal = 48.dp
    val Vertical = 27.dp
}

val PlexSans = FontFamily(
    Font(R.font.plex_sans_regular, FontWeight.Normal),
    Font(R.font.plex_sans_medium, FontWeight.Medium),
    Font(R.font.plex_sans_semibold, FontWeight.SemiBold),
    Font(R.font.plex_sans_bold, FontWeight.Bold),
)

private fun style(size: Int, weight: FontWeight, line: Int, tracking: Float = 0f) = TextStyle(
    fontFamily = PlexSans,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
)

// Sizes are for a 960x540dp TV canvas viewed from across a room.
private val typography = Typography(
    displayLarge = style(48, FontWeight.Bold, 56, -0.5f),
    displayMedium = style(40, FontWeight.Bold, 48, -0.25f),
    displaySmall = style(32, FontWeight.Bold, 40),
    headlineLarge = style(28, FontWeight.SemiBold, 36),
    headlineMedium = style(24, FontWeight.SemiBold, 32),
    headlineSmall = style(20, FontWeight.SemiBold, 28),
    titleLarge = style(18, FontWeight.SemiBold, 24),
    titleMedium = style(15, FontWeight.Medium, 20),
    titleSmall = style(13, FontWeight.Medium, 18),
    bodyLarge = style(15, FontWeight.Normal, 22),
    bodyMedium = style(13, FontWeight.Normal, 19),
    bodySmall = style(11, FontWeight.Normal, 16),
    labelLarge = style(13, FontWeight.Medium, 18, 0.1f),
    labelMedium = style(11, FontWeight.Medium, 16, 0.25f),
    labelSmall = style(10, FontWeight.Medium, 14, 0.4f),
)

private val colors = darkColorScheme(
    primary = Palette.Violet,
    onPrimary = Color.White,
    primaryContainer = Palette.Violet,
    onPrimaryContainer = Color.White,
    secondary = Palette.Cyan,
    onSecondary = Color.Black,
    background = Palette.Background,
    onBackground = Palette.Text,
    surface = Palette.Surface,
    onSurface = Palette.Text,
    surfaceVariant = Palette.SurfaceHigh,
    onSurfaceVariant = Palette.TextMuted,
    inverseSurface = Palette.Text,
    inverseOnSurface = Palette.Background,
    error = Palette.Danger,
    onError = Color.White,
    border = Palette.Focus,
    borderVariant = Palette.SurfaceHighest,
)

@Composable
fun ShieldfinTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
