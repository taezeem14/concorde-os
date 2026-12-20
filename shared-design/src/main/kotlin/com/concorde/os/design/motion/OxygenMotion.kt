package com.concorde.os.design.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.concorde.os.design.theme.OxygenTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sign

/**
 * Parallel Processing 2.0 physics constants and spring presets replicating OnePlus OxygenOS 16.
 */
object OxygenMotion {
    const val SNAPPY_LAUNCH_STIFFNESS: Float = 520f
    const val SNAPPY_LAUNCH_DAMPING: Float = 0.86f

    const val SILKY_SETTLE_STIFFNESS: Float = 320f
    const val SILKY_SETTLE_DAMPING: Float = 0.92f

    const val FLUID_CLOUD_EXPAND_STIFFNESS: Float = 440f
    const val FLUID_CLOUD_EXPAND_DAMPING: Float = 0.82f

    /**
     * Logarithmic rubber-band damping formula mapping unbounded drag [rawDeltaPx]
     * smoothly into `(-maxStretchPx, +maxStretchPx)`.
     */
    fun computeRubberBandDisplacement(rawDeltaPx: Float, maxStretchPx: Float): Float {
        if (rawDeltaPx == 0f || maxStretchPx <= 0f) return 0f
        val normalized = abs(rawDeltaPx) / maxStretchPx
        val damped = 1f - (1f / (1f + ln(1f + normalized)))
        return sign(rawDeltaPx) * maxStretchPx * damped
    }
}

val SnappyLaunchSpring: SpringSpec<Float> = spring(
    stiffness = OxygenMotion.SNAPPY_LAUNCH_STIFFNESS,
    dampingRatio = OxygenMotion.SNAPPY_LAUNCH_DAMPING,
)

fun <T> snappySpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
    stiffness = OxygenMotion.SNAPPY_LAUNCH_STIFFNESS,
    dampingRatio = OxygenMotion.SNAPPY_LAUNCH_DAMPING,
    visibilityThreshold = visibilityThreshold,
)

val SilkySettleSpring: SpringSpec<Float> = spring(
    stiffness = OxygenMotion.SILKY_SETTLE_STIFFNESS,
    dampingRatio = OxygenMotion.SILKY_SETTLE_DAMPING,
)

fun <T> silkySpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
    stiffness = OxygenMotion.SILKY_SETTLE_STIFFNESS,
    dampingRatio = OxygenMotion.SILKY_SETTLE_DAMPING,
    visibilityThreshold = visibilityThreshold,
)

val FluidCloudExpandSpring: SpringSpec<Float> = spring(
    stiffness = OxygenMotion.FLUID_CLOUD_EXPAND_STIFFNESS,
    dampingRatio = OxygenMotion.FLUID_CLOUD_EXPAND_DAMPING,
)

fun <T> fluidCloudSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
    stiffness = OxygenMotion.FLUID_CLOUD_EXPAND_STIFFNESS,
    dampingRatio = OxygenMotion.FLUID_CLOUD_EXPAND_DAMPING,
    visibilityThreshold = visibilityThreshold,
)

/**
 * Parallel Processing 2.0 interruptible transition controller wrapping [Animatable].
 *
 * Allows an in-flight app launch, Control Center pull, or Shelf transition to be redirected
 * mid-animation without snapping or resetting momentum (`initialVelocity = currentVelocity`).
 */
class InterruptibleTransitionController(
    initialProgress: Float = 0f,
) {
    val animatable: Animatable<Float, AnimationVector1D> = Animatable(initialProgress)

    val progress: Float
        get() = animatable.value

    val currentVelocity: Float
        get() = animatable.velocity

    val targetProgress: Float
        get() = animatable.targetValue

    val isRunning: Boolean
        get() = animatable.isRunning

    /**
     * Redirects the transition mid-flight toward [target], preserving [initialVelocity]
     * (which defaults to [currentVelocity]) for seamless momentum continuity.
     */
    suspend fun redirectTo(
        target: Float,
        initialVelocity: Float = currentVelocity,
        springSpec: SpringSpec<Float> = SnappyLaunchSpring,
    ) {
        animatable.animateTo(
            targetValue = target.coerceIn(0f, 1f),
            animationSpec = springSpec,
            initialVelocity = initialVelocity,
        )
    }

    /**
     * Updates live gesture drag progress directly during finger tracking.
     */
    suspend fun snapTo(progressValue: Float) {
        animatable.snapTo(progressValue.coerceIn(0f, 1f))
    }

    /**
     * Settles to `1f` (expanded/open) or `0f` (closed) factoring in both current position
     * and fling velocity (`units/sec`).
     */
    suspend fun settleFromGesture(
        gestureVelocity: Float = currentVelocity,
        threshold: Float = 0.48f,
    ) {
        val safeVelocity = if (gestureVelocity.isFinite()) gestureVelocity else 0f
        val projected = progress + (safeVelocity * 0.12f)
        val destination = if (projected >= threshold) 1f else 0f
        redirectTo(
            target = destination,
            initialVelocity = safeVelocity,
            springSpec = if (destination == 1f) SnappyLaunchSpring else SilkySettleSpring,
        )
    }
}

