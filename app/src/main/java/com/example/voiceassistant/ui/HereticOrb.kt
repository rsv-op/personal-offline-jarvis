package com.example.voiceassistant.ui

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.voiceassistant.statemachine.AssistantUiState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private const val ORB_LONG_PRESS_THRESHOLD_MS = 3_000L
private const val MEMBRANE_LAYERS = 14

private val MEMBRANE_CYAN = Color(0xFF22D3EE)
private val MEMBRANE_MINT = Color(0xFF6EE7B7)
private val CORE_HIGHLIGHT = Color(0xFFC4FFE5)
private val CORE_MINT = Color(0xFF6EE7B7)
private val CORE_TEAL = Color(0xFF19907C)
private val CORE_DEEP_TRANSPARENT = Color(0x00083733)
private val VOLUME_COLORS = arrayOf(
    Color(0x55A7F3D0),
    Color(0x442DD4BF),
    Color(0x3D67E8F9),
    Color(0x4A0F766E),
)

/**
 * Large voice-reactive ferrofluid orb. The only audio input is the existing dBFS value;
 * microphone ownership and lifecycle remain in AudioCaptureSource.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HereticOrb(
    uiState: AssistantUiState,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    size: Dp = 320.dp,
    modifier: Modifier = Modifier,
    levelDb: Float = -60f,
) {
    val motion = remember { VoiceOrbMotion() }
    val geometry = remember { VoiceBlobGeometry() }
    val bodyPath = remember { Path() }
    val membranePath = remember { Path() }
    val bodyLayerPaint = remember { Paint() }
    var frameTick by remember { mutableLongStateOf(0L) }

    motion.targetDb = levelDb
    val context = LocalContext.current
    var reducedMotion by remember { mutableStateOf(!ValueAnimator.areAnimatorsEnabled()) }
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reducedMotion = !ValueAnimator.areAnimatorsEnabled()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        onDispose { resolver.unregisterContentObserver(observer) }
    }

    val listening = uiState is AssistantUiState.Listening
    val responding = uiState is AssistantUiState.Speaking
    LaunchedEffect(listening, responding, reducedMotion) {
        if (reducedMotion) {
            motion.update(
                deltaNanos = 16_666_667L,
                listening = listening,
                responding = responding,
                reduced = true,
            )
            frameTick++
            return@LaunchedEffect
        }

        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                val delta = if (lastNanos == 0L) 16_666_667L else now - lastNanos
                lastNanos = now
                motion.update(
                    deltaNanos = delta,
                    listening = listening,
                    responding = responding,
                    reduced = false,
                )
                frameTick = now
            }
        }
    }

    val accessibilityDescription = when (uiState) {
        is AssistantUiState.Listening -> "Stop listening"
        is AssistantUiState.Processing -> "Processing"
        is AssistantUiState.NeedsConfirmation -> "Action needs confirmation"
        is AssistantUiState.Executing -> "Executing confirmed action"
        is AssistantUiState.Speaking -> "Assistant speaking"
        else -> "Start listening"
    }
    val accessibilityAction = if (listening) "Stop listening" else "Start listening"

    Box(
        modifier = modifier
            .size(size)
            // The full square remains the hit target; the organic drawing is not circle-clipped.
            .pointerInput(Unit) {
                coroutineScope {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var longPressFired = false
                        val longPressJob = launch {
                            delay(ORB_LONG_PRESS_THRESHOLD_MS)
                            longPressFired = true
                            down.consume()
                            onLongPress()
                        }
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUp()) {
                                longPressJob.cancel()
                                if (!longPressFired) onClick()
                                break
                            }
                            if (!change.pressed) {
                                longPressJob.cancel()
                                break
                            }
                        }
                    }
                }
            }
            .semantics {
                contentDescription = accessibilityDescription
                role = Role.Button
                this.onClick(label = accessibilityAction) {
                    onClick()
                    true
                }
            }
            .testTag("AssistantOrb"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(size)) {
            // Snapshot reads here invalidate only Canvas drawing, not the full AssistantScreen.
            val activeTick = frameTick
            if (activeTick == Long.MIN_VALUE) return@Canvas

            val canvasSize = this.size
            val minDim = min(canvasSize.width, canvasSize.height)
            val idleWeight = if (listening || responding) 0.2f else 1f
            val idleBreath = 1f + sin(motion.elapsed * 0.72f) * 0.018f * idleWeight
            val radius = minDim * OrbTuning.SIZE *
                (0.24f + motion.energy * 0.07f + motion.kick * 0.01f) * idleBreath
            val cx = canvasSize.width * 0.5f + sin(motion.elapsed * 0.41f) * minDim * 0.012f * idleWeight
            val cy = canvasSize.height * 0.5f + cos(motion.elapsed * 0.33f) * minDim * 0.010f * idleWeight

            // 14 soft membrane layers are drawn outside the body saveLayer.
            val membraneGain = (OrbTuning.BODY_ALPHA * OrbTuning.SOFT).coerceAtMost(1f)
            for (k in 0 until MEMBRANE_LAYERS) {
                val scale = 1.14f - k * 0.03f
                val layer = k * 0.05f
                val color = if (k < 7) {
                    MEMBRANE_CYAN.copy(alpha = 0.045f * membraneGain)
                } else {
                    MEMBRANE_MINT.copy(alpha = 0.06f * membraneGain)
                }
                geometry.updatePath(membranePath, cx, cy, radius * scale, motion, layer = layer)
                drawPath(path = membranePath, color = color)
            }

            // One group-opacity layer keeps the body and its four volumes at 72% visibility.
            val layerExtent = minDim * 0.7f
            val layerBounds = Rect(
                left = cx - layerExtent,
                top = cy - layerExtent,
                right = cx + layerExtent,
                bottom = cy + layerExtent,
            )
            bodyLayerPaint.alpha = OrbTuning.BODY_ALPHA
            geometry.updatePath(bodyPath, cx, cy, radius, motion, layer = 0f)

            val canvas = drawContext.canvas
            canvas.saveLayer(layerBounds, bodyLayerPaint)
            try {
                val bodyBrush = Brush.radialGradient(
                    0.00f to CORE_HIGHLIGHT,
                    0.34f to CORE_MINT,
                    0.70f to CORE_TEAL,
                    1.00f to CORE_DEEP_TRANSPARENT,
                    center = Offset(cx, cy),
                    radius = radius * 1.18f,
                )
                drawPath(path = bodyPath, brush = bodyBrush)

                clipPath(path = bodyPath) {
                    drawInternalVolumes(cx, cy, radius, motion)

                    // Fixed upper-left highlight and lower-right absorption do not rotate.
                    val highlightCenter = Offset(cx - radius * 0.34f, cy - radius * 0.34f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0.00f to Color(0x88E6FFF5),
                            0.55f to Color(0x286EE7B7),
                            1.00f to Color.Transparent,
                            center = highlightCenter,
                            radius = radius * 0.72f,
                        ),
                        radius = radius * 0.72f,
                        center = highlightCenter,
                    )

                    val shadowCenter = Offset(cx + radius * 0.36f, cy + radius * 0.38f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0.00f to Color(0x99041E1C),
                            0.60f to Color(0x44083733),
                            1.00f to Color.Transparent,
                            center = shadowCenter,
                            radius = radius * 0.85f,
                        ),
                        radius = radius * 0.85f,
                        center = shadowCenter,
                    )
                }
            } finally {
                canvas.restore()
            }
        }
    }
}

private fun DrawScope.drawInternalVolumes(
    cx: Float,
    cy: Float,
    radius: Float,
    m: VoiceOrbMotion,
) {
    val drift = 0.24f + m.energy * 0.14f
    for (i in 0 until 4) {
        val baseAngle = i * 1.5707964f + m.rotation * 0.65f + m.phase * (0.35f + i * 0.08f)
        val dist = radius * drift * (0.85f + sin(m.elapsed * (0.5f + i * 0.11f)) * 0.25f)
        val center = Offset(cx + cos(baseAngle) * dist, cy + sin(baseAngle) * dist)
        val volumeRadius = radius * (0.48f + (i % 2) * 0.10f + m.energy * 0.08f)
        drawCircle(
            brush = Brush.radialGradient(
                0.00f to VOLUME_COLORS[i],
                1.00f to Color.Transparent,
                center = center,
                radius = volumeRadius,
            ),
            radius = volumeRadius,
            center = center,
        )
    }
}
