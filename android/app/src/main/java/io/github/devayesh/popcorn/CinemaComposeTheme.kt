package io.github.devayesh.popcorn

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Android-only editorial roles. PopcornTokens.kt remains generated from macOS and
 * unmodified. Keep literal brand red separate from the filled control color.
 */
@Immutable
internal data class CinemaColors(
    val background: Color,
    val surface: Color,
    val elevated: Color,
    val selected: Color,
    val text: Color,
    val secondary: Color,
    val brandRed: Color,
    val divider: Color,
    val success: Color,
    val warning: Color,
    val action: Color,
    val accentContent: Color,
    val disabledContent: Color,
    val error: Color,
) {
    val onPrimary: Color get() = Color.White
}

internal object CinemaComposeTokens {
    val dark = CinemaColors(
        background = Color(0xFF0C0C0E), surface = Color(0xFF17171A),
        elevated = Color(0xFF222226), selected = Color(0xFF2B2B31),
        text = Color(0xFFF8F8FA), secondary = Color(0xFFA6A6B0),
        brandRed = Color(0xFFF04450), divider = Color(0xFF2B2B30),
        success = Color(0xFF73D5A0), warning = Color(0xFFF5C35A),
        action = Color(0xFFBF283B), accentContent = Color(0xFFFF7E89),
        disabledContent = Color(0xFF878791), error = Color(0xFFFF9DA3),
    )
    val light = CinemaColors(
        background = Color(0xFFFAFAFB), surface = Color(0xFFFFFFFF),
        elevated = Color(0xFFF0F0F3), selected = Color(0xFFE9E9EE),
        text = Color(0xFF121216), secondary = Color(0xFF666671),
        brandRed = Color(0xFFC91F32), divider = Color(0xFFE8E8EC),
        success = Color(0xFF126B43), warning = Color(0xFF895C00),
        action = Color(0xFFC91F32), accentContent = Color(0xFFA31329),
        disabledContent = Color(0xFF75757F), error = Color(0xFFB51E32),
    )
}

internal val LocalCinemaColors = staticCompositionLocalOf { CinemaComposeTokens.dark }

/** Until screen migrations finish, native details and Settings share the Android roles. */
internal fun cinemaViewPalette(dark: Boolean): Palette {
    val c = if (dark) CinemaComposeTokens.dark else CinemaComposeTokens.light
    val inherited = if (dark) PopcornTokens.dark else PopcornTokens.light
    return inherited.copy(
        velvet = c.background.toArgb(), curtain = c.surface.toArgb(), seat = c.elevated.toArgb(),
        butter = c.brandRed.toArgb(), kernel = c.text.toArgb(), smoke = c.secondary.toArgb(),
        dim = c.disabledContent.toArgb(), marquee = c.warning.toArgb(),
        success = c.success.toArgb(), danger = c.error.toArgb(),
    )
}

internal object CinemaSpacing {
    val xs = 4.dp
    val small = 8.dp
    val related = 12.dp
    val gutter = 16.dp
    val roomy = 20.dp
    val section = 24.dp
    val large = 32.dp
    val extra = 40.dp
    val target = 48.dp
}

internal object CinemaMotion {
    const val PressMillis = 100
    const val SelectionMillis = 210
    const val ArtMillis = 220
    const val NavigationMillis = 240
    const val DetailsMillis = 320
}

private val CinemaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

@OptIn(ExperimentalTextApi::class)
private fun variableFamily(fontRes: Int, vararg weights: FontWeight): FontFamily =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        FontFamily(weights.map { weight ->
            Font(
                resId = fontRes,
                weight = weight,
                variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
            )
        })
    } else {
        // Android O is the first release with variable fonts. Android still
        // supplies glyph fallback for scripts not covered by these Latin fonts.
        FontFamily.SansSerif
    }

private val CinemaTypography by lazy {
    val display = variableFamily(R.font.cinema_manrope, FontWeight.Bold, FontWeight.ExtraBold)
    val body = variableFamily(R.font.cinema_inter, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold)
    fun headline(size: Int, line: Int, weight: FontWeight = FontWeight.Bold) =
        TextStyle(fontFamily = display, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)
    fun text(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, spacing: Float = 0f) =
        TextStyle(fontFamily = body, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp)
    Typography(
        displayLarge = headline(40, 44, FontWeight.ExtraBold),
        displayMedium = headline(36, 40, FontWeight.ExtraBold),
        displaySmall = headline(32, 37, FontWeight.ExtraBold),
        headlineLarge = headline(30, 36),
        headlineMedium = headline(28, 34),
        headlineSmall = headline(26, 32),
        titleLarge = headline(22, 28, FontWeight.ExtraBold),
        titleMedium = headline(20, 26),
        titleSmall = text(15, 20, FontWeight.SemiBold),
        bodyLarge = text(16, 24),
        bodyMedium = text(15, 22),
        bodySmall = text(13, 18, FontWeight.Medium),
        labelLarge = text(15, 20, FontWeight.SemiBold),
        labelMedium = text(13, 18, FontWeight.Medium, 0.08f),
        labelSmall = text(11, 16, FontWeight.Medium, 0.12f),
    )
}

@Composable
internal fun CinemaComposeTheme(dark: Boolean, content: @Composable () -> Unit) {
    val c = if (dark) CinemaComposeTokens.dark else CinemaComposeTokens.light
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = c.action, onPrimary = c.onPrimary, primaryContainer = c.selected,
        onPrimaryContainer = c.accentContent, inversePrimary = c.brandRed,
        secondary = c.accentContent, onSecondary = c.background,
        secondaryContainer = c.selected, onSecondaryContainer = c.text,
        tertiary = c.warning, onTertiary = c.background, tertiaryContainer = c.elevated,
        onTertiaryContainer = c.warning, background = c.background, onBackground = c.text,
        surface = c.surface, onSurface = c.text,
        surfaceVariant = c.elevated, onSurfaceVariant = c.secondary,
        surfaceContainerLowest = c.background, surfaceContainerLow = c.surface,
        surfaceContainer = c.elevated, surfaceContainerHigh = c.selected, surfaceContainerHighest = c.selected,
        surfaceBright = c.surface, surfaceDim = c.background, surfaceTint = Color.Transparent,
        inverseSurface = c.text, inverseOnSurface = c.background,
        outline = c.disabledContent, outlineVariant = c.divider,
        error = c.error, onError = if (dark) c.background else c.onPrimary,
        errorContainer = c.selected, onErrorContainer = c.error,
    )
    CompositionLocalProvider(LocalCinemaColors provides c) {
        MaterialTheme(colorScheme = scheme, typography = CinemaTypography, shapes = CinemaShapes, content = content)
    }
}