@Composable
fun rememberInterruptibleTransition(initialProgress: Float = 0f): InterruptibleTransitionController {
    return remember { InterruptibleTransitionController(initialProgress) }
}

/**
 * Shared-bounds icon-to-window morphing helper interpolating scale, opacity, and continuous
 * corner radius (`16.dp` resizable icon tile -> `24.dp` floating window / card).
 */
fun Modifier.oxygenSharedWindowTransition(
    progress: Float,
    originCornerRadius: Dp = 16.dp,
    targetCornerRadius: Dp = 24.dp,
    minScale: Float = 0.86f,
): Modifier {
    val clamped = progress.coerceIn(0f, 1f)
    val radius = lerp(originCornerRadius, targetCornerRadius, clamped)
    val scale = minScale + (1f - minScale) * clamped
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            alpha = clamped
        }
        .clip(RoundedCornerShape(radius))
}

/**
 * OxygenOS 16 tactile vertical rubber-band overscroll modifier (density-independent [Dp] bound).
 *
 * Applies logarithmic stretch resistance when scrolling past top/bottom bounds and settles
 * back smoothly via [SilkySettleSpring].
 */
fun Modifier.oxygenRubberBandOverscroll(
    maxStretch: Dp = 48.dp,
): Modifier = composed {
    val maxStretchPx = with(LocalDensity.current) { maxStretch.toPx() }
    oxygenRubberBandOverscrollImpl(maxStretchPx = maxStretchPx)
}

/**
 * Pixel-bounded overload of [oxygenRubberBandOverscroll] retained for source compatibility.
 */
fun Modifier.oxygenRubberBandOverscroll(
    maxStretchPx: Float,
): Modifier = composed {
    oxygenRubberBandOverscrollImpl(maxStretchPx = maxStretchPx)
}

