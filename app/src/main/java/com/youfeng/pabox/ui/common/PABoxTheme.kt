package com.youfeng.pabox.ui.common

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.sizeIn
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.youfeng.pabox.R

internal val MinimumTouchTarget = 48.dp
internal fun Modifier.touchTarget() = sizeIn(minWidth = MinimumTouchTarget, minHeight = MinimumTouchTarget)

private val defaultTypography = Typography()
private val PABoxTypography = Typography(
    displayLarge = defaultTypography.displayLarge.copy(fontWeight = FontWeight.SemiBold),
    displayMedium = defaultTypography.displayMedium.copy(fontWeight = FontWeight.SemiBold),
    displaySmall = defaultTypography.displaySmall.copy(fontWeight = FontWeight.SemiBold),
    headlineSmall = defaultTypography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = defaultTypography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = defaultTypography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = defaultTypography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)
private val PABoxShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

@Composable
internal fun PABoxTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val colors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val context = LocalContext.current
        remember(context, LocalConfiguration.current, dark) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
    } else {
        brandColors(dark)
    }
    MaterialTheme(colorScheme = colors, typography = PABoxTypography, shapes = PABoxShapes, content = content)
}

@Composable
private fun brandColors(dark: Boolean): ColorScheme =
    (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = colorResource(R.color.md_theme_primary),
        onPrimary = colorResource(R.color.md_theme_onPrimary),
        primaryContainer = colorResource(R.color.md_theme_primaryContainer),
        onPrimaryContainer = colorResource(R.color.md_theme_onPrimaryContainer),
        secondary = colorResource(R.color.md_theme_secondary),
        onSecondary = colorResource(R.color.md_theme_onSecondary),
        secondaryContainer = colorResource(R.color.md_theme_secondaryContainer),
        onSecondaryContainer = colorResource(R.color.md_theme_onSecondaryContainer),
        tertiary = colorResource(R.color.md_theme_tertiary),
        onTertiary = colorResource(R.color.md_theme_onTertiary),
        tertiaryContainer = colorResource(R.color.md_theme_tertiaryContainer),
        onTertiaryContainer = colorResource(R.color.md_theme_onTertiaryContainer),
        error = colorResource(R.color.md_theme_error),
        onError = colorResource(R.color.md_theme_onError),
        errorContainer = colorResource(R.color.md_theme_errorContainer),
        onErrorContainer = colorResource(R.color.md_theme_onErrorContainer),
        surface = colorResource(R.color.md_theme_surface),
        onSurface = colorResource(R.color.md_theme_onSurface),
        surfaceDim = colorResource(R.color.md_theme_surfaceDim),
        surfaceBright = colorResource(R.color.md_theme_surfaceBright),
        surfaceContainerLowest = colorResource(R.color.md_theme_surfaceContainerLowest),
        surfaceContainerLow = colorResource(R.color.md_theme_surfaceContainerLow),
        surfaceContainer = colorResource(R.color.md_theme_surfaceContainer),
        surfaceContainerHigh = colorResource(R.color.md_theme_surfaceContainerHigh),
        surfaceContainerHighest = colorResource(R.color.md_theme_surfaceContainerHighest),
        surfaceVariant = colorResource(R.color.md_theme_surfaceVariant),
        onSurfaceVariant = colorResource(R.color.md_theme_onSurfaceVariant),
        outline = colorResource(R.color.md_theme_outline),
        outlineVariant = colorResource(R.color.md_theme_outlineVariant),
        inverseSurface = colorResource(R.color.md_theme_inverseSurface),
        inverseOnSurface = colorResource(R.color.md_theme_inverseOnSurface),
        inversePrimary = colorResource(R.color.md_theme_inversePrimary),
        primaryFixed = colorResource(R.color.md_theme_primaryFixed),
        primaryFixedDim = colorResource(R.color.md_theme_primaryFixedDim),
        onPrimaryFixed = colorResource(R.color.md_theme_onPrimaryFixed),
        onPrimaryFixedVariant = colorResource(R.color.md_theme_onPrimaryFixedVariant),
        secondaryFixed = colorResource(R.color.md_theme_secondaryFixed),
        secondaryFixedDim = colorResource(R.color.md_theme_secondaryFixedDim),
        onSecondaryFixed = colorResource(R.color.md_theme_onSecondaryFixed),
        onSecondaryFixedVariant = colorResource(R.color.md_theme_onSecondaryFixedVariant),
        tertiaryFixed = colorResource(R.color.md_theme_tertiaryFixed),
        tertiaryFixedDim = colorResource(R.color.md_theme_tertiaryFixedDim),
        onTertiaryFixed = colorResource(R.color.md_theme_onTertiaryFixed),
        onTertiaryFixedVariant = colorResource(R.color.md_theme_onTertiaryFixedVariant),
        scrim = colorResource(R.color.md_theme_scrim),
        surfaceTint = colorResource(R.color.md_theme_primary),
        background = colorResource(R.color.md_theme_surface),
        onBackground = colorResource(R.color.md_theme_onSurface),
    )
