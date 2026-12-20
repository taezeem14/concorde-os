package com.concorde.os.design.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.concorde.os.design.glass.oxygenFrostedGlass
import com.concorde.os.design.motion.SnappyLaunchSpring
import com.concorde.os.design.motion.fluidCloudSpring
import com.concorde.os.design.motion.oxygenPressScale
import com.concorde.os.design.motion.silkySpring
import com.concorde.os.design.motion.snappySpring
import com.concorde.os.design.theme.OxygenShapes
import com.concorde.os.design.theme.OxygenSpacing
import com.concorde.os.design.theme.OxygenTheme
import com.concorde.os.design.theme.RedOneText
import com.concorde.os.design.theme.oxygenOnAccent
import kotlin.math.roundToInt

/**
 * OxygenOS 16 `20.dp` rounded Settings & System grouped card container.
 *
 * Enforces generous `16.dp` horizontal padding and hairline separation in Light Mode
 * (inner dividers appear strictly via [OxygenHairlineDivider]).
 */
@Composable
fun OxygenGroupedCard(
    modifier: Modifier = Modifier,
    sectionTitle: String? = null,
    horizontalPadding: Dp = OxygenSpacing.cardInnerPadding,
    verticalPadding: Dp = 4.dp,
    containerColor: Color = OxygenTheme.colors.elevatedCard,
    content: @Composable ColumnScope.() -> Unit,
) {
    val lightBorder = if (!OxygenTheme.colors.isDark) {
        BorderStroke(width = 0.5.dp, color = Color(0x14000000))
    } else {
        null
    }

    Column(modifier = modifier.fillMaxWidth()) {
        if (!sectionTitle.isNullOrBlank()) {
            Text(
                text = sectionTitle,
                style = OxygenTheme.typography.labelMedium,
                color = OxygenTheme.colors.textSecondary,
                modifier = Modifier
                    .padding(
                        start = OxygenSpacing.cardInnerPadding,
                        bottom = 8.dp,
                    )
                    .semantics { heading() },
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = OxygenShapes.groupedCardShape,
            color = containerColor,
            border = lightBorder,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = horizontalPadding, vertical = verticalPadding),
                content = content,
            )
        }
    }
}

/**
 * Crisp `0.5.dp` (minimum 1 physical pixel) hairline divider strictly for separating items
 * inside an [OxygenGroupedCard].
 */
@Composable
fun OxygenHairlineDivider(
    modifier: Modifier = Modifier,
    startIndent: Dp = 0.dp,
    endIndent: Dp = 0.dp,
    color: Color = OxygenTheme.colors.hairlineDivider,
) {
    val minOnePx = with(LocalDensity.current) { 1.toDp() }
    val effectiveThickness = if (OxygenSpacing.hairline >= minOnePx) {
        OxygenSpacing.hairline
    } else {
        minOnePx
    }
    HorizontalDivider(
        modifier = modifier.padding(start = startIndent, end = endIndent),
        thickness = effectiveThickness,
        color = color,
    )
}

/**
 * OxygenOS 16 Settings list row featuring a signature circular colored icon badge,
 * primary title, optional subtitle, and trailing value, [OxygenSwitch], or chevron.
 */
