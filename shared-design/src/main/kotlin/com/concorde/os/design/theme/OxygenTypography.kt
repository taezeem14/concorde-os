package com.concorde.os.design.theme

import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.concorde.os.design.R

/**
 * Bundled static Neo-Grotesque OxygenOS 16 typeface (`One Sans` inspired).
 */
val OneSansFontFamily: FontFamily = FontFamily(
    Font(resId = R.font.one_sans_light, weight = FontWeight.Light),
    Font(resId = R.font.one_sans_regular, weight = FontWeight.Normal),
    Font(resId = R.font.one_sans_medium, weight = FontWeight.Medium),
    Font(resId = R.font.one_sans_semibold, weight = FontWeight.SemiBold),
    Font(resId = R.font.one_sans_bold, weight = FontWeight.Bold),
)

/**
 * Bundled static editorial display serif for Flux Themes 2.0 clocks.
 */
val FluxSerifFontFamily: FontFamily = FontFamily(
    Font(resId = R.font.flux_serif_regular, weight = FontWeight.Normal),
)

/**
 * Bundled static monospace typeface for logs, root prompts, and hardware telemetry readouts.
 */
val ConcordeMonoFontFamily: FontFamily = FontFamily(
    Font(resId = R.font.concorde_mono_regular, weight = FontWeight.Normal),
    Font(resId = R.font.concorde_mono_medium, weight = FontWeight.Medium),
    Font(resId = R.font.concorde_mono_bold, weight = FontWeight.Bold),
)

/**
 * Flux Themes 2.0 clock font family selector for Lock Screen, Shelf, and Hero banners.
 */
enum class FluxClockFontStyle {
    ONE_SANS,
    FLUX_SERIF,
    ;

    fun toFontFamily(): FontFamily = when (this) {
        ONE_SANS -> OneSansFontFamily
        FLUX_SERIF -> FluxSerifFontFamily
    }
}

/**
 * Geometric Neo-Grotesque OxygenOS 16 typography (`One Sans` inspired) with crisp tabular
 * numerals (`tnum`) enabled on numeric/display styles so clocks, FPS HUDs, and RAM counters
 * never jitter horizontally.
 */
val OneSansTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.Light,
        fontSize = 60.sp,
        lineHeight = 66.sp,
        letterSpacing = (-1.5).sp,
        fontFeatureSettings = "tnum",
    ),
    displayMedium = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.Light,
        fontSize = 46.sp,
        lineHeight = 52.sp,
        letterSpacing = (-1.0).sp,
        fontFeatureSettings = "tnum",
    ),
    displaySmall = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 36.sp,
        lineHeight = 42.sp,
        letterSpacing = (-0.5).sp,
        fontFeatureSettings = "tnum",
    ),
    headlineLarge = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.4).sp,
        fontFeatureSettings = "tnum",
    ),
    headlineMedium = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.25).sp,
        fontFeatureSettings = "tnum",
    ),
    headlineSmall = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.15).sp,
        fontFeatureSettings = "tnum",
    ),
    titleLarge = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.sp,
        fontFeatureSettings = "tnum",
    ),
    titleMedium = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.05.sp,
        fontFeatureSettings = "tnum",
    ),
    titleSmall = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
        fontFeatureSettings = "tnum",
    ),
    bodyLarge = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp,
        fontFeatureSettings = "tnum",
    ),
    bodyMedium = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.15.sp,
        fontFeatureSettings = "tnum",
    ),
    bodySmall = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
        fontFeatureSettings = "tnum",
    ),
    labelLarge = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.15.sp,
        fontFeatureSettings = "tnum",
    ),
    labelMedium = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.35.sp,
        fontFeatureSettings = "tnum",
    ),
    labelSmall = TextStyle(
        fontFamily = OneSansFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.45.sp,
        fontFeatureSettings = "tnum",
    ),
)

/**
 * Coalesced text span representing either consecutive `'1'` digits (rendered in Signature Red `#EB0028`)
 * or consecutive non-`'1'` characters.
 */
@Immutable
data class RedOneSegment(
    val text: String,
    val isRedOne: Boolean,
)

/**
 * Pure Kotlin formatter implementing the iconic OnePlus / OxygenOS 16 Red `'1'` typography rule.
 */
