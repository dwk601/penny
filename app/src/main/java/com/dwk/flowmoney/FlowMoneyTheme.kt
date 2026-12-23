package com.dwk.flowmoney

import android.app.Activity
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import kotlin.math.abs
import kotlin.math.sqrt

internal object PennyMotion {
    const val DurationShort = 150
    const val DurationMedium = 250
    const val DurationLong = 300

    val StandardEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val StandardAccelerateEasing: Easing = CubicBezierEasing(0.3f, 0f, 1f, 1f)
    val StandardDecelerateEasing: Easing = CubicBezierEasing(0f, 0f, 0f, 1f)

    const val DurationSpring = 500
    const val DurationSpringFast = 400

    val SpringEasing: Easing =
        piecewiseLinearEasing(
            0f to 0f, 0.04f to 0.06f, 0.09f to 0.2f, 0.16f to 0.42f, 0.24f to 0.65f, 0.33f to 0.84f,
            0.42f to 0.95f, 0.52f to 1.012f, 0.62f to 1.028f, 0.75f to 1.016f, 0.88f to 1.004f, 1f to 1f,
        )
    val SpringFastEasing: Easing =
        piecewiseLinearEasing(
            0f to 0f, 0.06f to 0.14f, 0.14f to 0.42f, 0.24f to 0.78f, 0.34f to 1.02f, 0.43f to 1.09f,
            0.53f to 1.07f, 0.66f to 1.02f, 0.8f to 0.995f, 1f to 1f,
        )
}

private fun piecewiseLinearEasing(vararg points: Pair<Float, Float>): Easing =
    Easing { fraction ->
        val next = points.indexOfFirst { it.first >= fraction }
        if (next <= 0) {
            if (fraction <= 0f) points.first().second else points.last().second
        } else {
            val (x0, y0) = points[next - 1]
            val (x1, y1) = points[next]
            y0 + (y1 - y0) * (fraction - x0) / (x1 - x0)
        }
    }

@Composable
internal fun rememberPennyReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/** Spring motion from the design's curves; snaps when the system disables animations. */
@Composable
internal fun <T> pennyMotionSpec(fast: Boolean = false): FiniteAnimationSpec<T> =
    when {
        rememberPennyReducedMotion() -> snap()
        fast -> tween(PennyMotion.DurationSpringFast, easing = PennyMotion.SpringFastEasing)
        else -> tween(PennyMotion.DurationSpring, easing = PennyMotion.SpringEasing)
    }

@Immutable
internal data class FinanceColors(
    val income: Color,
    val expense: Color,
)

private val LightFinanceColors =
    FinanceColors(
        income = Color(0xFF0B5A50),
        expense = Color(0xFFA9211A),
    )

private val DarkFinanceColors =
    FinanceColors(
        income = Color(0xFF8BD6C6),
        expense = Color(0xFFFFB4AB),
    )

private const val MinimumFinanceContrast = 4.5f
private const val WcagLuminanceOffset = 0.05f
private const val FinanceAdjustmentSearchSteps = 64
private const val FinanceAdjustmentRefinementSteps = 12

internal val LocalFinanceColors = staticCompositionLocalOf { LightFinanceColors }

internal fun financeContrastRatio(
    foreground: Color,
    background: Color,
): Float {
    val foregroundLuminance = foreground.luminance()
    val backgroundLuminance = background.luminance()
    val lighter = maxOf(foregroundLuminance, backgroundLuminance)
    val darker = minOf(foregroundLuminance, backgroundLuminance)
    return (lighter + WcagLuminanceOffset) / (darker + WcagLuminanceOffset)
}

private fun Color.minimumContrast(backgrounds: List<Color>): Float =
    backgrounds.minOf { background -> financeContrastRatio(this, background) }

private fun Color.hasFinanceTextContrast(backgrounds: List<Color>): Boolean = minimumContrast(backgrounds) >= MinimumFinanceContrast

private fun FinanceColors.minimumContrast(backgrounds: List<Color>): Float =
    minOf(income.minimumContrast(backgrounds), expense.minimumContrast(backgrounds))

private fun FinanceColors.hasFinanceTextContrast(backgrounds: List<Color>): Boolean =
    income.hasFinanceTextContrast(backgrounds) && expense.hasFinanceTextContrast(backgrounds)

internal fun ColorScheme.financeTextBackgrounds(): List<Color> =
    listOf(
        background,
        surface,
        surfaceVariant,
        surfaceBright,
        surfaceDim,
        surfaceContainerLowest,
        surfaceContainerLow,
        surfaceContainer,
        surfaceContainerHigh,
        surfaceContainerHighest,
        secondaryContainer,
        errorContainer,
    )

private fun neutralColorAtLuminance(luminance: Float): Color =
    Color(
        red = luminance,
        green = luminance,
        blue = luminance,
        colorSpace = ColorSpaces.LinearSrgb,
    )

