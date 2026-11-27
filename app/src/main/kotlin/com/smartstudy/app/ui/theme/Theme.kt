package com.smartstudy.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartstudy.app.data.settings.AppPalette
import com.smartstudy.app.data.settings.ThemeMode

/**
 * Brand palette.
 *
 * A student opens this app between classes, often tired: colour has to do real work —
 * "what is due", "how am I doing", "is this answer verified" — not decorate. One violet-led
 * scheme by default, amber reserved for streak/gamification, green only for things that are
 * actually fine. The accent can be re-tinted in Settings; semantic colours never change.
 */
object BrandColors {
    val Violet300 = Color(0xFFB5A6FF)
    val Violet400 = Color(0xFF9F8CFF)
    val Violet700 = Color(0xFF5B4BC4)
    val Indigo300 = Color(0xFF9FC2FF)
    val Blue500 = Color(0xFF5B8DEF)
    val Coral300 = Color(0xFFFFB4A8)
    val Amber = Color(0xFFFFB054)
    val Green300 = Color(0xFF7ADB9E)
    val Green700 = Color(0xFF1E7B45)
    val Red300 = Color(0xFFF4978E)
    val Red700 = Color(0xFFB3261E)
    val Night = Color(0xFF0E0F16)
    val NightSurface = Color(0xFF151621)
    val NightContainer = Color(0xFF1E1F30)
    val Paper = Color(0xFFFFFBFF)
    val PaperContainer = Color(0xFFEDE7FF)
}

/** Semantic colours that live outside the Material scheme (rating buttons, gradients, streaks). */
data class SemanticColors(
    val success: Color = BrandColors.Green300,
    val onSuccess: Color = Color(0xFF0C2917),
    val successContainer: Color = Color(0xFF173B27),
    val ratingAgain: Color = BrandColors.Red300,
    val onRatingAgain: Color = Color(0xFF3B0905),
    val ratingHard: Color = Color(0xFFFFB86B),
    val onRatingHard: Color = Color(0xFF3B2000),
    val ratingGood: Color = BrandColors.Indigo300,
    val onRatingGood: Color = Color(0xFF0A2A6B),
    val ratingEasy: Color = BrandColors.Green300,
    val onRatingEasy: Color = Color(0xFF0C2917),
    val streak: Color = BrandColors.Amber,
    val heroGradient: List<Color> = listOf(Color(0xFF2A1E5C), BrandColors.NightSurface),
    val actionGradient: List<Color> = listOf(Color(0xFF7C5CFF), BrandColors.Blue500),
)

val LocalSemanticColors = staticCompositionLocalOf { SemanticColors() }

/** Convenience accessors so screens never reach into [LocalSemanticColors] boilerplate. */
object SemanticTheme {
    val colors: SemanticColors
        @Composable get() = LocalSemanticColors.current
}

/** The action gradient used by primary CTAs; static, so no animation is needed. */
@Composable
fun actionGradientBrush(): Brush = Brush.linearGradient(LocalSemanticColors.current.actionGradient)

@Composable
fun heroGradientBrush(): Brush = Brush.linearGradient(LocalSemanticColors.current.heroGradient)

/**
 * Rounded by default.
 *
 * Material's stock shapes (4/8/12/16) read as sharp rectangles on a phone held at arm's length,
 * which is what a study app must not look like — it reads as a settings panel, not a place to
 * learn. Every surface in the app (cards, sheets, dialogs, fields, chips) inherits these.
 */
val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(18.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(30.dp),
    extraLarge = RoundedCornerShape(38.dp),
)