@Composable
fun OxygenSettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = Color.Unspecified,
    iconBadgeColor: Color = OxygenTheme.colors.oxygenBlue,
    trailingValue: String? = null,
    checked: Boolean? = null,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    switchActiveColor: Color = OxygenTheme.colors.oxygenBlue,
    showChevron: Boolean = checked == null && onCheckedChange == null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val resolvedIconTint = if (iconTint == Color.Unspecified) {
        oxygenOnAccent(iconBadgeColor)
    } else {
        iconTint
    }
    val resolvedShowChevron = showChevron && checked == null && onCheckedChange == null
    val isRowToggleable = onClick == null && checked != null && onCheckedChange != null
    val hasTrailingElement = trailingContent != null ||
        !trailingValue.isNullOrBlank() ||
        checked != null ||
        resolvedShowChevron
    val contentAlpha = if (enabled) 1f else 0.48f

    val interactionModifier = when {
        isRowToggleable -> Modifier.toggleable(
            value = checked!!,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange!!,
        )
        enabled && onClick != null -> Modifier.clickable(onClick = onClick)
        else -> Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .then(interactionModifier)
            .padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .alpha(contentAlpha)
                    .clip(CircleShape)
                    .background(iconBadgeColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = resolvedIconTint,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(contentAlpha),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = title,
                style = OxygenTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = OxygenTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = OxygenTheme.typography.bodySmall,
                    color = OxygenTheme.colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (hasTrailingElement) {
            Spacer(modifier = Modifier.width(12.dp))
        }

        if (trailingContent != null) {
            Box(modifier = Modifier.alpha(contentAlpha)) {
                trailingContent()
            }
        } else if (hasTrailingElement) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!trailingValue.isNullOrBlank()) {
                    Text(
                        text = trailingValue,
                        style = OxygenTheme.typography.bodyMedium,
                        color = OxygenTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = 140.dp)
                            .alpha(contentAlpha),
                    )
                    if (resolvedShowChevron || checked != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                }
                if (checked != null) {
                    val switchEnabled = enabled && onCheckedChange != null
                    OxygenSwitch(
                        checked = checked,
                        onCheckedChange = { newValue -> onCheckedChange?.invoke(newValue) },
                        modifier = if (isRowToggleable) Modifier.clearAndSetSemantics {} else Modifier,
                        enabled = switchEnabled,
                        interactive = !isRowToggleable,
                        activeColor = switchActiveColor,
                    )
                } else if (resolvedShowChevron) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = OxygenTheme.colors.textTertiary,
                        modifier = Modifier
                            .size(20.dp)
                            .alpha(contentAlpha),
                    )
                }
            }
        }
    }
}

/**
 * OxygenOS 16 **Fluid Cloud (Live Alerts)** top-center interactive dynamic capsule.
 *
 * Smoothly morphs between a compact live status pill and an expanded interactive action card
 * using [fluidCloudSpring] (`stiffness = 440f, dampingRatio = 0.82f`).
 */