private fun ColorScheme.bestSharedFinanceContentColor(backgrounds: List<Color>): Color {
    if (onSurface.hasFinanceTextContrast(backgrounds)) return onSurface

    val backgroundLuminances = backgrounds.map(Color::luminance).distinct().sorted()
    val candidateLuminances =
        buildList {
            add(0f)
            backgroundLuminances.zipWithNext { lower, upper ->
                // Within a gap, contrast to the nearest background on each side is
                // balanced at sqrt((lower + .05) * (upper + .05)) - .05. Along with
                // black and white, these are all continuous maximin candidates.
                add(
                    sqrt(
                        (lower + WcagLuminanceOffset) *
                            (upper + WcagLuminanceOffset),
                    ) - WcagLuminanceOffset,
                )
            }
            add(1f)
        }
    val preferredLuminance = onSurface.luminance()

    // Evaluate the represented colors, then break exact score ties by proximity to
    // onSurface and finally by the darker tone. At most 13 tones are considered for
    // the 12 finance backgrounds, so this stays deterministic and cheap in composition.
    return candidateLuminances
        .map(::neutralColorAtLuminance)
        .maxWithOrNull(
            compareBy<Color> { color -> color.minimumContrast(backgrounds) }
                .thenBy { color -> -abs(color.luminance() - preferredLuminance) }
                .thenBy { color -> -color.luminance() },
        ) ?: neutralColorAtLuminance(0f)
}

private fun Color.adjustedToward(
    safeContentColor: Color,
    backgrounds: List<Color>,
): Color {
    if (hasFinanceTextContrast(backgrounds)) return this
    if (!safeContentColor.hasFinanceTextContrast(backgrounds)) return safeContentColor

    fun adjusted(fraction: Float): Color = lerp(this, safeContentColor, fraction)

    var failingFraction = 0f
    var passingFraction = 1f
    for (step in 1..FinanceAdjustmentSearchSteps) {
        val fraction = step.toFloat() / FinanceAdjustmentSearchSteps
        if (adjusted(fraction).hasFinanceTextContrast(backgrounds)) {
            passingFraction = fraction
            break
        }
        failingFraction = fraction
    }
    repeat(FinanceAdjustmentRefinementSteps) {
        val fraction = (failingFraction + passingFraction) / 2f
        if (adjusted(fraction).hasFinanceTextContrast(backgrounds)) {
            passingFraction = fraction
        } else {
            failingFraction = fraction
        }
    }
    return adjusted(passingFraction)
}

private fun FinanceColors.adjustedToward(
    safeContentColor: Color,
    backgrounds: List<Color>,
): FinanceColors =
    FinanceColors(
        income = income.adjustedToward(safeContentColor, backgrounds),
        expense = expense.adjustedToward(safeContentColor, backgrounds),
    )

internal fun ColorScheme.resolveFinanceColors(): FinanceColors {
    val backgrounds = financeTextBackgrounds()
    val candidates = listOf(LightFinanceColors, DarkFinanceColors)
    candidates
        .filter { candidate -> candidate.hasFinanceTextContrast(backgrounds) }
        .maxByOrNull { candidate -> candidate.minimumContrast(backgrounds) }
        ?.let { candidate -> return candidate }

    val bestCandidate = candidates.maxBy { candidate -> candidate.minimumContrast(backgrounds) }
    return bestCandidate.adjustedToward(
        safeContentColor = bestSharedFinanceContentColor(backgrounds),
        backgrounds = backgrounds,
    )
}

private val FlowMoneyLightColorScheme =
    lightColorScheme(
        primary = Color(0xFF0B5A50),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFA6E3D4),
        onPrimaryContainer = Color(0xFF00302A),
        inversePrimary = Color(0xFF8BD6C6),
        secondary = Color(0xFF3F6359),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFC6E2DA),
        onSecondaryContainer = Color(0xFF15332C),
        tertiary = Color(0xFF87421D),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFD9C4),
        onTertiaryContainer = Color(0xFF4A1E07),
        background = Color(0xFFF4F8F6),
        onBackground = Color(0xFF141C1A),
        surface = Color(0xFFF4F8F6),
        onSurface = Color(0xFF141C1A),
        surfaceVariant = Color(0xFFE0E8E5),
        onSurfaceVariant = Color(0xFF42514D),
        surfaceTint = Color(0xFF0B5A50),
        inverseSurface = Color(0xFF29332F),
        inverseOnSurface = Color(0xFFEAF2EF),
        error = Color(0xFFA9211A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFD9D4),
        onErrorContainer = Color(0xFF5C0A06),
        outline = Color(0xFF687872),
        outlineVariant = Color(0xFFC0CCC7),
        scrim = Color(0xFF0A100E),
        surfaceBright = Color(0xFFFFFFFF),
        surfaceDim = Color(0xFFD5DFDB),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFE9F0ED),
        surfaceContainer = Color(0xFFE0E8E5),
        surfaceContainerHigh = Color(0xFFD5DFDB),
        surfaceContainerHighest = Color(0xFFD5DFDB),
    )

