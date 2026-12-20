package com.concorde.os.design.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.concorde.os.design.theme.OxygenTheme
import kotlinx.coroutines.Job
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
        val projected = progress + (gestureVelocity * 0.12f)
        val destination = if (projected >= threshold) 1f else 0f
        redirectTo(
            target = destination,
            initialVelocity = gestureVelocity,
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
 * OxygenOS 16 tactile vertical rubber-band overscroll modifier.
 *
 * Applies logarithmic stretch resistance when scrolling past top/bottom bounds and settles
 * back smoothly via [SilkySettleSpring].
 */
fun Modifier.oxygenRubberBandOverscroll(
    maxStretchPx: Float = 140f,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val overscrollAnim = remember { Animatable(0f) }
    var rawAccumulatedPx by remember { mutableFloatStateOf(0f) }
    var settleJob by remember { mutableStateOf<Job?>(null) }

    val connection = remember(maxStretchPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || rawAccumulatedPx == 0f) {
                    return Offset.Zero
                }
                // Consume scroll moving back toward rest before forwarding to child list
                val opposing = (rawAccumulatedPx > 0f && available.y < 0f) ||
                    (rawAccumulatedPx < 0f && available.y > 0f)
                if (!opposing) return Offset.Zero

                settleJob?.cancel()
                val previousRaw = rawAccumulatedPx
                val updatedRaw = if (abs(available.y) >= abs(previousRaw)) {
                    0f
                } else {
                    previousRaw + available.y
                }
                val consumedY = updatedRaw - previousRaw
                rawAccumulatedPx = updatedRaw
                val mapped = OxygenMotion.computeRubberBandDisplacement(updatedRaw, maxStretchPx)
                scope.launch { overscrollAnim.snapTo(mapped) }
                return Offset(0f, consumedY)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput || available.y == 0f) {
                    return Offset.Zero
                }
                settleJob?.cancel()
                rawAccumulatedPx += available.y * 0.85f
                val mapped = OxygenMotion.computeRubberBandDisplacement(rawAccumulatedPx, maxStretchPx)
                scope.launch { overscrollAnim.snapTo(mapped) }
                return Offset(0f, available.y)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                settleJob?.cancel()
                val flingKick = if (rawAccumulatedPx == 0f && abs(available.y) > 350f) {
                    (available.y * 0.04f).coerceIn(-maxStretchPx * 0.55f, maxStretchPx * 0.55f)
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
                        initialVelocity = available.y * 0.12f,
                    )
                }
                return Velocity.Zero
            }
        }
    }

    this
        .nestedScroll(connection)
        .graphicsLayer {
            val offset = overscrollAnim.value
            translationY = offset
            if (maxStretchPx > 0f) {
                scaleY = 1f + (abs(offset) / (maxStretchPx * 20f))
            }
        }
}

/**
 * OxygenOS 16 **"Ring"** refractive glass fingerprint / unlock shockwave composable.
 *
 * Renders concentric `#EB0028` Signature Red + specular white expanding shockwave ripples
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
    val scope = rememberCoroutineScope()
    val holdProgress = remember { Animatable(0f) }
    val burstRipple = remember { Animatable(0f) }
    var isPressing by remember { mutableStateOf(false) }

    val infiniteTransition = rememberInfiniteTransition(label = "RefractiveIdleHalo")
    val idleWave by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "RefractiveWavePhase",
    )

    val canvasSize = sensorSize * 2.15f
    val textSecondary = OxygenTheme.colors.textSecondary
    val textPrimary = OxygenTheme.colors.textPrimary

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(canvasSize)
                .pointerInput(enabled, holdDurationMs) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        isPressing = true
                        val holdJob = scope.launch {
                            burstRipple.snapTo(0f)
                            holdProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = holdDurationMs,
                                    easing = LinearEasing,
                                ),
                            )
                            if (holdProgress.value >= 0.995f) {
                                burstRipple.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = 360, easing = LinearEasing),
                                )
                                currentOnUnlocked()
                                holdProgress.snapTo(0f)
                                burstRipple.snapTo(0f)
                            }
                        }
                        val upEvent = waitForUpOrCancellation()
                        isPressing = false
                        if (upEvent == null || holdProgress.value < 0.995f) {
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
                val baseRadius = (sensorSize.toPx() * 0.5f)
                val maxRadius = size.minDimension * 0.49f
                val p = holdProgress.value

                // Idle ambient specular breathing ring
                val idleRadius = baseRadius + (maxRadius - baseRadius) * 0.45f * idleWave
                drawCircle(
                    color = Color.White.copy(alpha = (1f - idleWave) * 0.16f),
                    radius = idleRadius,
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx()),
                )

                // Active press-and-hold concentric refractive shockwave rings (#EB0028 + Specular White)
                if (p > 0.01f || isPressing) {
                    for (ringIndex in 0 until 3) {
                        val phase = ((p * 1.8f + ringIndex * 0.33f) % 1f)
                        val rippleRadius = baseRadius + (maxRadius - baseRadius) * phase
                        val fade = (1f - phase).coerceIn(0f, 1f)
                        val ringStroke = (3.6f - phase * 2.2f).coerceAtLeast(1f).dp.toPx()

                        val ringBrush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = fade * 0.85f),
                                accentColor.copy(alpha = fade * 0.92f),
                                Color.White.copy(alpha = fade * 0.35f),
                            ),
                            center = center,
                            radius = rippleRadius.coerceAtLeast(8f),
                        )
                        drawCircle(
                            brush = ringBrush,
                            radius = rippleRadius,
                            center = center,
                            style = Stroke(width = ringStroke),
                        )
                    }
                }

                // Completion shockwave burst
                if (burstRipple.value > 0f) {
                    val burst = burstRipple.value
                    val burstRadius = baseRadius + (maxRadius - baseRadius) * (0.4f + 0.6f * burst)
                    drawCircle(
                        color = accentColor.copy(alpha = (1f - burst) * 0.9f),
                        radius = burstRadius,
                        center = center,
                        style = Stroke(width = (5f * (1f - burst) + 1f).dp.toPx()),
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = (1f - burst) * 0.75f),
                        radius = burstRadius * 0.92f,
                        center = center,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }

                // Core refractive frosted sensor disc
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            accentColor.copy(alpha = 0.16f + 0.24f * p),
                            Color(0xFF18181D).copy(alpha = 0.90f),
                        ),
                        center = center,
                        radius = baseRadius,
                    ),
                    radius = baseRadius,
                    center = center,
                )

                // Outer specular bezel + swept progress arc
                drawCircle(
                    color = Color.White.copy(alpha = 0.20f),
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
                contentDescription = label,
                tint = if (isPressing || holdProgress.value > 0.1f) {
                    Color.White
                } else {
                    accentColor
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
                color = if (isPressing) textPrimary else textSecondary,
            )
        }
    }
}
