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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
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

/** A deliberate hold opens diagnostics; ordinary holds still act as taps. */
private const val ORB_LONG_PRESS_THRESHOLD_MS = 3_000L
private const val BODY_VISIBILITY = 0.72f

private val ORB_BODY_COLORS = listOf(
    OrbMintHighlight,
    OrbMintBody,
    OrbTealMid,
    OrbDeepEdge,
)
private val ORB_MEMBRANE_PALETTES = listOf(
    listOf(OrbMintHighlight.copy(alpha = 0.035f), OrbMintBody.copy(alpha = 0.018f), Color.Transparent),
    listOf(OrbMintHighlight.copy(alpha = 0.060f), OrbMintBody.copy(alpha = 0.030f), Color.Transparent),
    listOf(OrbMintHighlight.copy(alpha = 0.090f), OrbMintBody.copy(alpha = 0.045f), Color.Transparent),
)
private val ORB_MEMBRANE_RADII = floatArrayOf(1.085f, 1.050f, 1.020f)
private val ORB_REFRACTION_COLORS = listOf(
    OrbMintHighlight.copy(alpha = 0.24f),
    OrbMintHighlight.copy(alpha = 0.12f),
    Color.Transparent,
)
private val ORB_CYAN_VOLUME_COLORS = listOf(
    OrbVolumeCyan.copy(alpha = 0.18f),
    OrbVolumeCyan.copy(alpha = 0.08f),
    Color.Transparent,
)
private val ORB_MINT_VOLUME_COLORS = listOf(
    OrbMintHighlight.copy(alpha = 0.16f),
    OrbMintBody.copy(alpha = 0.06f),
    Color.Transparent,
)
private val ORB_ABSORPTION_COLORS = listOf(
    OrbDeepEdge.copy(alpha = 0.23f),
    OrbDeepEdge.copy(alpha = 0.10f),
    Color.Transparent,
)
private val ORB_CONTACT_SHADOW_COLORS = listOf(
    Color.Black.copy(alpha = 0.22f),
    Color.Black.copy(alpha = 0.06f),
    Color.Transparent,
)