private val FlowMoneyDarkColorScheme =
    darkColorScheme(
        primary = Color(0xFF8BD6C6),
        onPrimary = Color(0xFF003730),
        primaryContainer = Color(0xFF12514A),
        onPrimaryContainer = Color(0xFFC2F5E9),
        inversePrimary = Color(0xFF0B5A50),
        secondary = Color(0xFFADCEC4),
        onSecondary = Color(0xFF18352E),
        secondaryContainer = Color(0xFF2B443D),
        onSecondaryContainer = Color(0xFFCDE9E0),
        tertiary = Color(0xFFFFB68F),
        onTertiary = Color(0xFF4A1E07),
        tertiaryContainer = Color(0xFF64300F),
        onTertiaryContainer = Color(0xFFFFDCC9),
        background = Color(0xFF0E1513),
        onBackground = Color(0xFFDEE7E3),
        surface = Color(0xFF0E1513),
        onSurface = Color(0xFFDEE7E3),
        surfaceVariant = Color(0xFF1D2724),
        onSurfaceVariant = Color(0xFFB3C2BC),
        surfaceTint = Color(0xFF8BD6C6),
        inverseSurface = Color(0xFFDEE7E3),
        inverseOnSurface = Color(0xFF1D2724),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF5C0A06),
        errorContainer = Color(0xFF7F1D18),
        onErrorContainer = Color(0xFFFFDAD5),
        outline = Color(0xFF84948E),
        outlineVariant = Color(0xFF394641),
        scrim = Color(0xFF000000),
        surfaceBright = Color(0xFF28332F),
        surfaceDim = Color(0xFF0E1513),
        surfaceContainerLowest = Color(0xFF090E0D),
        surfaceContainerLow = Color(0xFF161E1C),
        surfaceContainer = Color(0xFF1D2724),
        surfaceContainerHigh = Color(0xFF28332F),
        surfaceContainerHighest = Color(0xFF28332F),
    )

internal fun flowMoneyStaticColorScheme(darkTheme: Boolean): ColorScheme =
    if (darkTheme) FlowMoneyDarkColorScheme else FlowMoneyLightColorScheme

private val PennyWeights = listOf(400, 500, 550, 600, 620, 650, 700, 720, 750, 760)

@OptIn(ExperimentalTextApi::class)
private fun robotoFlex(width: Float): FontFamily =
    FontFamily(
        PennyWeights.map { weight ->
            Font(
                R.font.roboto_flex,
                FontWeight(weight),
                variationSettings =
                    FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)),
            )
        },
    )

private val PennyFontFamily = robotoFlex(width = 100f)

/** The wider cut used for page titles and hero figures. */
internal val PennyDisplayFontFamily = robotoFlex(width = 108f)

private fun pennyStyle(
    size: Int,
    lineHeight: Int,
    weight: Int = 400,
    family: FontFamily = PennyFontFamily,
) = TextStyle(
    fontFamily = family,
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
)

private val PennyTypography =
    Typography(
        displayLarge = pennyStyle(57, 62, 760, PennyDisplayFontFamily),
        displayMedium = pennyStyle(45, 50, 750, PennyDisplayFontFamily),
        displaySmall = pennyStyle(36, 40, 740, PennyDisplayFontFamily),
        headlineLarge = pennyStyle(30, 36, 700, PennyDisplayFontFamily),
        headlineMedium = pennyStyle(28, 34, 740),
        headlineSmall = pennyStyle(22, 28, 700),
        titleLarge = pennyStyle(22, 28, 700),
        titleMedium = pennyStyle(16, 24, 650),
        titleSmall = pennyStyle(14, 20, 650),
        bodyLarge = pennyStyle(16, 22),
        bodyMedium = pennyStyle(14, 20),
        bodySmall = pennyStyle(12, 16),
        labelLarge = pennyStyle(15, 20, 650),
        labelMedium = pennyStyle(13, 16, 600),
        labelSmall = pennyStyle(12, 16, 600),
    )

private val FlowMoneyShapes =
    Shapes(
        extraSmall = RoundedCornerShape(6.dp),
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(24.dp),
        extraLarge = RoundedCornerShape(36.dp),
    )

/** Keeps status and navigation bar icons legible when the app theme differs from the system's. */
@Composable
internal fun PennySystemBarAppearance(darkTheme: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    SideEffect {
        val window =
            (view.parent as? DialogWindowProvider)?.window
                ?: (view.context as? Activity)?.window
                ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }
}

@Composable
internal fun FlowMoneyTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = flowMoneyStaticColorScheme(darkTheme)
    val financeColors = remember(colors) { colors.resolveFinanceColors() }

    PennySystemBarAppearance(darkTheme)
    CompositionLocalProvider(LocalFinanceColors provides financeColors, LocalContentColor provides colors.onSurface) {
        MaterialTheme(
            colorScheme = colors,
            typography = PennyTypography,
            shapes = FlowMoneyShapes,
            content = content,
        )
    }
}