private val DarkScheme = darkColorScheme(
    primary = BrandColors.Violet300,
    onPrimary = Color(0xFF241B4D),
    primaryContainer = Color(0xFF3D2E7A),
    onPrimaryContainer = Color(0xFFE6E0FF),
    inversePrimary = BrandColors.Violet700,
    secondary = BrandColors.Indigo300,
    onSecondary = Color(0xFF0A2A6B),
    secondaryContainer = Color(0xFF1E3F8F),
    onSecondaryContainer = Color(0xFFD6E3FF),
    tertiary = BrandColors.Coral300,
    onTertiary = Color(0xFF5C1610),
    tertiaryContainer = Color(0xFF7A2C22),
    onTertiaryContainer = Color(0xFFFFDAD4),
    background = BrandColors.Night,
    onBackground = Color(0xFFE4E1F0),
    surface = BrandColors.NightSurface,
    onSurface = Color(0xFFE4E1F0),
    surfaceVariant = Color(0xFF23243A),
    onSurfaceVariant = Color(0xFFC3C2D9),
    surfaceContainer = BrandColors.NightContainer,
    surfaceContainerHigh = Color(0xFF262840),
    surfaceContainerHighest = Color(0xFF2C2E4A),
    surfaceContainerLow = Color(0xFF191A29),
    surfaceContainerLowest = Color(0xFF0E0F16),
    inverseSurface = Color(0xFFE4E1F0),
    inverseOnSurface = Color(0xFF303051),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8E8CA8),
    outlineVariant = Color(0xFF3A3B55),
    scrim = Color.Black,
)

private val LightScheme = lightColorScheme(
    primary = BrandColors.Violet700,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4DFFF),
    onPrimaryContainer = Color(0xFF17056B),
    secondary = Color(0xFF2E5AAC),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6E3FF),
    onSecondaryContainer = Color(0xFF001B44),
    tertiary = Color(0xFFB3261E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDAD4),
    onTertiaryContainer = Color(0xFF410001),
    background = BrandColors.Paper,
    onBackground = Color(0xFF1A1B26),
    surface = BrandColors.Paper,
    onSurface = Color(0xFF1A1B26),
    surfaceVariant = Color(0xFFE3E1F2),
    onSurfaceVariant = Color(0xFF464A5E),
    surfaceContainer = BrandColors.PaperContainer,
    surfaceContainerHigh = Color(0xFFF2EEFF),
    surfaceContainerHighest = Color(0xFFECE8FF),
    surfaceContainerLow = Color(0xFFF7F3FF),
    surfaceContainerLowest = Color.White,
    error = BrandColors.Red700,
    onError = Color.White,
    outline = Color(0xFF767A8F),
    outlineVariant = Color(0xFFC5C3D6),
    scrim = Color.Black,
)

/** The accent knob: primary family plus both gradients, per palette. */
private data class Accent(
    val lightPrimary: Color,
    val lightContainer: Color,
    val lightOnContainer: Color,
    val onLight: Color,
    val darkPrimary: Color,
    val darkContainer: Color,
    val darkOnContainer: Color,
    val onDark: Color,
    val action: List<Color>,
)

private fun accentFor(palette: AppPalette): Accent = when (palette) {
    AppPalette.VIOLET -> Accent(
        lightPrimary = BrandColors.Violet700,
        lightContainer = Color(0xFFE4DFFF),
        lightOnContainer = Color(0xFF17056B),
        onLight = Color.White,
        darkPrimary = BrandColors.Violet300,
        darkContainer = Color(0xFF3D2E7A),
        darkOnContainer = Color(0xFFE6E0FF),
        onDark = Color(0xFF241B4D),
        action = listOf(Color(0xFF7C5CFF), BrandColors.Blue500),
    )

    AppPalette.AQUA -> Accent(
        lightPrimary = Color(0xFF00695C),
        lightContainer = Color(0xFFB2DFDB),
        lightOnContainer = Color(0xFF00251F),
        onLight = Color.White,
        darkPrimary = Color(0xFF63D8C6),
        darkContainer = Color(0xFF1F4C45),
        darkOnContainer = Color(0xFFB8F2E8),
        onDark = Color(0xFF00382F),
        action = listOf(Color(0xFF00A896), Color(0xFF3E7BFA)),
    )

    AppPalette.SUNSET -> Accent(
        lightPrimary = Color(0xFFB23A0B),
        lightContainer = Color(0xFFFFDBC8),
        lightOnContainer = Color(0xFF3A1200),
        onLight = Color.White,
        darkPrimary = Color(0xFFFFB68F),
        darkContainer = Color(0xFF7A3212),
        darkOnContainer = Color(0xFFFFDBC8),
        onDark = Color(0xFF3A1200),
        action = listOf(Color(0xFFF76707), Color(0xFFE8590C)),
    )

    AppPalette.FOREST -> Accent(
        lightPrimary = Color(0xFF1E7B45),
        lightContainer = Color(0xFFCDEFD9),
        lightOnContainer = Color(0xFF00210F),
        onLight = Color.White,
        darkPrimary = Color(0xFF7ADB9E),
        darkContainer = Color(0xFF17492C),
        darkOnContainer = Color(0xFFC9F5D9),
        onDark = Color(0xFF00210F),
        action = listOf(Color(0xFF2F9E5F), Color(0xFF1E7B45)),
    )

    AppPalette.ROSE -> Accent(
        lightPrimary = Color(0xFFB40E5A),
        lightContainer = Color(0xFFFFD9E4),
        lightOnContainer = Color(0xFF3D0022),
        onLight = Color.White,
        darkPrimary = Color(0xFFFFAFCB),
        darkContainer = Color(0xFF7A1740),
        darkOnContainer = Color(0xFFFFD9E4),
        onDark = Color(0xFF3D0022),
        action = listOf(Color(0xFFD6336C), Color(0xFF7048E8)),
    )
}

