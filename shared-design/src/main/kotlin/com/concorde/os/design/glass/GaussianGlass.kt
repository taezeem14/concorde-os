package com.concorde.os.design.glass

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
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
 * no-ops on API 29–30 without crashing or forcing software readbacks.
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

/**
 * OxygenOS 16 luminous frosted glass surface modifier.
 *
 * Renders:
 * - Translucent `frostedGlass` fill (automatically boosting opacity slightly on API 29–30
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
    val effectiveAlpha = if (supportsHardwareGaussianBlur() || blurRadius <= 0.dp) {
        glassColor.alpha
    } else {
        // Graceful fallback on Android 10-11 (API 29-30): deeper translucent ceramic/OLED frost.
        (glassColor.alpha + 0.14f).coerceAtMost(0.94f)
    }
    val topLuminosity = if (isDark) {
        glassColor.copy(
            red = (glassColor.red + 0.04f).coerceAtMost(1f),
            green = (glassColor.green + 0.04f).coerceAtMost(1f),
            blue = (glassColor.blue + 0.05f).coerceAtMost(1f),
            alpha = effectiveAlpha,
        )
    } else {
        glassColor.copy(alpha = (effectiveAlpha + 0.05f).coerceAtMost(0.96f))
    }
    val bottomTint = glassColor.copy(alpha = effectiveAlpha)

    val specularBrush = Brush.verticalGradient(
        colors = listOf(
            specularBorderColor,
            specularBorderColor.copy(alpha = specularBorderColor.alpha * 0.30f),
            specularBorderColor.copy(alpha = specularBorderColor.alpha * 0.08f),
        ),
    )

    val maybeBlurred = if (blurThisNode) {
        this.oxygenBackdropBlur(blurRadius = blurRadius)
    } else {
        this
    }

    return maybeBlurred
        .clip(shape)
        .background(
            brush = Brush.verticalGradient(listOf(topLuminosity, bottomTint)),
            shape = shape,
        )
        .border(
            width = 1.dp,
            brush = specularBrush,
            shape = shape,
        )
}

/**
 * API-safe Gaussian frosted-glass container for Split Control Center, Concorde Shelf,
 * Smart Sidebar, and Fluid Cloud sheets.
 *
 * Separates the blurred background frost layer (`Modifier.blur` on Android 12+ `SDK_INT >= S`)
 * from the unblurred foreground [content] layer so typography and icons remain razor-sharp,
 * while gracefully degrading to high-luminosity frosted translucency on API 29–30.
 */
@Composable
fun OxygenGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = OxygenShapes.controlCenterShape,
    blurRadius: Dp = 28.dp,
    glassColor: Color = OxygenTheme.colors.frostedGlass,
    specularBorderColor: Color = OxygenTheme.colors.glassSpecularBorder,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    backdropContent: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val specularBrush = Brush.verticalGradient(
        colors = listOf(
            specularBorderColor,
            specularBorderColor.copy(alpha = specularBorderColor.alpha * 0.30f),
            specularBorderColor.copy(alpha = specularBorderColor.alpha * 0.08f),
        ),
    )

    Box(
        modifier = modifier
            .clip(shape)
            .border(width = 1.dp, brush = specularBrush, shape = shape),
    ) {
        // Dedicated blurred backdrop & frosted fill layer (never blurs foreground text!)
        Box(
            modifier = Modifier
                .matchParentSize()
                .oxygenFrostedGlass(
                    shape = shape,
                    blurRadius = blurRadius,
                    glassColor = glassColor,
                    specularBorderColor = Color.Transparent,
                    blurThisNode = blurRadius > 0.dp,
                ),
        ) {
            backdropContent?.invoke(this)
        }

        // Crisp foreground content layer
        Box(
            modifier = Modifier.padding(contentPadding),
            content = content,
        )
    }
}
