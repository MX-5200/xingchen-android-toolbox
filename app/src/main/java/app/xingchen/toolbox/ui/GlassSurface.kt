package app.xingchen.toolbox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.catalog.utils.InteractiveHighlight
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlin.math.tanh

/** A scene captured without foreground glass prevents a recursive optical input. */
@Immutable
internal data class GlassAppearance(
    val enabled: Boolean,
    val transparency: Float,
    val reduceMotion: Boolean,
    val scene: Backdrop
)

internal val LocalGlassAppearance = staticCompositionLocalOf<GlassAppearance?> { null }

/** Full-depth, dispersed lens optics; interactive cards use upstream touch-following light. */
@Composable
internal fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    tint: Color = MaterialTheme.colorScheme.surface,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val appearance = LocalGlassAppearance.current
    val isGlass = appearance?.enabled == true
    val transparency = appearance?.transparency?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.55f
    val surfaceAlpha = 0.68f - 0.58f * transparency
    val animationScope = rememberCoroutineScope()
    val reduced by rememberUpdatedState(appearance?.reduceMotion ?: false)
    val interactive = remember(animationScope) {
        InteractiveHighlight(animationScope, reducedMotion = { reduced })
    }
    val rim = MaterialTheme.colorScheme.outline.copy(alpha = if (isGlass) 0.14f else 0.10f)
    val surface = if (isGlass) {
        Modifier.drawBackdrop(
            backdrop = appearance!!.scene,
            shape = { shape },
            effects = {
                vibrancy()
                // Keep detail available for the 24dp optical depth instead of hiding it in blur.
                blur(2.dp.toPx())
                lens(20.dp.toPx(), 24.dp.toPx(), chromaticAberration = true)
            },
            highlight = { Highlight.Default.copy(alpha = 0.8f) },
            shadow = { Shadow(radius = 10.dp, alpha = 0.12f) },
            innerShadow = { InnerShadow(radius = 4.dp, alpha = 0.12f) },
            layerBlock = if (onClick != null && !reduced) ({
                val progress = interactive.pressProgress
                val scale = 1f + (4.dp.toPx() / size.height.coerceAtLeast(1f)) * progress
                scaleX = scale
                scaleY = scale
                val extent = size.minDimension.coerceAtLeast(1f)
                translationX = extent * tanh(0.05f * interactive.offset.x / extent)
                translationY = extent * tanh(0.05f * interactive.offset.y / extent)
            }) else null,
            onDrawSurface = { drawRect(tint.copy(alpha = surfaceAlpha)) }
        )
    } else Modifier.background(tint, shape)

    Column(
        modifier.then(surface)
            .then(if (isGlass && onClick != null) interactive.modifier else Modifier)
            .border(0.6.dp, rim, shape)
            .then(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier)
            .then(if (isGlass && onClick != null) interactive.gestureModifier else Modifier),
        content = content
    )
}
