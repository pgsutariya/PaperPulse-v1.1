package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

@Immutable
data class TradingExtendedColors(
    val bullish: Color,
    val bullishContainer: Color,
    val bearish: Color,
    val bearishContainer: Color,
    val amber: Color,
    val amberContainer: Color,
    val violet: Color,
    val violetContainer: Color,
    val cryptoCyan: Color,
    val border: Color,
    val cardElevated: Color,
    /** True while the dark scheme is active - lets non-Material surfaces (chart canvas,
     *  WebView chart) pick a matching palette instead of hardcoding the dark one. */
    val isDark: Boolean
)

private val DarkExtendedColors = TradingExtendedColors(
    bullish = BullishEmerald,
    bullishContainer = BullishContainer,
    bearish = BearishCrimson,
    bearishContainer = BearishContainer,
    amber = AmberSignal,
    amberContainer = AmberContainer,
    violet = VioletTrail,
    violetContainer = VioletContainer,
    cryptoCyan = CyanCrypto,
    border = HairlineBorder,
    cardElevated = SlateSurfaceElevated,
    isDark = true
)

private val LightExtendedColors = TradingExtendedColors(
    bullish = BullishEmeraldLight,
    bullishContainer = Color(0xFFD1FAE5),
    bearish = BearishCrimsonLight,
    bearishContainer = Color(0xFFFEE2E2),
    amber = Color(0xFFD97706),
    amberContainer = Color(0xFFFEF3C7),
    violet = Color(0xFF7C3AED),
    violetContainer = Color(0xFFEDE9FE),
    cryptoCyan = Color(0xFF0891B2),
    border = LightBorder,
    cardElevated = SoftSlateSurface,
    isDark = false
)

val LocalTradingColors = staticCompositionLocalOf { DarkExtendedColors }

private val DarkColorScheme = darkColorScheme(
    primary = RuVaiRaEmerald,
    onPrimary = Color(0xFF041628),
    primaryContainer = RuVaiRaEmeraldContainer,
    onPrimaryContainer = RuVaiRaEmeraldOnContainer,
    secondary = RuVaiRaPlatinum,
    onSecondary = RuVaiRaOnPlatinum,
    secondaryContainer = RuVaiRaPlatinumContainer,
    onSecondaryContainer = RuVaiRaTextPrimary,
    tertiary = VioletTrail,
    onTertiary = Color(0xFF1E103C),
    tertiaryContainer = VioletContainer,
    onTertiaryContainer = Color(0xFFEDE9FE),
    background = ObsidianBg,
    onBackground = RuVaiRaTextPrimary,
    surface = SlateSurface,
    onSurface = RuVaiRaTextPrimary,
    surfaceVariant = SlateSurfaceElevated,
    onSurfaceVariant = RuVaiRaTextMuted,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateSurfaceElevated,
    surfaceContainerHigh = SlateSurfaceHighlight,
    outline = HairlineBorder,
    outlineVariant = HairlineBorderSubtle,
    error = BearishCrimson,
    onError = Color.White,
    errorContainer = BearishContainer,
    onErrorContainer = Color(0xFFFECDD3)
)

private val LightColorScheme = lightColorScheme(
    primary = CobaltPrimaryLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD1F5E2),
    onPrimaryContainer = Color(0xFF054728),
    secondary = DeepInkText,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDFE7F0),
    onSecondaryContainer = DeepInkText,
    tertiary = Color(0xFF7C3AED),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEDE9FE),
    onTertiaryContainer = Color(0xFF4C1D95),
    background = PaperWhiteBg,
    onBackground = DeepInkText,
    surface = CardWhiteSurface,
    onSurface = DeepInkText,
    surfaceVariant = SoftSlateSurface,
    onSurfaceVariant = MutedSlateText,
    surfaceContainerLowest = CardWhiteSurface,
    surfaceContainerLow = PaperWhiteBg,
    surfaceContainer = SoftSlateSurface,
    surfaceContainerHigh = Color(0xFFE2E8F0),
    outline = LightBorder,
    outlineVariant = Color(0xFFE2E8F0),
    error = BearishCrimsonLight,
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

val PaperPulseShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun PaperPulseTheme(
    darkTheme: Boolean = true, // Precision trading terminal defaults to dark mode, supports light toggle
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors

    // The app draws edge-to-edge and picks its own light/dark scheme independently of the
    // system setting, so the status / navigation bar icons have to be told which scheme is
    // actually on screen. Without this, enableEdgeToEdge() keeps the icon tint it derived
    // from the *system* configuration and the bars become unreadable whenever the two
    // disagree (e.g. system in light mode with the terminal's default dark theme).
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalTradingColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = PaperPulseTypography,
            shapes = PaperPulseShapes,
            content = content
        )
    }
}