/**
 * Large, continuously living ferrofluid orb. It consumes only the existing dBFS level;
 * all microphone ownership and lifecycle remain in AudioCaptureSource.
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
    val path = remember { Path() }
    val bodyLayerPaint = remember { Paint().apply { alpha = BODY_VISIBILITY } }
    val frameTick = remember { mutableLongStateOf(0L) }

    // Observe the system animator-duration scale so changes made while the app is open also
    // stop/restart the draw loop. This works on API 26–30 and does not require RenderEffect.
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

    LaunchedEffect(levelDb) {
        motion.targetDb = levelDb
    }
    LaunchedEffect(listening, responding, reducedMotion) {
        if (reducedMotion) {
            motion.update(
                deltaNanos = 0L,
                listening = listening,
                responding = responding,
                reducedMotion = true,
            )
            frameTick.longValue += 1L
        } else {
            var previousFrameNanos = 0L
            while (true) {
                val frameNanos = withFrameNanos { it }
                val deltaNanos = if (previousFrameNanos == 0L) 0L else frameNanos - previousFrameNanos
                motion.update(deltaNanos, listening, responding, reducedMotion = false)
                previousFrameNanos = frameNanos
                frameTick.longValue = frameNanos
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
            // No circular clip: the changing silhouette and soft membrane must remain free.
            // The hit target is still the full square orb box.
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
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: break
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
            // Reading the frame marker here invalidates this draw node only, not AssistantScreen.
            if (frameTick.longValue < 0L) return@Canvas
            drawVoiceReactiveOrb(
                motion = motion,
                geometry = geometry,
                path = path,
                bodyLayerPaint = bodyLayerPaint,
            )
        }
    }
}

private fun DrawScope.drawVoiceReactiveOrb(
    motion: VoiceOrbMotion,
    geometry: VoiceBlobGeometry,
    path: Path,
    bodyLayerPaint: Paint,
) {
    val minimumDimension = min(size.width, size.height)
    if (minimumDimension <= 0f) return

    val energy = motion.energy
    val baseRadius = minimumDimension * (0.365f + energy * 0.065f)
    val radius = baseRadius * (1f + motion.breathingFraction)
    val screenCenter = Offset(size.width / 2f, size.height / 2f)
    val centerX = screenCenter.x + motion.centerWobbleXFraction * minimumDimension
    val centerY = screenCenter.y + motion.centerWobbleYFraction * minimumDimension

    // A soft contact shadow and upper-left material glow stay fixed in screen space.
    val shadowCenter = Offset(screenCenter.x, screenCenter.y + radius * 0.68f)
    val shadowRadius = radius * 0.82f
    drawOval(
        brush = Brush.radialGradient(
            colors = ORB_CONTACT_SHADOW_COLORS,
            center = shadowCenter,
            radius = shadowRadius,
        ),
        topLeft = Offset(shadowCenter.x - shadowRadius, shadowCenter.y - shadowRadius * 0.20f),
        size = Size(shadowRadius * 2f, shadowRadius * 0.40f),
    )

    val lightCenter = Offset(screenCenter.x - radius * 0.27f, screenCenter.y - radius * 0.38f)
    for (index in ORB_MEMBRANE_PALETTES.indices) {
        geometry.updatePath(
            path = path,
            cx = centerX,
            cy = centerY,
            radius = radius * ORB_MEMBRANE_RADII[index],
            motion = motion,
            layer = index - 1,
        )
        drawPath(
            path = path,
            brush = Brush.radialGradient(
                colors = ORB_MEMBRANE_PALETTES[index],
                center = lightCenter,
                radius = radius * 1.55f,
            ),
        )
    }

    geometry.updatePath(path, centerX, centerY, radius, motion)
    val layerMargin = minimumDimension * 0.16f
    drawIntoCanvas { canvas ->
        canvas.saveLayer(
            Rect(
                left = -layerMargin,
                top = -layerMargin,
                right = size.width + layerMargin,
                bottom = size.height + layerMargin,
            ),
            bodyLayerPaint,
        )
        try {
            // The base fill is opaque inside the path; saveLayer applies the same 72% opacity
            // to the body and every internal volume, preserving transmission through the core.
            drawPath(
                path = path,
                brush = Brush.radialGradient(
                    colors = ORB_BODY_COLORS,
                    center = lightCenter,
                    radius = radius * 1.60f,
                ),
            )

            // Four broad, low-alpha radial volumes turn with the fluid. Their hues stay fixed;
            // microphone energy changes only their position/size and the body geometry.
            clipPath(path) {
                val cosine = cos(motion.rotation)
                val sine = sin(motion.rotation)
                drawOrbVolume(
                    centerX, centerY, radius, cosine, sine,
                    -0.27f - energy * 0.04f, -0.22f, 0.40f, energy, ORB_CYAN_VOLUME_COLORS,
                )
                drawOrbVolume(
                    centerX, centerY, radius, cosine, sine,
                    0.29f, -0.10f - energy * 0.035f, 0.43f, energy, ORB_MINT_VOLUME_COLORS,
                )
                drawOrbVolume(
                    centerX, centerY, radius, cosine, sine,
                    -0.08f, 0.29f + energy * 0.025f, 0.45f, energy, ORB_CYAN_VOLUME_COLORS,
                )
                drawOrbVolume(
                    centerX, centerY, radius, cosine, sine,
                    0.18f + energy * 0.035f, 0.22f, 0.34f, energy, ORB_MINT_VOLUME_COLORS,
                )

                // Broad screen-space refraction and lower-right absorption provide depth without
                // strokes, filaments, sharp highlights, or an API-31-only blur effect.
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = ORB_REFRACTION_COLORS,
                        center = lightCenter,
                        radius = radius * 0.78f,
                    ),
                    center = lightCenter,
                    radius = radius * 0.78f,
                )
                val absorptionCenter = Offset(screenCenter.x + radius * 0.24f, screenCenter.y + radius * 0.25f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = ORB_ABSORPTION_COLORS,
                        center = absorptionCenter,
                        radius = radius * 0.90f,
                    ),
                    center = absorptionCenter,
                    radius = radius * 0.90f,
                )
            }
        } finally {
            canvas.restore()
        }
    }
}

private fun DrawScope.drawOrbVolume(
    centerX: Float,
    centerY: Float,
    radius: Float,
    cosine: Float,
    sine: Float,
    localX: Float,
    localY: Float,
    radiusFraction: Float,
    energy: Float,
    colors: List<Color>,
) {
    val volumeCenter = Offset(
        x = centerX + (localX * cosine - localY * sine) * radius,
        y = centerY + (localX * sine + localY * cosine) * radius,
    )
    val volumeRadius = radius * (radiusFraction + energy * 0.025f)
    drawCircle(
        brush = Brush.radialGradient(colors = colors, center = volumeCenter, radius = volumeRadius),
        center = volumeCenter,
        radius = volumeRadius,
    )
}