@Composable
fun FluidCloudPill(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    expanded: Boolean = false,
    onToggleExpand: () -> Unit = {},
    accentColor: Color = OxygenTheme.colors.signatureRed,
    leadingIcon: ImageVector? = null,
    progress: Float? = null,
    livePulse: Boolean = true,
    actions: List<String> = emptyList(),
    onActionClick: (String) -> Unit = {},
    expandedContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val cornerRadius by animateDpAsState(
        targetValue = if (expanded) 26.dp else 50.dp,
        animationSpec = fluidCloudSpring(),
        label = "FluidCloudCornerRadius",
    )
    val shape = RoundedCornerShape(cornerRadius)
    val safeProgress = progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)

    val pulseAlpha = if (livePulse && !expanded) {
        val pulseTransition = rememberInfiniteTransition(label = "FluidCloudLiveDot")
        val animatedAlpha by pulseTransition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 950, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "FluidCloudPulseAlpha",
        )
        animatedAlpha
    } else {
        1f
    }

    val pillFill = if (OxygenTheme.colors.isDark) {
        Color(0xE6101014)
    } else {
        Color(0xF0151519) // Authentic Fluid Cloud remains sleek obsidian capsule even in Light Mode
    }

    Box(
        modifier = modifier
            .padding(horizontal = 12.dp)
            .then(
                if (expanded) {
                    Modifier
                        .widthIn(max = 368.dp)
                        .fillMaxWidth()
                } else {
                    Modifier.widthIn(max = 280.dp)
                },
            )
            .oxygenFrostedGlass(
                shape = shape,
                blurRadius = 0.dp,
                glassColor = pillFill,
                specularBorderColor = Color(0x2EFFFFFF),
            )
            .clickable(onClick = onToggleExpand)
            .padding(
                horizontal = if (expanded) 16.dp else 14.dp,
                vertical = if (expanded) 14.dp else 8.dp,
            ),
    ) {
        AnimatedContent(
            targetState = expanded,
            transitionSpec = {
                (fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(140)))
                    .using(SizeTransform(clip = false) { _, _ -> fluidCloudSpring() })
            },
            label = "FluidCloudContent",
        ) { isExpanded ->
            if (!isExpanded) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (leadingIcon != null) {
                        Box(modifier = Modifier.size(18.dp)) {
                            Icon(
                                imageVector = leadingIcon,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier
                                    .size(16.dp)
                                    .align(Alignment.Center),
                            )
                            if (livePulse) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .align(Alignment.TopEnd)
                                        .clip(CircleShape)
                                        .background(accentColor.copy(alpha = pulseAlpha)),
                                )
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    accentColor.copy(alpha = if (livePulse) pulseAlpha else 1f),
                                ),
                        )
                    }

                    RedOneText(
                        text = title,
                        style = OxygenTheme.typography.labelLarge,
                        baseColor = Color(0xFFF5F5F7),
                        redColor = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )

                    if (safeProgress != null) {
                        val pct = (safeProgress * 100f).roundToInt()
                        RedOneText(
                            text = "$pct%",
                            style = OxygenTheme.typography.labelSmall,
                            baseColor = Color(0xFFB4B4BE),
                            redColor = accentColor,
                        )
                    } else if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = OxygenTheme.typography.labelSmall,
                            color = Color(0xFFA0A0AA),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 96.dp),
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(accentColor.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (leadingIcon != null) {
                                Icon(
                                    imageVector = leadingIcon,
                                    contentDescription = null,
                                    tint = accentColor,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(accentColor),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            RedOneText(
                                text = title,
                                style = OxygenTheme.typography.titleSmall,
                                baseColor = Color(0xFFF5F5F7),
                                redColor = accentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    style = OxygenTheme.typography.bodySmall,
                                    color = Color(0xFFA8A8B3),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (safeProgress != null) {
                        val animatedProgress by animateFloatAsState(
                            targetValue = safeProgress,
                            animationSpec = silkySpring(),
                            label = "FluidCloudProgress",
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(CircleShape)
                                .background(Color(0x29FFFFFF)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(animatedProgress.coerceIn(0f, 1f))
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .background(accentColor),
                            )
                        }
                    }

                    if (actions.isNotEmpty()) {
                        val actionRows = actions.withIndex().chunked(2)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            actionRows.forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    rowItems.forEach { indexedAction ->
                                        val isPrimary = indexedAction.index == 0
                                        val actionLabel = indexedAction.value
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 40.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (isPrimary) accentColor else Color(0x24FFFFFF),
                                                )
                                                .clickable { onActionClick(actionLabel) }
                                                .padding(vertical = 8.dp, horizontal = 10.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = actionLabel,
                                                style = OxygenTheme.typography.labelMedium,
                                                color = if (isPrimary) oxygenOnAccent(accentColor) else Color.White,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    expandedContent?.invoke(this)
                }
            }
        }
    }
}

/**
 * Iconic OnePlus OxygenOS 16 `24.dp` Bento specification tile for `"About ConcordeOS"` 2x2 grids
 * and Trinity Engine hardware cards.
 *
 * Automatically highlights `'1'` digits in [value] via [RedOneText] when [useRedOneValue] is enabled.
 */
@Composable
fun OxygenBentoTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    accentColor: Color = OxygenTheme.colors.signatureRed,
    useRedOneValue: Boolean = true,
    progress: Float? = null,
    containerColor: Color = OxygenTheme.colors.elevatedCard,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    footerContent: (@Composable () -> Unit)? = null,
) {
    val safeProgress = progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    val tileContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(contentPadding),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = label,
                    style = OxygenTheme.typography.labelMedium,
                    color = OxygenTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (icon != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(accentColor.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (useRedOneValue) {
                RedOneText(
                    text = value,
                    style = OxygenTheme.typography.titleLarge,
                    baseColor = OxygenTheme.colors.textPrimary,
                    redColor = OxygenTheme.colors.signatureRed,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = value,
                    style = OxygenTheme.typography.titleLarge,
                    color = OxygenTheme.colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = OxygenTheme.typography.bodySmall,
                    color = OxygenTheme.colors.textTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (safeProgress != null) {
                Spacer(modifier = Modifier.height(10.dp))
                val animatedProgress by animateFloatAsState(
                    targetValue = safeProgress,
                    animationSpec = silkySpring(),
                    label = "BentoProgress",
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(OxygenTheme.colors.secondaryContainer),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedProgress.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(accentColor),
                    )
                }
            }

            if (footerContent != null) {
                Spacer(modifier = Modifier.height(10.dp))
                footerContent()
            }
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = OxygenShapes.bentoShape,
            color = containerColor,
            tonalElevation = 0.dp,
            content = tileContent,
        )
    } else {
        Surface(
            modifier = modifier,
            shape = OxygenShapes.bentoShape,
            color = containerColor,
            tonalElevation = 0.dp,
            content = tileContent,
        )
    }
}

/**
 * Sleek OxygenOS 16 pill toggle switch using Signature Red (`#EB0028`) or Oxygen Blue (`#1A73E8`)
 * active track and [SnappyLaunchSpring] thumb physics.
 */
@Composable
fun OxygenSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    activeColor: Color = OxygenTheme.colors.oxygenBlue,
    interactive: Boolean = true,
) {
    val isDark = OxygenTheme.colors.isDark
    val interactionSource = remember { MutableInteractionSource() }
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled && checked -> activeColor.copy(alpha = 0.35f)
            !enabled && isDark -> Color(0xFF222228)
            !enabled -> Color(0xFFE4E4EA)
            checked -> activeColor
            isDark -> Color(0xFF2C2C32)
            else -> Color(0xFFC6C6CF)
        },
        animationSpec = tween(durationMillis = 150),
        label = "OxygenSwitchTrack",
    )

    val isPressed by interactionSource.collectIsPressedAsState()
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) {
            if (isPressed && enabled) 20.dp else 23.dp
        } else {
            3.dp
        },
        animationSpec = snappySpring(),
        label = "OxygenSwitchThumbOffset",
    )
    // OxygenOS 16 fluid pill stretch while finger is held on the toggle
    val thumbWidth by animateDpAsState(
        targetValue = if (isPressed && enabled) 25.dp else 22.dp,
        animationSpec = snappySpring(),
        label = "OxygenSwitchThumbWidth",
    )

    val thumbBorderColor = when {
        !enabled -> Color(0x26000000)
        !checked && !isDark -> Color(0x33000000)
        !checked -> Color(0x26000000)
        !isDark -> Color(0x14000000)
        else -> Color.Transparent
    }

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .then(
                if (interactive) {
                    Modifier.toggleable(
                        value = checked,
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        role = Role.Switch,
                        onValueChange = onCheckedChange,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(48.dp)
                .height(28.dp)
                .clip(CircleShape)
                .background(trackColor),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .width(thumbWidth)
                    .height(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (enabled) Color.White else Color.White.copy(alpha = 0.78f),
                    )
                    .then(
                        if (thumbBorderColor.alpha > 0f) {
                            Modifier.border(width = 1.dp, color = thumbBorderColor, shape = CircleShape)
                        } else {
                            Modifier
                        },
                    ),
            )
        }
    }
}

