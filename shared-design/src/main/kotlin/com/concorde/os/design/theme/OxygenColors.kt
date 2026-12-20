package com.concorde.os.design.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * ConcordeOS (OxygenOS 16 Edition) color token palette.
 *
 * Implements dual native themes:
 * - Pure OLED Dark Mode (`#000000` canvas, `#141416` elevated cards, frosted luminous glass)
 * - Crisp Ceramic Light Mode (`#F7F7F9` alabaster canvas, `#FFFFFF` elevated cards)
 */
@Immutable
data class OxygenColorTokens(
    val canvas: Color,
    val elevatedCard: Color,
    val secondaryContainer: Color,
    val frostedGlass: Color,
    val glassSpecularBorder: Color,
    val signatureRed: Color,
    val oxygenBlue: Color,
    val trinityEmerald: Color,
    val warningAmber: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val hairlineDivider: Color,
    val isDark: Boolean,
)

/**
 * Pure OLED Default Dark Mode palette (`rgba(28, 28, 32, 0.72)` frosted glass).
 */
val DarkOxygenPalette = OxygenColorTokens(
    canvas = Color(0xFF000000),
    elevatedCard = Color(0xFF141416),
    secondaryContainer = Color(0xFF1F1F23),
    frostedGlass = Color(0xB81C1C20),
    glassSpecularBorder = Color(0x1AFFFFFF),
    signatureRed = Color(0xFFEB0028),
    oxygenBlue = Color(0xFF1A73E8),
    trinityEmerald = Color(0xFF1DB954),
    warningAmber = Color(0xFFF5A623),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFF9E9EA6),
    textTertiary = Color(0xFF6E6E77),
    hairlineDivider = Color(0x1FFFFFFF),
    isDark = true,
)

/**
 * Crisp Ceramic Light Mode palette (`rgba(255, 255, 255, 0.75)` frosted glass).
 */
val LightOxygenPalette = OxygenColorTokens(
    canvas = Color(0xFFF7F7F9),
    elevatedCard = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEFEFF2),
    frostedGlass = Color(0xBFFFFFFF),
    glassSpecularBorder = Color(0x66FFFFFF),
    signatureRed = Color(0xFFEB0028),
    oxygenBlue = Color(0xFF1A73E8),
    trinityEmerald = Color(0xFF1DB954),
    warningAmber = Color(0xFFF5A623),
    textPrimary = Color(0xFF111114),
    textSecondary = Color(0xFF686873),
    textTertiary = Color(0xFF9494A0),
    hairlineDivider = Color(0x14000000),
    isDark = false,
)

val LocalOxygenColors = staticCompositionLocalOf { DarkOxygenPalette }

internal fun OxygenColorTokens.toMaterialColorScheme(): ColorScheme {
    return if (isDark) {
        darkColorScheme(
            primary = signatureRed,
            onPrimary = Color.White,
            primaryContainer = secondaryContainer,
            onPrimaryContainer = textPrimary,
            secondary = oxygenBlue,
            onSecondary = Color.White,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = textPrimary,
            tertiary = trinityEmerald,
            onTertiary = Color.Black,
            background = canvas,
            onBackground = textPrimary,
            surface = elevatedCard,
            onSurface = textPrimary,
            surfaceVariant = secondaryContainer,
            onSurfaceVariant = textSecondary,
            outline = hairlineDivider,
            outlineVariant = glassSpecularBorder,
            error = signatureRed,
            onError = Color.White,
        )
    } else {
        lightColorScheme(
            primary = signatureRed,
            onPrimary = Color.White,
            primaryContainer = secondaryContainer,
            onPrimaryContainer = textPrimary,
            secondary = oxygenBlue,
            onSecondary = Color.White,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = textPrimary,
            tertiary = trinityEmerald,
            onTertiary = Color.White,
            background = canvas,
            onBackground = textPrimary,
            surface = elevatedCard,
            onSurface = textPrimary,
            surfaceVariant = secondaryContainer,
            onSurfaceVariant = textSecondary,
            outline = hairlineDivider,
            outlineVariant = glassSpecularBorder,
            error = signatureRed,
            onError = Color.White,
        )
    }
}
