package com.concorde.os.design.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * OxygenOS 16 continuous squircle-feel corner radii & shape tokens.
 */
object OxygenShapes {
    val bentoRadius: Dp = 24.dp
    val controlCenterRadius: Dp = 24.dp
    val groupedCardRadius: Dp = 20.dp
    val resizableIconRadius: Dp = 16.dp

    val bentoShape: RoundedCornerShape = RoundedCornerShape(bentoRadius)
    val controlCenterShape: RoundedCornerShape = RoundedCornerShape(controlCenterRadius)
    val groupedCardShape: RoundedCornerShape = RoundedCornerShape(groupedCardRadius)
    val iconTileShape: RoundedCornerShape = RoundedCornerShape(resizableIconRadius)
    val pillShape: Shape = CircleShape
}

/**
 * OxygenOS 16 layout breathing room and hairline divider metrics.
 */
object OxygenSpacing {
    val screenGutter: Dp = 16.dp
    val cardGap: Dp = 12.dp
    val hairline: Dp = 0.5.dp
    val cardInnerPadding: Dp = 16.dp
    val itemGap: Dp = 8.dp
    val sectionGap: Dp = 20.dp
}

val LocalOxygenTypography = staticCompositionLocalOf { OneSansTypography }
val LocalFluxClockFont = staticCompositionLocalOf { FluxClockFontStyle.ONE_SANS }

/**
 * Unified theme token accessor for ConcordeOS (Host Hypervisor App + 5 Guest ROM Suite APKs).
 */
object OxygenTheme {
    val colors: OxygenColorTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalOxygenColors.current

    val typography: Typography
        @Composable
        @ReadOnlyComposable
        get() = LocalOxygenTypography.current

    val fluxClockFont: FluxClockFontStyle
        @Composable
        @ReadOnlyComposable
        get() = LocalFluxClockFont.current

    val shapes: OxygenShapes
        get() = OxygenShapes

    val spacing: OxygenSpacing
        get() = OxygenSpacing
}

private val OxygenMaterialShapes = Shapes(
    small = OxygenShapes.iconTileShape,
    medium = OxygenShapes.groupedCardShape,
    large = OxygenShapes.bentoShape,
    extraLarge = OxygenShapes.controlCenterShape,
)

/**
 * Root theme wrapper enforcing 1:1 OnePlus OxygenOS 16 visual tokens across ConcordeOS.
 */
@Composable
fun ConcordeOxygenTheme(
    darkTheme: Boolean = true,
    fluxClockFont: FluxClockFontStyle = FluxClockFontStyle.ONE_SANS,
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkOxygenPalette else LightOxygenPalette
    val colorScheme = androidx.compose.runtime.remember(darkTheme) {
        palette.toMaterialColorScheme()
    }

    CompositionLocalProvider(
        LocalOxygenColors provides palette,
        LocalOxygenTypography provides OneSansTypography,
        LocalFluxClockFont provides fluxClockFont,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = OneSansTypography,
            shapes = OxygenMaterialShapes,
            content = content,
        )
    }
}