private fun schemeFor(palette: AppPalette, dark: Boolean): ColorScheme {
    val base = if (dark) DarkScheme else LightScheme
    if (palette == AppPalette.VIOLET) return base
    val accent = accentFor(palette)
    return if (dark) {
        base.copy(
            primary = accent.darkPrimary,
            onPrimary = accent.onDark,
            primaryContainer = accent.darkContainer,
            onPrimaryContainer = accent.darkOnContainer,
            inversePrimary = accent.lightPrimary,
        )
    } else {
        base.copy(
            primary = accent.lightPrimary,
            onPrimary = accent.onLight,
            primaryContainer = accent.lightContainer,
            onPrimaryContainer = accent.lightOnContainer,
            inversePrimary = accent.darkPrimary,
        )
    }
}

/**
 * Deliberately heavier headings than Material defaults: a study app's hierarchy is
 * numbers-first ("12 due"), and light-weight numerals read as faint at arm's length.
 */
private val AppTypography = Typography().let { base ->
    base.copy(
        displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Bold),
        headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Bold),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 26.sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

/**
 * Theme.
 *
 *  - Material 3 with the explicit brand scheme (see [DarkScheme]/[LightScheme]).
 *  - [themeMode] comes from Settings; [darkTheme] stays as an explicit override for previews and
 *    tests.
 *  - **Dynamic colour stays off** (see [useDynamicColor]): quiz feedback colours
 *    (correct/incorrect) must stay unambiguous, and a wallpaper-derived palette can render
 *    "incorrect" red as something close to "correct" green. Turn it on only with a
 *    contrast-validated mapping.
 *  - [AppShapes] rounds every surface, so "cards" never look like bare rectangles.
 */
@Composable
fun SmartStudyTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    palette: AppPalette = AppPalette.VIOLET,
    darkTheme: Boolean? = null,
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = darkTheme ?: when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val colorScheme = when {
        useDynamicColor && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S ->
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)

        else -> schemeFor(palette, isDark)
    }

    val accent = accentFor(palette)
    val semantic = if (isDark) {
        SemanticColors(
            heroGradient = listOf(accent.darkContainer, BrandColors.NightSurface),
            actionGradient = accent.action,
        )
    } else {
        SemanticColors(
            success = BrandColors.Green700,
            onSuccess = Color.White,
            successContainer = Color(0xFFD6F5E0),
            ratingAgain = BrandColors.Red700,
            onRatingAgain = Color.White,
            ratingHard = Color(0xFF9A5B00),
            onRatingHard = Color.White,
            ratingGood = Color(0xFF2E5AAC),
            onRatingGood = Color.White,
            ratingEasy = BrandColors.Green700,
            onRatingEasy = Color.White,
            streak = Color(0xFF9A6B00),
            heroGradient = listOf(accent.lightContainer, BrandColors.Paper),
            actionGradient = accent.action,
        )
    }

    androidx.compose.runtime.CompositionLocalProvider(LocalSemanticColors provides semantic) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}

/** Kept for existing call sites that reference the scheme type through the theme. */
typealias AppColorScheme = ColorScheme
