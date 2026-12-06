package app.xingchen.toolbox.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.catalog.components.LiquidBottomTab
import com.kyant.backdrop.catalog.components.LiquidBottomTabs
import com.kyant.backdrop.catalog.components.LiquidButton
import com.kyant.backdrop.catalog.components.LiquidToggle
import com.kyant.backdrop.catalog.components.LocalLiquidIsLightTheme

private data class ChromeTab(val label: String, val icon: ImageVector)

private val chromeTabs = listOf(
    ChromeTab("星图", Icons.Outlined.AutoAwesome),
    ChromeTab("工具", Icons.Outlined.GridView),
    ChromeTab("收藏", Icons.Outlined.StarOutline),
    ChromeTab("我的", Icons.Outlined.PersonOutline)
)

/**
 * The host owns scene recording and system insets. Glass must receive a backdrop
 * that excludes the chrome itself. Transparency changes surface tint, never text
 * or icon alpha. Reduced motion removes transition animation and never zooms.
 */
@Composable
fun GlassBottomNavigation(
    backdrop: Backdrop,
    glassEnabled: Boolean,
    selected: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    transparency: Float = 0.55f,
    reduceMotion: Boolean = false
) {
    if (!glassEnabled) {
        NavigationBar(
            modifier = modifier.fillMaxWidth().height(64.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 0.dp,
            windowInsets = WindowInsets(0, 0, 0, 0)
        ) {
            chromeTabs.forEachIndexed { index, tab ->
                NavigationBarItem(
                    selected = selected == index,
                    onClick = { if (index != selected) onSelected(index) },
                    icon = { Icon(tab.icon, contentDescription = null) },
                    label = { Text(tab.label, fontSize = 11.sp, lineHeight = 14.sp) }
                )
            }
        }
        return
    }

    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelected by rememberUpdatedState(onSelected)
    val selectedIndex = remember { { currentSelected } }
    val selectIndex: (Int) -> Unit = remember {
        { index -> if (index != currentSelected) currentOnSelected(index) }
    }

    CompositionLocalProvider(LocalLiquidIsLightTheme provides isLight) {
        LiquidBottomTabs(
            selectedTabIndex = selectedIndex,
            onTabSelected = selectIndex,
            backdrop = backdrop,
            tabsCount = chromeTabs.size,
            modifier = modifier.fillMaxWidth().height(64.dp).selectableGroup(),
            transparency = transparency,
            reduceMotion = reduceMotion
        ) {
            chromeTabs.forEachIndexed { index, tab ->
                val isSelected = selected == index
                val contentColor = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                LiquidBottomTab(
                    onClick = { selectIndex(index) },
                    modifier = Modifier.semantics {
                        this.selected = isSelected
                        role = Role.Tab
                    }
                ) {
                    Icon(tab.icon, contentDescription = null, tint = contentColor)
                    Text(
                        text = tab.label,
                        color = contentColor,
                        fontSize = 11.sp,
                        lineHeight = 14.sp
                    )
                }
            }
        }
    }
}

@Composable
fun GlassPrimaryButton(
    text: String,
    backdrop: Backdrop,
    glassEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    transparency: Float = 0.55f,
    reduceMotion: Boolean = false
) {
    if (!glassEnabled || !enabled) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.fillMaxWidth().height(48.dp)
        ) {
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
        return
    }

    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    val tint = if (isLight) {
        lerp(MaterialTheme.colorScheme.primary, Color.Black, 0.2f)
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val amount = if (transparency.isFinite()) transparency.coerceIn(0f, 1f) else 0.55f
    CompositionLocalProvider(LocalLiquidIsLightTheme provides isLight) {
        LiquidButton(
            onClick = onClick,
            backdrop = backdrop,
            modifier = modifier.fillMaxWidth(),
            tint = tint,
            surfaceColor = Color.Black.copy(alpha = androidx.compose.ui.util.lerp(0.16f, 0.04f, amount)),
            transparency = amount,
            reduceMotion = reduceMotion
        ) {
            Text(
                text = text,
                color = Color.White,
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

/** The liquid toggle owns one toggleable action and its drag recognizer. */
@Composable
fun GlassQuickToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    transparency: Float = 0.55f,
    reduceMotion: Boolean = false
) {
    if (!checked) {
        Switch(
            checked = false,
            onCheckedChange = onCheckedChange,
            modifier = modifier
                .sizeIn(minWidth = 64.dp, minHeight = 48.dp)
                .semantics { stateDescription = "关闭" }
        )
        return
    }

    val isLight = MaterialTheme.colorScheme.background.luminance() > 0.5f
    CompositionLocalProvider(LocalLiquidIsLightTheme provides isLight) {
        LiquidToggle(
            selected = { checked },
            onSelect = onCheckedChange,
            backdrop = backdrop,
            modifier = modifier
                .sizeIn(minWidth = 64.dp, minHeight = 48.dp)
                .semantics { stateDescription = "开启" },
            transparency = transparency,
            reduceMotion = reduceMotion
        )
    }
}
