package app.xingchen.toolbox.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.BuildConfig
import app.xingchen.toolbox.features.AppStorageManager
import app.xingchen.toolbox.features.StoragePolicy
import app.xingchen.toolbox.features.StorageSnapshot

@Composable
internal fun StorageContent() {
    val context = LocalContext.current
    val task = rememberUtilityTask()
    var snapshot by remember { mutableStateOf<StorageSnapshot?>(null) }
    var confirm by remember { mutableStateOf<StoragePolicy.Group?>(null) }
    var confirmRuntime by remember { mutableStateOf(false) }
    fun refresh() = task.start("正在计算应用占用") { snapshot = AppStorageManager.inspect(context) }
    LaunchedEffect(Unit) { refresh() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { ToolHero("空间用在哪里", "安装包、原生运行库、在线缓存与个人文件分别统计。这里仅清理可恢复的应用缓存，不删除书架、导入的 TXT、笔记或下载作品。", Icons.Outlined.Storage,
            if (BuildConfig.BUNDLED_MEDIA_ENGINE) "标准版 · ARM64 优先" else "精简版 · 无 Python / FFmpeg") }
        item { OutlinedButton(enabled = !task.busy, onClick = { refresh() }) { Text("刷新占用") }; UtilityTaskStatus(task) }
        snapshot?.let { data ->
            item {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("安装与运行组件", style = MaterialTheme.typography.titleMedium)
                        StorageValue("APK 文件", data.apkBytes)
                        StorageValue("系统解压的原生组件", data.nativeBytes)
                        StorageValue("按使用初始化的 Python / FFmpeg", data.runtimeBytes)
                        if (!BuildConfig.BUNDLED_MEDIA_ENGINE && data.runtimeBytes > 0) OutlinedButton(
                            enabled = !task.busy, onClick = { confirmRuntime = true }) { Text("移除旧版运行组件") }
                        Text("这是可见文件的逻辑大小，不含系统优化代码和文件系统开销，可能与系统设置中的数字不同。标准版组件在首次使用对应功能时解压；精简版通过本机公开页、API 和直链完成解析下载。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("个人内容", style = MaterialTheme.typography.titleMedium)
                        StorageValue("导入的本地书籍", data.importedBytes)
                        StorageValue("下载作品", data.downloadBytes)
                        StorageValue("缓存合计", data.cacheBytes)
                        Text("下载作品需要在下载工具中另存后处理。此页不会删除个人内容或重置设置。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            data.groups.forEach { info -> item {
                GlassCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(info.group.title, style = MaterialTheme.typography.titleMedium)
                        Text(info.group.description, style = MaterialTheme.typography.bodySmall)
                        StorageValue("占用", info.total)
                        Text("当前可清理 ${utilityBytes(info.reclaimable)} · ${info.files} 个文件", color = MaterialTheme.colorScheme.primary)
                        OutlinedButton(enabled = !task.busy && info.files > 0, onClick = { confirm = info.group }) { Text("清理${info.group.title}") }
                    }
                }
            } }
        }
        item { ToolNotice("临时结果请及时另存。启动时会清理 24 小时未更新的遗留任务；仅在临时输出超过 128 MiB 时，回收超过 7 天的旧结果。近期任务和个人文件保留。") }
    }
    if (confirmRuntime) AlertDialog(onDismissRequest = { confirmRuntime = false }, title = { Text("移除旧版运行组件？") },
        text = { Text("仅移除之前标准版解压的 Python / FFmpeg 与 yt-dlp 文件。当前精简版不使用这些组件；书籍、笔记、下载作品和设置保留。以后安装标准版会重新初始化运行组件。") },
        confirmButton = { TextButton(onClick = {
            confirmRuntime = false
            task.start("正在移除未使用的运行组件") {
                val bytes = AppStorageManager.removeUnusedRuntime(context)
                snapshot = AppStorageManager.inspect(context)
                task.success("已释放 ${utilityBytes(bytes)}")
            }
        }) { Text("移除组件") } },
        dismissButton = { TextButton(onClick = { confirmRuntime = false }) { Text("取消") } })
    confirm?.let { group ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text("清理${group.title}？") },
            text = { Text(group.description + "。清理后旧预览可能需要重新生成。") },
            confirmButton = { TextButton(onClick = {
                confirm = null
                task.start("正在清理缓存") {
                    val freed = AppStorageManager.clear(context, group)
                    snapshot = AppStorageManager.inspect(context)
                    task.success("已释放 ${utilityBytes(freed)}")
                }
            }) { Text("确认清理") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } })
    }
}

@Composable
private fun StorageValue(label: String, bytes: Long) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(utilityBytes(bytes), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
    }
}
