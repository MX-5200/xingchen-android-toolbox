@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.xingchen.toolbox.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.PdfInputInfo
import app.xingchen.toolbox.features.PdfOrganizeEngine
import app.xingchen.toolbox.features.PdfOrganizeLogic
import app.xingchen.toolbox.features.PdfOrganizePlan
import app.xingchen.toolbox.features.MediaOutput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val UriListSaver: Saver<List<Uri>, Any> = listSaver(
    save = { it.map(Uri::toString) },
    restore = { values -> values.map(Uri::parse) }
)
private val StringListSaver: Saver<List<String>, Any> = listSaver(
    save = { it },
    restore = { it }
)

/** Lossless page-level PDF organizer. It never renders an input page to a bitmap. */
@Composable
internal fun PdfOrganizeContent() {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val task = rememberUtilityTask()
    var uris by rememberSaveable(stateSaver = UriListSaver) { mutableStateOf(emptyList()) }
    var infos by remember { mutableStateOf(emptyList<PdfInputInfo>()) }
    var ranges by rememberSaveable(stateSaver = StringListSaver) { mutableStateOf(emptyList<String>()) }
    var rotation by rememberSaveable { mutableStateOf(0) }
    var outputName by rememberSaveable { mutableStateOf("星辰整理.pdf") }
    var output by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }
    var pendingSave by rememberSaveable(stateSaver = MediaOutputSaver) { mutableStateOf<MediaOutput?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { selected ->
        if (selected.isNotEmpty() && !task.busy) {
            selected.forEach { retainUtilityReadPermission(context, it) }
            uris = selected
            infos = emptyList()
            ranges = emptyList()
            output = null
            task.start("正在检查 PDF 页面") {
                val loaded = PdfOrganizeEngine.inspect(context, selected) { task.progress.value = it }
                infos = loaded
                ranges = loaded.map { "1-${it.pages}" }
                task.success("已读取 ${loaded.size} 个 PDF；原件只读")
            }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { destination ->
        val pending = pendingSave
        pendingSave = null
        task.choosingDestination = false
        if (destination != null && pending != null) scope.launch {
            task.start("正在保存 PDF", bytesProgress = true) {
                NativeFiles.save(context, pending, destination)
                task.success("已保存到所选位置")
            }
        }
    }

    val plan: PdfOrganizePlan? = remember(infos, ranges, rotation, outputName) {
        if (infos.isEmpty()) null else runCatching {
            PdfOrganizeLogic.plan(infos, ranges, rotation, outputName)
        }.getOrNull()
    }
    val planError = if (infos.isNotEmpty() && plan == null) "请检查每个 PDF 的页码范围、页数和输出名称" else null

    LazyColumn(
        Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            ToolHero(
                "整理 PDF 页面",
                "合并、拆分、重排、旋转和删除页面。使用 PDF 页面对象处理，不把页面渲染成图片；密码、签名和损坏文件会明确拒绝。",
                Icons.Outlined.PictureAsPdf,
                "无损页面操作 · 原件只读"
            )
        }
        item {
            UtilityStep("01", "选择 PDF", Icons.Outlined.PictureAsPdf) {
                if (infos.isEmpty()) UtilityEmpty("选择一个或多个 PDF", "最多 ${PdfOrganizeLogic.MAX_INPUTS} 个、总大小 ${PdfOrganizeLogic.MAX_INPUT_BYTES / 1024 / 1024} MiB。页面会按下方文件顺序合并。")
                else Text("已选择 ${infos.size} 个 PDF，共 ${infos.sumOf { it.pages }} 页", style = androidx.compose.material3.MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                OutlinedButton(enabled = !task.busy, onClick = { picker.launch(arrayOf("application/pdf")) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.PictureAsPdf, null); Spacer(Modifier.size(8.dp)); Text(if (infos.isEmpty()) "选择 PDF" else "重新选择")
                }
            }
        }
        if (infos.isNotEmpty()) item {
            UtilityStep("02", "选择页面顺序", Icons.Outlined.PictureAsPdf) {
                Text("每行对应一个 PDF。用 1-3,5 表示第 1、2、3、5 页；调整范围即可拆分或删除页面。", style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
                infos.forEachIndexed { index, info ->
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("${index + 1}. ${info.name} · ${info.pages} 页 · ${info.bytes / 1024 / 1024} MiB", style = androidx.compose.material3.MaterialTheme.typography.labelLarge)
                        OutlinedTextField(
                            value = ranges.getOrElse(index) { "" },
                            onValueChange = { value -> ranges = ranges.toMutableList().also { while (it.size <= index) it += ""; it[index] = value.take(PdfOrganizeLogic.MAX_RANGE_CHARS) }; output = null },
                            enabled = !task.busy,
                            singleLine = true,
                            label = { Text("页码范围") },
                            placeholder = { Text("例如 1-3,5") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 90, 180, 270).forEach { degrees ->
                        FilterChip(selected = rotation == degrees, enabled = !task.busy, onClick = { rotation = degrees; output = null }, label = { Text("旋转 ${degrees}°") })
                    }
                }
                OutlinedTextField(outputName, { outputName = it.take(160); output = null }, enabled = !task.busy, singleLine = true, label = { Text("输出文件名") }, modifier = Modifier.fillMaxWidth())
                planError?.let { ToolNotice(it, error = true) }
                plan?.let { Text(PdfOrganizeLogic.pageSummary(it), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = androidx.compose.material3.MaterialTheme.colorScheme.primary) }
                Button(enabled = !task.busy && plan != null, onClick = {
                    val current = plan ?: return@Button
                    val sources = uris
                    task.start("正在整理 PDF 页面", bytesProgress = true) {
                        output = PdfOrganizeEngine.organize(context, sources, current) { task.progress.value = it }
                        task.success("PDF 已生成，可另存或分享；原件未修改")
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("生成整理后的 PDF") }
            }
        }
        item { UtilityTaskStatus(task) }
        output?.let { generated -> item {
            UtilityStep("完成", "PDF 输出", Icons.Outlined.PictureAsPdf) {
                Text(generated.displayName, style = androidx.compose.material3.MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("${generated.file.length() / 1024} KB · 页面对象级处理，不是图片重建", style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !task.busy, onClick = { pendingSave = generated; task.choosingDestination = true; exporter.launch(generated.displayName) }) { Icon(Icons.Outlined.SaveAlt, null); Spacer(Modifier.size(6.dp)); Text("另存") }
                    OutlinedButton(enabled = !task.busy, onClick = { NativeFiles.share(context, generated) }) { Icon(Icons.Outlined.Share, null); Spacer(Modifier.size(6.dp)); Text("分享") }
                }
            }
        } }
        item { ToolNotice("边界：不支持密码/加密、数字签名或损坏 PDF，不尝试破解；最多 ${PdfOrganizeLogic.MAX_PAGES} 页，输入和输出上限均为 ${PdfOrganizeLogic.MAX_INPUT_BYTES / 1024 / 1024} MiB。若来源是云盘，系统提供器需能完整读取并支持随机访问。", error = false) }
    }
}
