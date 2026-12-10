package app.xingchen.toolbox.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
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

/** A shared surface contract keeps tool content identical across all visual styles. */
@Composable
internal fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = when (LocalXingchenUiStyle.current) {
        XingchenUiStyle.LIQUID_GLASS -> RoundedCornerShape(22.dp)
        XingchenUiStyle.MATERIAL -> RoundedCornerShape(26.dp)
        XingchenUiStyle.MINIMAL -> RoundedCornerShape(12.dp)
    },
    tint: Color = MaterialTheme.colorScheme.surface,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val appearance = LocalGlassAppearance.current
    val style = LocalXingchenUiStyle.current
    val isGlass = appearance?.enabled == true && style.usesGlass
    if (!isGlass) {
        val minimal = style == XingchenUiStyle.MINIMAL
        Surface(
            modifier = modifier,
            shape = shape,
            color = tint,
            contentColor = contentColorFor(tint),
            tonalElevation = if (minimal) 0.dp else 2.dp,
            shadowElevation = if (minimal) 0.dp else if (onClick != null) 2.dp else 1.dp,
            border = if (minimal) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null
        ) {
            Column(
                modifier = if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier,
                content = content
            )
        }
        return
    }

    // No backdrop, highlight state or gesture animation is allocated by either solid style.
    val glass = checkNotNull(appearance)
    val transparency = glass.transparency.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.55f
    val surfaceAlpha = 0.68f - 0.58f * transparency
    val animationScope = rememberCoroutineScope()
    val reduced by rememberUpdatedState(glass.reduceMotion)
    val interactive = remember(animationScope) {
        InteractiveHighlight(animationScope, reducedMotion = { reduced })
    }
    val surface = Modifier.drawBackdrop(
        backdrop = glass.scene,
        shape = { shape },
        effects = {
            vibrancy()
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
    Column(
        modifier.then(surface)
            .then(if (onClick != null) interactive.modifier else Modifier)
            .border(0.6.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f), shape)
            .then(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier)
            .then(if (onClick != null) interactive.gestureModifier else Modifier),
        content = content
    )
}
