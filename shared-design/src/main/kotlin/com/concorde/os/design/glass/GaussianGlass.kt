package com.concorde.os.design.glass

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenTheme

/**
 * Returns `true` when Android 12+ (`RenderEffect` hardware Gaussian blur) is available.
 */
fun supportsHardwareGaussianBlur(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * Applies hardware-accelerated Gaussian blur only on Android 12+ (`API 31+`) and gracefully
 * no-ops on API 28–30 without crashing or forcing software readbacks.
 */
fun Modifier.oxygenBackdropBlur(
    blurRadius: Dp = 28.dp,
    edgeTreatment: BlurredEdgeTreatment = BlurredEdgeTreatment.Rectangle,
): Modifier {
    return if (supportsHardwareGaussianBlur() && blurRadius > 0.dp) {
        this.blur(radius = blurRadius, edgeTreatment = edgeTreatment)
    } else {
        this
    }
}

@Composable
private fun rememberGlassFillBrush(
    glassColor: Color,
    blurRadius: Dp,
    isDark: Boolean,
): Brush {
    return remember(glassColor, blurRadius, isDark) {
        val effectiveAlpha = when {
            glassColor.alpha == 0f -> 0f
            supportsHardwareGaussianBlur() || blurRadius <= 0.dp -> glassColor.alpha
            // Graceful fallback on Android 9-11 (API 28-30): deeper translucent ceramic/OLED frost.
            else -> (glassColor.alpha + 0.14f).coerceAtMost(0.94f)
        }
        val topLuminosity = if (effectiveAlpha == 0f) {
            Color.Transparent
        } else if (isDark) {
            glassColor.copy(
                red = (glassColor.red + 0.04f).coerceAtMost(1f),
                green = (glassColor.green + 0.04f).coerceAtMost(1f),
                blue = (glassColor.blue + 0.05f).coerceAtMost(1f),
                alpha = effectiveAlpha,
            )
        } else {
            glassColor.copy(alpha = (effectiveAlpha + 0.05f).coerceAtMost(0.96f))
        }
        val bottomTint = if (effectiveAlpha == 0f) {
            Color.Transparent
        } else {
            glassColor.copy(alpha = effectiveAlpha)
        }
        Brush.verticalGradient(listOf(topLuminosity, bottomTint))
    }
}

@Composable
private fun rememberSpecularBorderBrush(specularBorderColor: Color): Brush {
    return remember(specularBorderColor) {
        Brush.verticalGradient(
            colors = listOf(
                specularBorderColor,
                specularBorderColor.copy(alpha = specularBorderColor.alpha * 0.30f),
                specularBorderColor.copy(alpha = specularBorderColor.alpha * 0.08f),
            ),
        )
    }
}

/**
 * OxygenOS 16 luminous frosted glass surface modifier.
 *
 * Renders:
 * - Translucent `frostedGlass` fill (automatically boosting opacity slightly on API 28–30
 *   where hardware `RenderEffect` blur is unavailable so foreground contrast remains crisp)
 * - Subtle vertical glass luminosity sheen
 * - `1.dp` top-edge specular highlight border (`glassSpecularBorder` fading smoothly downward)
 *
 * Note: To blur background layers without blurring foreground text children, wrap content
 * in [OxygenGlassSurface] or apply [oxygenBackdropBlur] exclusively to the backdrop layer.
 */
@Composable
fun Modifier.oxygenFrostedGlass(
    shape: Shape = OxygenShapes.controlCenterShape,
    blurRadius: Dp = 28.dp,
    glassColor: Color = OxygenTheme.colors.frostedGlass,
    specularBorderColor: Color = OxygenTheme.colors.glassSpecularBorder,
    blurThisNode: Boolean = false,
): Modifier {
    val isDark = OxygenTheme.colors.isDark
    val fillBrush = rememberGlassFillBrush(
        glassColor = glassColor,
        blurRadius = blurRadius,
        isDark = isDark,
    )
    val specularBrush = rememberSpecularBorderBrush(specularBorderColor)

    // Keep clip + specular border outside any blurred layer so borders stay razor-sharp.
    val bordered = this
        .clip(shape)
        .then(
            if (specularBorderColor.alpha > 0f) {
                Modifier.border(
                    width = 1.dp,
                    brush = specularBrush,
                    shape = shape,
                )
            } else {
                Modifier
            },
        )

    val maybeBlurred = if (blurThisNode && blurRadius > 0.dp) {
        bordered.oxygenBackdropBlur(blurRadius = blurRadius)
    } else {
        bordered
    }

    return maybeBlurred.background(
        brush = fillBrush,
        shape = shape,
    )
}

/**
 * API-safe Gaussian frosted-glass container for Split Control Center, Concorde Shelf,
 * Smart Sidebar, and Fluid Cloud sheets.
 *
 * Separates the blurred background frost layer (`Modifier.blur` on Android 12+ `SDK_INT >= S`)
 * from the unblurred foreground [content] layer so typography and icons remain razor-sharp,
 * while gracefully degrading to high-luminosity frosted translucency on API 28–30.
 */
@Composable
fun OxygenGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = OxygenShapes.controlCenterShape,
    blurRadius: Dp = 28.dp,
    glassColor: Color = OxygenTheme.colors.frostedGlass,
    specularBorderColor: Color = OxygenTheme.colors.glassSpecularBorder,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    contentAlignment: Alignment = Alignment.TopStart,
    propagateMinConstraints: Boolean = false,
    onClick: (() -> Unit)? = null,
    backdropContent: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val isDark = OxygenTheme.colors.isDark
    val fillBrush = rememberGlassFillBrush(
        glassColor = glassColor,
        blurRadius = blurRadius,
        isDark = isDark,
    )
    val specularBrush = rememberSpecularBorderBrush(specularBorderColor)

    Box(
        modifier = modifier
            .clip(shape)
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
            )
            .then(
                if (specularBorderColor.alpha > 0f) {
                    Modifier.border(width = 1.dp, brush = specularBrush, shape = shape)
                } else {
                    Modifier
                },
            ),
        contentAlignment = contentAlignment,
        propagateMinConstraints = propagateMinConstraints,
    ) {
        // Dedicated backdrop layer: only apply RenderEffect blur when real backdrop content exists,
        // and rely strictly on the outer Box clip(shape) so corners never bleed inward on API 31+.
        if (backdropContent != null) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .then(
                        if (blurRadius > 0.dp) {
                            Modifier.oxygenBackdropBlur(blurRadius = blurRadius)
                        } else {
                            Modifier
                        },
                    ),
                content = backdropContent,
            )
        }

        // Unblurred frosted luminosity tint layer
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(brush = fillBrush),
        )

        // Crisp foreground content layer
        Box(
            modifier = Modifier.padding(contentPadding),
            contentAlignment = contentAlignment,
            propagateMinConstraints = propagateMinConstraints,
            content = content,
        )
    }
}