/**
 * Adaptive squircle (`16.dp`) app icon renderer supporting OxygenOS 16's **Auto Dark Icon**
 * surface darkening and glyph luminosity tinting.
 */
@Composable
fun AutoDarkAppIcon(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    painter: Painter? = null,
    accentColor: Color = OxygenTheme.colors.oxygenBlue,
    autoDarkEnabled: Boolean = OxygenTheme.colors.isDark,
    tileSize: Dp = 56.dp,
    cornerRadius: Dp = OxygenShapes.resizableIconRadius,
    onClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val backgroundBrush = if (autoDarkEnabled) {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF222228),
                Color(0xFF151519),
            ),
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                accentColor,
                accentColor.copy(
                    red = (accentColor.red * 0.82f),
                    green = (accentColor.green * 0.82f),
                    blue = (accentColor.blue * 0.82f),
                ),
            ),
        )
    }

    val borderStrokeColor = if (autoDarkEnabled) {
        accentColor.copy(alpha = 0.30f)
    } else {
        Color.White.copy(alpha = 0.22f)
    }

    val glyphTint = if (autoDarkEnabled) {
        Color(
            red = (accentColor.red * 0.78f + 0.22f).coerceIn(0f, 1f),
            green = (accentColor.green * 0.78f + 0.22f).coerceIn(0f, 1f),
            blue = (accentColor.blue * 0.78f + 0.22f).coerceIn(0f, 1f),
            alpha = 1f,
        )
    } else {
        oxygenOnAccent(accentColor)
    }

    // Lift dark monochrome glyphs into crisp mid-light slate (~5.6:1 on dark tiles) while keeping
    // light/white glyphs bright and hue order intact.
    val autoDarkMatrix = remember(autoDarkEnabled) {
        if (autoDarkEnabled) {
            ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        0.42f, 0f, 0f, 0f, 148f,
                        0f, 0.42f, 0f, 0f, 148f,
                        0f, 0f, 0.42f, 0f, 152f,
                        0f, 0f, 0f, 1f, 0f,
                    ),
                ),
            )
        } else {
            null
        }
    }

    val density = LocalDensity.current
    val monogramFontSize = with(density) { (tileSize * 0.36f).toSp() }
    val monogramLineHeight = with(density) { (tileSize * 0.42f).toSp() }

    val iconInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(tileSize)
            .then(
                if (onClick != null) {
                    Modifier.oxygenPressScale(iconInteraction, pressedScale = 0.90f)
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(brush = backgroundBrush, shape = shape)
            .border(width = 1.dp, color = borderStrokeColor, shape = shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = iconInteraction,
                        indication = androidx.compose.material3.ripple(bounded = true),
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        when {
            painter != null -> {
                Image(
                    painter = painter,
                    contentDescription = label,
                    colorFilter = autoDarkMatrix,
                    alpha = 0.96f,
                    modifier = Modifier.size(tileSize * 0.56f),
                )
            }
            icon != null -> {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = glyphTint,
                    modifier = Modifier.size(tileSize * 0.48f),
                )
            }
            else -> {
                val monogram = label.trim().take(1).uppercase().ifEmpty { "C" }
                RedOneText(
                    text = monogram,
                    style = OxygenTheme.typography.titleLarge.copy(
                        fontSize = monogramFontSize,
                        lineHeight = monogramLineHeight,
                    ),
                    baseColor = glyphTint,
                    redColor = OxygenTheme.colors.signatureRed,
                )
            }
        }
    }
}

/**
 * Animated vertical rolling-digit counter matching OxygenOS 16's live FPS, RAM, clock, and
 * uptime readouts (automatically renders `'1'` digits in `#EB0028` via [RedOneText]).
 */
@Composable
fun AnimatedRedOneCounter(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    baseColor: Color = OxygenTheme.colors.textPrimary,
    redColor: Color = OxygenTheme.colors.signatureRed,
) {
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            (slideInVertically(animationSpec = snappySpring()) { it / 2 } + fadeIn(tween(150))) togetherWith
                (slideOutVertically(animationSpec = snappySpring()) { -it / 2 } + fadeOut(tween(120)))
        },
        modifier = modifier,
        label = "AnimatedRedOneCounter",
    ) { value ->
        RedOneText(
            text = value,
            style = style,
            baseColor = baseColor,
            redColor = redColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
