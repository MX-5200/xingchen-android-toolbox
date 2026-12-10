@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.xingchen.toolbox.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.xingchen.toolbox.tools.ToolAction
import app.xingchen.toolbox.tools.ToolCatalog
import app.xingchen.toolbox.tools.ToolCategory
import app.xingchen.toolbox.tools.ToolResult
import app.xingchen.toolbox.tools.ToolSpec

/** The measured bars keep form fields clear of both system bars and the keyboard. */
@Composable
internal fun ToolFormFrame(
    tool: ToolSpec,
    favorite: Boolean,
    onBack: () -> Unit,
    onFavorite: () -> Unit,
    action: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    Scaffold(
        modifier = Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .imePadding(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Box(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center) {
                GlassCard(Modifier.widthIn(max = 840.dp).fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
                    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") }
                        Column(Modifier.weight(1f).padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(tool.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(tool.category.label, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = onFavorite) {
                            Icon(if (favorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                                if (favorite) "取消收藏" else "收藏工具",
                                tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        bottomBar = {
            Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center) {
                Box(Modifier.widthIn(max = 800.dp).fillMaxWidth()) { action() }
            }
        }
    ) { bars ->
        Box(Modifier.fillMaxSize().padding(bars).consumeWindowInsets(bars), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 840.dp).fillMaxSize()) { content() }
        }
    }
}

/** A short description replaces the duplicated headline and oversized hero. */
@Composable
internal fun ToolFormIntro(tool: ToolSpec) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Icon(toolIcon(tool.id, tool.category), null, Modifier.padding(top = 2.dp).size(20.dp),
            tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(tool.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("离线可用 · 本机处理", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun ToolFormParameters(count: Int, content: @Composable ColumnScope.() -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Icon(Icons.Outlined.Tune, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text("输入参数", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold)
                Text("$count 项", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            content()
        }
    }
}

@Composable
internal fun ToolFormActions(actions: List<ToolAction>, selected: String, enabled: Boolean, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("处理方式", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            actions.forEach { action ->
                FilterChip(selected = selected == action.id, enabled = enabled, onClick = { onSelect(action.id) },
                    label = { Text(action.label) },
                    leadingIcon = if (selected == action.id) ({ Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) }) else null)
            }
        }
    }
}

@Composable
internal fun ToolFormChoices(choices: List<String>, value: String, enabled: Boolean, onValueChange: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        choices.forEach { choice ->
            FilterChip(selected = value == choice, enabled = enabled, onClick = { onValueChange(choice) },
                label = { Text(choice) },
                leadingIcon = if (value == choice) ({ Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) }) else null)
        }
    }
}

@Composable
internal fun ToolFormProgress() {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text("正在本机处理…", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

/** Only the output changes; field focus and saved input stay outside the transition. */
@Composable
internal fun ToolFormResultTransition(result: ToolResult?, reduceMotion: Boolean, content: @Composable (ToolResult) -> Unit) {
    AnimatedContent(
        targetState = result,
        modifier = Modifier.fillMaxWidth(),
        transitionSpec = {
            (fadeIn(tween(if (reduceMotion) 0 else 180)) togetherWith fadeOut(tween(if (reduceMotion) 0 else 90)))
                .using(SizeTransform(clip = false, sizeAnimationSpec = { _, _ -> tween(if (reduceMotion) 0 else 180) }))
        },
        label = "tool-form-result"
    ) { visible ->
        if (visible == null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                Icon(Icons.Outlined.Info, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("完成输入后点击下方按钮。结果支持长按选择与复制。", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else content(visible)
    }
}

@Composable
internal fun ToolFormResultPanel(result: ToolResult, toolId: String, onCopy: (String) -> Unit) {
    val code = toolId in setOf("json", "base64", "url", "unicode", "hash", "uuid", "password", "radix", "color", "html", "utf8_hex", "url_parse")
    val category = ToolCatalog.find(toolId)?.category
    val metric = category in setOf(ToolCategory.CALCULATE, ToolCategory.CONVERT) && result.value.length <= 64 && '\n' !in result.value
    GlassCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), tint = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = .12f)) {
                    Icon(Icons.Outlined.Check, null, Modifier.padding(7.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("处理结果", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Text(result.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = { onCopy(result.value) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                    Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp))
                    Text("复制", Modifier.padding(start = 6.dp))
                }
            }
            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = .78f)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    if (code) Text("等宽文本 · 可长按选择", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SelectionContainer {
                        Text(if (result.value.isEmpty()) "（空文本）" else result.value.take(6000),
                            modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface,
                            style = if (metric) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.bodyMedium,
                            fontFamily = if (code) FontFamily.Monospace else FontFamily.Default,
                            fontWeight = if (metric) FontWeight.SemiBold else FontWeight.Normal,
                            lineHeight = if (metric) MaterialTheme.typography.headlineMedium.lineHeight else 22.sp,
                            softWrap = true)
                    }
                    if (result.value.length > 6000) Text("仅预览前 6000 个字符；上方复制按钮可复制完整结果。",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            result.details.forEach { (label, value) ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { onCopy(value) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                            Text("复制此项", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    SelectionContainer {
                        Text(value.take(6000), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium,
                            fontFamily = if (code) FontFamily.Monospace else FontFamily.Default,
                            color = MaterialTheme.colorScheme.onSurface)
                    }
                    if (value.length > 6000) Text("仅预览前 6000 个字符，复制此项可获得完整内容。",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