object RedOneFormatter {
    /**
     * Splits [input] into minimal coalesced [RedOneSegment] runs where every `'1'` character
     * belongs to an `isRedOne == true` segment and all other characters belong to `isRedOne == false` segments.
     */
    fun parseRedOneSegments(input: String): List<RedOneSegment> {
        if (input.isEmpty()) return emptyList()

        val segments = ArrayList<RedOneSegment>(4)
        var runStart = 0
        var currentIsOne = input[0] == '1'

        for (index in 1 until input.length) {
            val charIsOne = input[index] == '1'
            if (charIsOne != currentIsOne) {
                segments.add(
                    RedOneSegment(
                        text = input.substring(runStart, index),
                        isRedOne = currentIsOne,
                    ),
                )
                runStart = index
                currentIsOne = charIsOne
            }
        }
        segments.add(
            RedOneSegment(
                text = input.substring(runStart, input.length),
                isRedOne = currentIsOne,
            ),
        )
        return segments
    }

    /**
     * Builds an [AnnotatedString] coloring every `'1'` character with [redColor] and all other
     * characters with [baseColor].
     */
    fun buildRedOneAnnotatedString(
        input: String,
        redColor: Color = Color(0xFFEB0028),
        baseColor: Color = Color.Unspecified,
    ): AnnotatedString = buildAnnotatedString {
        for (segment in parseRedOneSegments(input)) {
            val spanColor = if (segment.isRedOne) redColor else baseColor
            if (spanColor != Color.Unspecified) {
                withStyle(SpanStyle(color = spanColor)) {
                    append(segment.text)
                }
            } else {
                append(segment.text)
            }
        }
    }
}

private fun appendTabularNums(existing: String?): String {
    if (existing.isNullOrBlank()) return "tnum"
    val hasTnum = existing
        .split(',')
        .any { token ->
            val featureTag = token.trim().trim('\'', '"').substringBefore(' ')
            featureTag.equals("tnum", ignoreCase = true)
        }
    return if (hasTnum) existing else "$existing, tnum"
}

/**
 * Renders text where every `'1'` digit is automatically highlighted in OxygenOS Signature Red (`#EB0028`),
 * while all other characters render in [baseColor].
 */
@Composable
fun RedOneText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = OxygenTheme.typography.titleMedium,
    baseColor: Color = OxygenTheme.colors.textPrimary,
    redColor: Color = OxygenTheme.colors.signatureRed,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val annotatedText = remember(text, redColor, baseColor) {
        RedOneFormatter.buildRedOneAnnotatedString(
            input = text,
            redColor = redColor,
            baseColor = baseColor,
        )
    }
    val mergedStyle = style.copy(
        fontWeight = fontWeight ?: style.fontWeight,
        fontFeatureSettings = appendTabularNums(style.fontFeatureSettings),
    )
    Text(
        text = annotatedText,
        modifier = modifier,
        style = mergedStyle,
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = overflow,
    )
}

/**
 * Iconic OxygenOS 16 Lock Screen / Concorde Shelf / Flux Themes 2.0 clock display
 * rendering every `'1'` numeral in `#EB0028` with tabular alignment and configurable [FluxClockFontStyle].
 */
@Composable
fun OnePlusClockText(
    timeText: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 64.sp,
    fontStyle: FluxClockFontStyle = OxygenTheme.fluxClockFont,
    fontWeight: FontWeight = FontWeight.Light,
    baseColor: Color = OxygenTheme.colors.textPrimary,
    redColor: Color = OxygenTheme.colors.signatureRed,
    letterSpacing: TextUnit = (-0.023).em,
    textAlign: TextAlign? = null,
) {
    val effectiveWeight = if (fontStyle == FluxClockFontStyle.FLUX_SERIF) {
        FontWeight.Normal
    } else {
        fontWeight
    }
    val lineHeightMultiplier = if (fontStyle == FluxClockFontStyle.FLUX_SERIF) 1.25f else 1.18f
    val computedLineHeight = if (fontSize.isSp) {
        fontSize * lineHeightMultiplier
    } else {
        TextUnit.Unspecified
    }
    val annotatedTime = remember(timeText, redColor, baseColor) {
        RedOneFormatter.buildRedOneAnnotatedString(
            input = timeText,
            redColor = redColor,
            baseColor = baseColor,
        )
    }
    val clockStyle = TextStyle(
        fontFamily = fontStyle.toFontFamily(),
        fontWeight = effectiveWeight,
        fontSize = fontSize,
        lineHeight = computedLineHeight,
        letterSpacing = letterSpacing,
        fontFeatureSettings = "tnum",
    )
    Text(
        text = annotatedTime,
        modifier = modifier,
        style = clockStyle,
        textAlign = textAlign,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
