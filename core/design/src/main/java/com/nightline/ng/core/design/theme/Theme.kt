package com.nightline.ng.core.design.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.lerp
import androidx.compose.material3.ColorScheme

/** True when the user asked for reduced motion; animations check this. */
val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
fun NightLineTheme(
    themeStyle: AppThemeStyle = AppThemeStyle.CALM_DEFAULT,
    isRtl: Boolean = true,
    reducedMotion: Boolean = false,
    content: @Composable () -> Unit
) {
    val scheme = rememberScheme(themeStyle)
    val statusColors = statusColorsFor(themeStyle)

    CompositionLocalProvider(
        LocalNightStyle provides themeStyle,
        LocalStatusColors provides statusColors,
        LocalReducedMotion provides reducedMotion,
        LocalLayoutDirection provides if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = NightLineTypography,
            content = content
        )
    }
}


val LocalNightStyle = staticCompositionLocalOf { AppThemeStyle.CALM_DEFAULT }

@Composable
private fun rememberScheme(style: AppThemeStyle) = androidx.compose.runtime.remember(style) { schemeFor(style) }

fun schemeFor(themeStyle: AppThemeStyle): ColorScheme {
    val base = when (themeStyle) {
        AppThemeStyle.CALM_DEFAULT -> CalmDefaultScheme
        AppThemeStyle.NIGHTLINE_PANEL -> NightLinePanelScheme
        AppThemeStyle.FRONTIER_DUSK -> FrontierDuskScheme
        AppThemeStyle.NEON_COAST -> NeonCoastScheme
        AppThemeStyle.NIGHTLINE_VINTAGE -> NightLineVintageScheme
        AppThemeStyle.MIDNIGHT_EMERALD -> MidnightEmeraldScheme
    }
    if (themeStyle == AppThemeStyle.NIGHTLINE_PANEL) return base
    val surface = base.surface
    return base.copy(surfaceTint = base.primary, surfaceDim = base.background,
        surfaceBright = lerp(surface, base.onSurface, .14f),
        surfaceContainerLowest = base.background,
        surfaceContainerLow = lerp(base.background, surface, .70f),
        surfaceContainer = surface, surfaceContainerHigh = lerp(surface, base.surfaceVariant, .48f),
        surfaceContainerHighest = base.surfaceVariant,
        outlineVariant = lerp(surface, base.outline, .33f),
        inversePrimary = base.primaryContainer, inverseSurface = base.onSurface, inverseOnSurface = surface)
}
