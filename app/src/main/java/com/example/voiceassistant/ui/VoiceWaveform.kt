package com.example.voiceassistant.ui

import android.animation.ValueAnimator
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.min

/** Compact, time-smoothed multi-bar audio display used by the active Voice page. */
@Composable
fun VoiceWaveform(
    levelDb: Float,
    isListening: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = remember { VoiceWaveformMotion() }
    val latestLevelDb by rememberUpdatedState(levelDb)
    var frameTick by remember { mutableLongStateOf(0L) }
    val context = LocalContext.current
    var reducedMotion by remember { mutableStateOf(!ValueAnimator.areAnimatorsEnabled()) }

    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reducedMotion = !ValueAnimator.areAnimatorsEnabled()
            }
        }
        context.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }

    LaunchedEffect(levelDb, reducedMotion) {
        motion.targetDb = levelDb
        if (reducedMotion) {
            motion.update(deltaNanos = 16_666_667L, reducedMotion = true)
            frameTick++
        }
    }

    LaunchedEffect(reducedMotion) {
        if (reducedMotion) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                motion.targetDb = latestLevelDb
                val delta = if (lastNanos == 0L) 16_666_667L else now - lastNanos
                lastNanos = now
                motion.update(deltaNanos = delta)
                frameTick = now
            }
        }
    }

    val accessibilityDescription = if (isListening) "Stop listening" else "Start listening"
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .height(132.dp)
            .background(Color(0xFF091820), shape)
            .border(1.dp, JarvisCyan.copy(alpha = 0.30f), shape)
            .semantics {
                contentDescription = accessibilityDescription
                role = Role.Button
            }
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("VoiceWaveform"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 18.dp)) {
            val activeFrame = frameTick
            if (activeFrame == Long.MIN_VALUE) return@Canvas

            val levels = motion.historySnapshot()
            val gap = 3.dp.toPx()
            val barWidth = ((size.width - gap * (levels.size - 1)) / levels.size).coerceAtLeast(1f)
            val baseline = size.height * 0.5f
            val minimumHeight = 3.dp.toPx()
            val maximumHeight = size.height * 0.88f

            levels.forEachIndexed { index, level ->
                val barHeight = minimumHeight + (maximumHeight - minimumHeight) * level
                val x = index * (barWidth + gap)
                val color = if (level > 0.62f) OrbMintBody else JarvisCyan
                val alpha = if (isListening) 0.30f + level * 0.70f else 0.24f + level * 0.40f
                drawRoundRect(
                    color = color.copy(alpha = alpha),
                    topLeft = Offset(x, baseline - barHeight * 0.5f),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(min(barWidth * 0.5f, barHeight * 0.5f)),
                )
            }
        }
    }
}
