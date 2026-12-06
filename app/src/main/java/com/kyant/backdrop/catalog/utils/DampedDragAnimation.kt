/*
 * Copyright 2025 Kyant. Licensed under Apache-2.0.
 * Source: Kyant0/AndroidLiquidGlass 2.0.2, e09a0cb02de6d566c9de0070fcd3329d759ea005.
 * Xingchen changes: separate cancellation, optional reduced motion and cancellation
 * of a pending release when a new press begins. Full upstream spring/velocity optics retained.
 */
package com.kyant.backdrop.catalog.utils

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.MutatorMutex
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.Clock

class DampedDragAnimation(
    private val animationScope: CoroutineScope,
    val initialValue: Float,
    val valueRange: ClosedRange<Float>,
    val visibilityThreshold: Float,
    val initialScale: Float,
    val pressedScale: Float,
    val onDragStarted: DampedDragAnimation.(position: Offset) -> Unit,
    val onDragStopped: DampedDragAnimation.() -> Unit,
    val onDrag: DampedDragAnimation.(size: IntSize, dragAmount: Offset) -> Unit,
    val onDragCancelled: DampedDragAnimation.() -> Unit = {},
    val reducedMotion: () -> Boolean = { false }
) {
    private val valueAnimationSpec = spring(1f, 1000f, visibilityThreshold)
    private val velocityAnimationSpec = spring(0.5f, 300f, visibilityThreshold * 10f)
    private val pressProgressAnimationSpec = spring(1f, 1000f, 0.001f)
    private val scaleXAnimationSpec = spring(0.6f, 250f, 0.001f)
    private val scaleYAnimationSpec = spring(0.7f, 250f, 0.001f)
    private val valueAnimation = Animatable(initialValue, visibilityThreshold)
    private val velocityAnimation = Animatable(0f, 5f)
    private val pressProgressAnimation = Animatable(0f, 0.001f)
    private val scaleXAnimation = Animatable(initialScale, 0.001f)
    private val scaleYAnimation = Animatable(initialScale, 0.001f)
    private val mutatorMutex = MutatorMutex()
    private val velocityTracker = VelocityTracker()
    private var currentTarget by mutableFloatStateOf(initialValue)
    private var pressed by mutableStateOf(false)
    private var releaseJob: Job? = null

    val value: Float get() = if (reducedMotion()) currentTarget else valueAnimation.value
    val progress: Float get() = if (valueRange.endInclusive == valueRange.start) 0f
        else (value - valueRange.start) / (valueRange.endInclusive - valueRange.start)
    val targetValue: Float get() = currentTarget
    val pressProgress: Float get() = if (reducedMotion()) { if (pressed) 1f else 0f } else pressProgressAnimation.value
    val scaleX: Float get() = if (reducedMotion()) initialScale else scaleXAnimation.value
    val scaleY: Float get() = if (reducedMotion()) initialScale else scaleYAnimation.value
    val velocity: Float get() = if (reducedMotion()) 0f else velocityAnimation.value

    val modifier: Modifier = Modifier.pointerInput(this) {
        inspectDragGestures(
            onDragStart = { down -> onDragStarted(down.position); press() },
            onDragEnd = { onDragStopped(); release() },
            onDragCancel = { onDragCancelled(); release() }
        ) { _, dragAmount -> onDrag(size, dragAmount) }
    }

    fun press() {
        releaseJob?.cancel()
        pressed = true
        velocityTracker.resetTracking()
        animationScope.launch {
            launch { pressProgressAnimation.animateTo(1f, if (reducedMotion()) snap() else pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(pressedScale, if (reducedMotion()) snap() else scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(pressedScale, if (reducedMotion()) snap() else scaleYAnimationSpec) }
        }
    }

    fun release() {
        pressed = false
        releaseJob?.cancel()
        releaseJob = animationScope.launch {
            if (!reducedMotion()) {
                awaitFrame()
                if (value != targetValue) {
                    val threshold = ((valueRange.endInclusive - valueRange.start) * 0.025f).coerceAtLeast(visibilityThreshold)
                    snapshotFlow { valueAnimation.value }
                        .filter { abs(it - currentTarget) <= threshold }.first()
                }
            }
            launch { pressProgressAnimation.animateTo(0f, if (reducedMotion()) snap() else pressProgressAnimationSpec) }
            launch { scaleXAnimation.animateTo(initialScale, if (reducedMotion()) snap() else scaleXAnimationSpec) }
            launch { scaleYAnimation.animateTo(initialScale, if (reducedMotion()) snap() else scaleYAnimationSpec) }
        }
    }

    fun updateValue(value: Float) {
        currentTarget = value.coerceIn(valueRange)
        val target = currentTarget
        animationScope.launch {
            valueAnimation.animateTo(target, if (reducedMotion()) snap() else valueAnimationSpec) { updateVelocity() }
        }
    }

    fun animateToValue(value: Float) {
        currentTarget = value.coerceIn(valueRange)
        val target = currentTarget
        animationScope.launch {
            mutatorMutex.mutate {
                press()
                launch { valueAnimation.animateTo(target, if (reducedMotion()) snap() else valueAnimationSpec) }
                if (velocity != 0f) launch { velocityAnimation.animateTo(0f, if (reducedMotion()) snap() else velocityAnimationSpec) }
                release()
            }
        }
    }

    private fun updateVelocity() {
        if (reducedMotion()) return
        velocityTracker.addPosition(Clock.System.now().toEpochMilliseconds(), Offset(valueAnimation.value, 0f))
        val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(visibilityThreshold)
        val targetVelocity = velocityTracker.calculateVelocity().x / span
        animationScope.launch { velocityAnimation.animateTo(targetVelocity, velocityAnimationSpec) }
    }
}