@Composable
private fun Modifier.oxygenRubberBandOverscrollImpl(
    maxStretchPx: Float,
): Modifier {
    val scope = rememberCoroutineScope()
    val overscrollAnim = remember { Animatable(0f) }
    var rawAccumulatedPx by remember { mutableFloatStateOf(0f) }
    var snapJob by remember { mutableStateOf<Job?>(null) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    val safeMaxStretchPx = if (maxStretchPx.isFinite() && maxStretchPx > 0f) maxStretchPx else 0f
    val maxRawPx = safeMaxStretchPx * 4f

    DisposableEffect(safeMaxStretchPx) {
        onDispose {
            snapJob?.cancel()
            snapJob = null
            settleJob?.cancel()
            settleJob = null
            rawAccumulatedPx = 0f
            scope.launch { overscrollAnim.snapTo(0f) }
        }
    }

    if (safeMaxStretchPx <= 0f) {
        return this
    }

    val connection = remember(safeMaxStretchPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || rawAccumulatedPx == 0f || !available.y.isFinite()) {
                    return Offset.Zero
                }
                // Consume scroll moving back toward rest before forwarding to child list
                val opposing = (rawAccumulatedPx > 0f && available.y < 0f) ||
                    (rawAccumulatedPx < 0f && available.y > 0f)
                if (!opposing) return Offset.Zero

                snapJob?.cancel()
                settleJob?.cancel()
                val previousRaw = rawAccumulatedPx
                val updatedRaw = if (abs(available.y) >= abs(previousRaw)) {
                    0f
                } else {
                    (previousRaw + available.y).coerceIn(-maxRawPx, maxRawPx)
                }
                val consumedY = updatedRaw - previousRaw
                rawAccumulatedPx = updatedRaw
                val mapped = OxygenMotion.computeRubberBandDisplacement(updatedRaw, safeMaxStretchPx)
                snapJob = scope.launch { overscrollAnim.snapTo(mapped) }
                return Offset(0f, consumedY)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput || available.y == 0f || !available.y.isFinite()) {
                    return Offset.Zero
                }
                snapJob?.cancel()
                settleJob?.cancel()
                rawAccumulatedPx = (rawAccumulatedPx + available.y * 0.85f).coerceIn(-maxRawPx, maxRawPx)
                val mapped = OxygenMotion.computeRubberBandDisplacement(rawAccumulatedPx, safeMaxStretchPx)
                snapJob = scope.launch { overscrollAnim.snapTo(mapped) }
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (rawAccumulatedPx != 0f || abs(overscrollAnim.value) > 0.5f) {
                    snapJob?.cancel()
                    settleJob?.cancel()
                    rawAccumulatedPx = 0f
                    settleJob = scope.launch {
                        overscrollAnim.animateTo(
                            targetValue = 0f,
                            animationSpec = SilkySettleSpring,
                            initialVelocity = 0f,
                        )
                    }
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                snapJob?.cancel()
                settleJob?.cancel()
                val safeAvailY = if (available.y.isFinite()) available.y else 0f
                val flingKick = if (rawAccumulatedPx == 0f && abs(overscrollAnim.value) < 0.5f && abs(safeAvailY) > 350f) {
                    (safeAvailY * 0.04f).coerceIn(-safeMaxStretchPx * 0.55f, safeMaxStretchPx * 0.55f)
                } else {
                    0f
                }
                rawAccumulatedPx = 0f
                settleJob = scope.launch {
                    if (flingKick != 0f) {
                        overscrollAnim.animateTo(
                            targetValue = flingKick,
                            animationSpec = SnappyLaunchSpring,
                        )
                    }
                    overscrollAnim.animateTo(
                        targetValue = 0f,
                        animationSpec = SilkySettleSpring,
                        initialVelocity = 0f,
                    )
                }
                return Velocity.Zero
            }
        }
    }

    return this
        .nestedScroll(connection)
        .graphicsLayer {
            val rawOffset = overscrollAnim.value
            val offset = if (rawOffset.isFinite()) rawOffset else 0f
            translationY = offset
            scaleY = 1f + (abs(offset) / (safeMaxStretchPx * 20f))
        }
}

/**
 * OxygenOS 16 **"Ring"** refractive glass fingerprint / unlock shockwave composable.
 *
 * Renders concentric `#EB0028` Signature Red + theme-adaptive specular expanding shockwave ripples
 * driven by press-and-hold progress. Used for Argon2id + AES-256-GCM encrypted snapshot unlock
 * sheets and `concorde-sud` biometric/root grant confirmations.
 */
