package app.xingchen.toolbox.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.tools.ToolSpec
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop

/** A single host gives each native tool its own concrete workflow and safe insets. */
@Composable
internal fun NativeToolScreen(
    tool: ToolSpec,
    favorite: Boolean,
    backdrop: LayerBackdrop,
    sceneBackdrop: LayerBackdrop,
    onBack: () -> Unit,
    onFavorite: () -> Unit
) {
    val glass = LocalGlassAppearance.current?.enabled == true
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxSize().then(if (glass) Modifier.layerBackdrop(backdrop) else Modifier)) {
            Box(Modifier.fillMaxSize().then(if (glass) Modifier.layerBackdrop(sceneBackdrop) else Modifier)) {
                NebulaCanvas(Modifier.fillMaxSize())
            }
            Scaffold(
                containerColor = androidx.compose.ui.graphics.Color.Transparent,
                contentWindowInsets = WindowInsets.safeDrawing,
                topBar = {
                    GlassCard(
                        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") }
                            Text(tool.title, Modifier.weight(1f), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            IconButton(onClick = onFavorite) {
                                Icon(if (favorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                                    if (favorite) "取消收藏" else "收藏工具",
                                    tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            ) { innerPadding ->
            Box(Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()) {
                when (tool.id) {
                    "batch_image" -> BatchImageContent()
                    "pdf_organize" -> PdfOrganizeContent()
                    "image_compress" -> ImageConvertContent()
                    "text_compare" -> TextCompareContent()
                    "image_stitch", "image_watermark", "image_split", "pdf_images" -> MediaToolContent(tool)
                    "video_parse" -> VideoParseContent()
                    "online_novel" -> NovelContent()
                    "video_search" -> VideoLibraryContent()
                    "online_music" -> MusicContent()
                    "temp_mail" -> TempMailContent()
                    "qr_code" -> QrCodeContent()
                    "file_hash" -> FileHashContent()
                    "archive_zip" -> ArchiveContent()
                    "focus_timer" -> FocusTimerContent()
                    "local_media" -> LocalMediaContent()
                    "image_ocr" -> OcrContent()
                    "image_edit" -> ImageEditContent()
                    "batch_rename" -> BatchRenameContent()
                    "audio_extract" -> AudioExtractContent()
                    "pdf_viewer" -> PdfReaderContent()
                    "notes", "todo" -> NotebookContent(tool.id)
                    "draw_lots" -> DrawLotsContent()
                    "habit_tracker" -> HabitContent()
                    "timetable" -> TimetableContent()
                    "ledger" -> LedgerContent()
                    "stopwatch" -> StopwatchContent()
                    "scoreboard" -> ScoreboardContent()
                    "spirit_level" -> LevelContent()
                    "storage_manager" -> StorageContent()
                    "markdown_editor" -> MarkdownContent()
                    "pdf_text" -> PdfTextContent()
                    "image_metadata" -> ImageMetadataContent()
                    "compass" -> CompassContent()
                    "screen_ruler" -> ScreenRulerContent()
                    "device_info" -> DeviceInfoContent()
                }
            }
            }
        }
    }
}
