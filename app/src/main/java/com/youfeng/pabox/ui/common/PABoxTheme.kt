package com.youfeng.pabox.ui.common

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
    val colors = (if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()).copy(
        primary = colorResource(R.color.rd_primary),
        onPrimary = colorResource(R.color.rd_on_primary),
        primaryContainer = colorResource(R.color.rd_primary_container),
        onPrimaryContainer = colorResource(R.color.rd_on_primary_container),
        secondary = colorResource(R.color.md_theme_secondary),
        onSecondary = colorResource(R.color.md_theme_onSecondary),
        secondaryContainer = colorResource(R.color.md_theme_secondaryContainer),
        onSecondaryContainer = colorResource(R.color.md_theme_onSecondaryContainer),
        tertiary = colorResource(R.color.md_theme_tertiary),
        onTertiary = colorResource(R.color.md_theme_onTertiary),
        tertiaryContainer = colorResource(R.color.md_theme_tertiaryContainer),
        onTertiaryContainer = colorResource(R.color.md_theme_onTertiaryContainer),
        background = colorResource(R.color.md_theme_background),
        onBackground = colorResource(R.color.md_theme_onBackground),
        surface = colorResource(R.color.md_theme_surface),
        onSurface = colorResource(R.color.md_theme_onSurface),
        surfaceVariant = colorResource(R.color.md_theme_surfaceVariant),
        onSurfaceVariant = colorResource(R.color.md_theme_onSurfaceVariant),
        surfaceContainerLowest = colorResource(R.color.md_theme_surfaceContainerLowest),
        surfaceContainerLow = colorResource(R.color.md_theme_surfaceContainerLow),
        surfaceContainer = colorResource(R.color.md_theme_surfaceContainer),
        surfaceContainerHigh = colorResource(R.color.md_theme_surfaceContainerHigh),
        surfaceContainerHighest = colorResource(R.color.md_theme_surfaceContainerHighest),
        surfaceBright = colorResource(R.color.md_theme_surfaceBright),
        surfaceDim = colorResource(R.color.md_theme_surfaceDim),
        inverseSurface = colorResource(R.color.md_theme_inverseSurface),
        inverseOnSurface = colorResource(R.color.md_theme_inverseOnSurface),
        inversePrimary = colorResource(R.color.md_theme_inversePrimary),
        outline = colorResource(R.color.md_theme_outline),
        outlineVariant = colorResource(R.color.md_theme_outlineVariant),
        error = colorResource(R.color.md_theme_error),
        onError = colorResource(R.color.md_theme_onError),
        errorContainer = colorResource(R.color.md_theme_errorContainer),
        onErrorContainer = colorResource(R.color.md_theme_onErrorContainer),
    )
    MaterialTheme(colorScheme = colors, typography = PABoxTypography, shapes = PABoxShapes, content = content)
}