@Composable
fun RefractiveRingUnlock(
    onUnlocked: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Hold to Authenticate",
    holdDurationMs: Int = 820,
    enabled: Boolean = true,
    accentColor: Color = OxygenTheme.colors.signatureRed,
    sensorSize: Dp = 88.dp,
) {
    val currentOnUnlocked by rememberUpdatedState(onUnlocked)
    val currentEnabled by rememberUpdatedState(enabled)
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val holdProgress = remember { Animatable(0f) }
    val burstRipple = remember { Animatable(0f) }
    var isPressing by remember { mutableStateOf(false) }
    var isCompleting by remember { mutableStateOf(false) }
    var activeHoldJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(enabled) {
        if (!enabled) {
            activeHoldJob?.cancel()
            activeHoldJob = null
            isPressing = false
            isCompleting = false
            burstRipple.snapTo(0f)
            holdProgress.animateTo(0f, animationSpec = SilkySettleSpring)
        }
    }

    val idleWave = if (enabled) {
        val infiniteTransition = rememberInfiniteTransition(label = "RefractiveIdleHalo")
        val wave by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "RefractiveWavePhase",
        )
        wave
    } else {
        0f
    }

    val safeHoldDurationMs = holdDurationMs.coerceAtLeast(1)
    val isDark = OxygenTheme.colors.isDark
    val haloInk = if (isDark) Color.White else Color.Black
    val coreDiscEdge = if (isDark) Color(0xFF18181D).copy(alpha = 0.90f) else Color(0xFFF0F0F5).copy(alpha = 0.94f)
    val canvasSize = sensorSize * 2.15f
    val textSecondary = OxygenTheme.colors.textSecondary
    val textPrimary = OxygenTheme.colors.textPrimary
    val textTertiary = OxygenTheme.colors.textTertiary

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(canvasSize)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    if (label.isNotBlank()) {
                        contentDescription = label
                    }
                    if (!enabled) {
                        disabled()
                    } else {
                        onLongClick(label = label.ifBlank { "Authenticate" }) {
                            if (!isCompleting && currentEnabled) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                currentOnUnlocked()
                            }
                            true
                        }
                    }
                }
                .pointerInput(enabled, safeHoldDurationMs) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        if (!currentEnabled || isCompleting) {
                            waitForUpOrCancellation()
                            return@awaitEachGesture
                        }
                        isPressing = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val holdJob = scope.launch {
                            try {
                                burstRipple.snapTo(0f)
                                holdProgress.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(
                                        durationMillis = safeHoldDurationMs,
                                        easing = LinearEasing,
                                    ),
                                )
                                if (currentEnabled && !isCompleting && holdProgress.value >= 0.995f) {
                                    isCompleting = true
                                    try {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        burstRipple.animateTo(
                                            targetValue = 1f,
                                            animationSpec = tween(durationMillis = 360, easing = LinearEasing),
                                        )
                                        if (currentEnabled) {
                                            currentOnUnlocked()
                                        }
                                    } finally {
                                        holdProgress.snapTo(0f)
                                        burstRipple.snapTo(0f)
                                        isCompleting = false
                                    }
                                }
                            } finally {
                                if (activeHoldJob === coroutineContext[Job]) {
                                    activeHoldJob = null
                                }
                            }
                        }
                        activeHoldJob = holdJob
                        val upEvent = try {
                            waitForUpOrCancellation()
                        } finally {
                            isPressing = false
                        }
                        if (!isCompleting && (upEvent == null || holdProgress.value < 0.995f)) {
                            holdJob.cancel()
                            scope.launch {
                                holdProgress.animateTo(
                                    targetValue = 0f,
                                    animationSpec = SilkySettleSpring,
                                )
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val baseRadius = (sensorSize.toPx() * 0.5f).coerceAtLeast(8f)
                val maxRadius = (size.minDimension * 0.5f - 4.dp.toPx()).coerceAtLeast(baseRadius + 1f)
                val p = holdProgress.value

                // Idle ambient specular breathing ring (gated on enabled)
                if (enabled) {
                    val idleRadius = baseRadius + (maxRadius - baseRadius) * 0.45f * idleWave
                    val idleAlpha = (1f - idleWave) * if (isDark) 0.16f else 0.14f
                    drawCircle(
                        color = haloInk.copy(alpha = idleAlpha),
                        radius = idleRadius,
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }

                // Active press-and-hold concentric dual-stroke shockwave rings (accent + crisp inner halo)
                if (enabled && (p > 0.01f || isPressing)) {
                    for (ringIndex in 0 until 3) {
                        val phase = ((p * 1.8f + ringIndex * 0.33f) % 1f)
                        val rippleRadius = baseRadius + (maxRadius - baseRadius) * phase
                        val fade = (1f - phase).coerceIn(0f, 1f)
                        val ringStroke = (3.6f - phase * 2.2f).coerceAtLeast(1f).dp.toPx()
                        val innerRadius = (rippleRadius - ringStroke * 0.9f).coerceAtLeast(baseRadius)
                        val innerStroke = (ringStroke * 0.45f).coerceAtLeast(0.75.dp.toPx())

                        drawCircle(
                            color = accentColor.copy(alpha = fade * 0.92f),
                            radius = rippleRadius,
                            center = center,
                            style = Stroke(width = ringStroke),
                        )
                        drawCircle(
                            color = haloInk.copy(alpha = fade * if (isDark) 0.65f else 0.42f),
                            radius = innerRadius,
                            center = center,
                            style = Stroke(width = innerStroke),
                        )
                    }
                }

                // Completion shockwave burst
                if (burstRipple.value > 0f) {
                    val burst = burstRipple.value
                    val burstRadius = baseRadius + (maxRadius - baseRadius) * (0.4f + 0.6f * burst)
                    val burstStroke = (5f * (1f - burst) + 1f).dp.toPx()
                    drawCircle(
                        color = accentColor.copy(alpha = (1f - burst) * 0.90f),
                        radius = burstRadius,
                        center = center,
                        style = Stroke(width = burstStroke),
                    )
                    drawCircle(
                        color = haloInk.copy(alpha = (1f - burst) * if (isDark) 0.75f else 0.45f),
                        radius = (burstRadius - burstStroke * 0.9f).coerceAtLeast(baseRadius),
                        center = center,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }

                // Core refractive frosted sensor disc
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            accentColor.copy(alpha = (if (enabled) 0.16f + 0.24f * p else 0.08f)),
                            coreDiscEdge,
                        ),
                        center = center,
                        radius = baseRadius,
                    ),
                    radius = baseRadius,
                    center = center,
                )

                // Outer specular bezel + swept progress arc
                drawCircle(
                    color = haloInk.copy(alpha = if (isDark) 0.20f else 0.18f),
                    radius = baseRadius,
                    center = center,
                    style = Stroke(width = 1.25.dp.toPx()),
                )

                if (p > 0f) {
                    val arcDiameter = baseRadius * 2f
                    drawArc(
                        color = accentColor,
                        startAngle = -90f,
                        sweepAngle = 360f * p,
                        useCenter = false,
                        topLeft = Offset(center.x - baseRadius, center.y - baseRadius),
                        size = Size(arcDiameter, arcDiameter),
                        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }

            Icon(
                imageVector = Icons.Rounded.Fingerprint,
                contentDescription = null,
                tint = when {
                    !enabled -> accentColor.copy(alpha = 0.42f)
                    isDark && (isPressing || holdProgress.value > 0.1f) -> Color.White
                    else -> accentColor
                },
                modifier = Modifier
                    .size(sensorSize * 0.48f)
                    .graphicsLayer {
                        val boost = 1f + holdProgress.value * 0.10f
                        scaleX = boost
                        scaleY = boost
                    },
            )
        }

        if (label.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = label,
                style = OxygenTheme.typography.labelMedium,
                color = when {
                    !enabled -> textTertiary
                    isPressing -> textPrimary
                    else -> textSecondary
                },
                textAlign = TextAlign.Center,
            )
        }
    }
}

