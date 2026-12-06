/* Xingchen glass adapters: surface-only transparency and bounded interaction light. */
package com.kyant.backdrop.catalog.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

internal fun Float.normalizedLiquidTransparency(): Float =
    if (isFinite()) coerceIn(0f, 1f) else 0.55f

@Composable
internal fun liquidPressProgress(pressed: Boolean, reduceMotion: Boolean): State<Float> {
    val target = if (pressed) 1f else 0f
    val animated = animateFloatAsState(
        targetValue = target,
        animationSpec = if (reduceMotion) snap() else tween(durationMillis = 110),
        label = "Liquid press light"
    )
    // Also bypass an already running transition if reduced motion is enabled
    // without a new press target (changing the animation spec alone needn't snap).
    val immediate = rememberUpdatedState(target)
    return if (reduceMotion) immediate else animated
}

/** Draw inside the optical surface, before its opaque foreground content. */
internal fun DrawScope.drawLiquidPressLight(progress: Float) {
    val amount = progress.coerceIn(0f, 1f)
    if (amount == 0f || size.minDimension <= 0f) return
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color.White.copy(alpha = 0.13f * amount), Color.Transparent),
            center = Offset(size.width * 0.4f, size.height * 0.25f),
            radius = size.maxDimension.coerceAtMost(size.minDimension * 3f)
        )
    )
}