// ============================================================================
// OxygenOS 16 Flagship Micro-Interactions & Staggered Parallel Motion
// ============================================================================

/**
 * Tactile OnePlus-style spring press squish applied to cards, tiles, chips, and dock items.
 * Tracks [interactionSource] so ripples and press physics stay 100% synchronized.
 */
fun Modifier.oxygenPressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.96f,
    enabled: Boolean = true,
): Modifier = composed {
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (enabled && isPressed) pressedScale else 1f,
        animationSpec = snappySpring(),
        label = "OxygenPressScale",
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
        transformOrigin = TransformOrigin.Center
    }
}

/**
 * Silky staggered entrance animation (rise + fade + subtle scale settle) for OxygenOS 16 cards,
 * Bento spec tiles, and Settings groups. Runs once per key and settles via [SilkySettleSpring].
 */
fun Modifier.oxygenEntranceReveal(
    index: Int = 0,
    staggerMs: Long = 45L,
    riseDp: Dp = 18.dp,
    initialScale: Float = 0.96f,
    replayKey: Any? = Unit,
): Modifier = composed {
    val progress = remember(replayKey) { Animatable(0f) }
    val risePx = with(LocalDensity.current) { riseDp.toPx() }
    LaunchedEffect(replayKey) {
        if (index > 0 && staggerMs > 0L) {
            delay((index.coerceAtMost(10) * staggerMs))
        }
        progress.animateTo(
            targetValue = 1f,
            animationSpec = SilkySettleSpring,
        )
    }
    this.graphicsLayer {
        val p = progress.value.coerceIn(0f, 1.05f)
        alpha = p.coerceIn(0f, 1f)
        translationY = (1f - p) * risePx
        val s = initialScale + (1f - initialScale) * p.coerceIn(0f, 1f)
        scaleX = s
        scaleY = s
    }
}

/**
 * Luminous diagonal specular shimmer sweep matching OxygenOS Software Update / Fluid Cloud
 * active status banners. Zero infinite animation allocation when [enabled] is `false`.
 */
fun Modifier.oxygenShimmer(
    enabled: Boolean = true,
    highlightColor: Color = Color.White.copy(alpha = 0.14f),
    durationMs: Int = 1800,
): Modifier = composed {
    if (!enabled) return@composed this
    val transition = rememberInfiniteTransition(label = "OxygenShimmer")
    val shift by transition.animateFloat(
        initialValue = -0.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "OxygenShimmerShift",
    )
    this.drawWithContent {
        drawContent()
        val w = size.width
        val h = size.height
        if (w > 0f && h > 0f) {
            val startX = shift * w
            val band = w * 0.42f
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color.Transparent, highlightColor, Color.Transparent),
                    start = Offset(startX - band, 0f),
                    end = Offset(startX + band, h),
                ),
            )
        }
    }
}
