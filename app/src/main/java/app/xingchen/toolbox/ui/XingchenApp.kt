package app.xingchen.toolbox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import app.xingchen.toolbox.tools.FieldKeyboard
import app.xingchen.toolbox.tools.ToolCatalog
import app.xingchen.toolbox.tools.ToolCategory
import app.xingchen.toolbox.tools.ToolEngine
import app.xingchen.toolbox.tools.ToolField
import app.xingchen.toolbox.tools.ToolResult
import app.xingchen.toolbox.tools.ToolSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope

private const val MAX_FORM_INPUT_CHARACTERS = 6_000

// Enforced on every edit, so restoring a form never silently truncates a value.
private val InputSaver: Saver<Map<String, String>, Any> = listSaver(
    save = { state -> state.entries.flatMap { (key, value) -> listOf(key, value) } },
    restore = { saved -> saved.chunked(2).associate { it[0] to it.getOrElse(1) { "" } } }
)

/** The single public entry point used by MainActivity. */
@Composable
fun XingchenApp(initialToolId: String? = null, requestRevision: Long = 0L) {
    val preferences = rememberXingchenPreferences()
    var themeName by rememberSaveable { mutableStateOf(preferences.themeMode.name) }
    var uiStyleId by rememberSaveable { mutableStateOf(preferences.uiStyle.id) }
    var glassTransparency by rememberSaveable { mutableFloatStateOf(preferences.glassTransparency) }
    var reduceMotion by rememberSaveable { mutableStateOf(preferences.reduceMotion) }
    var hapticsEnabled by rememberSaveable { mutableStateOf(preferences.hapticsEnabled) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var retainedToolIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var currentToolId by rememberSaveable { mutableStateOf(initialToolId?.takeIf { ToolCatalog.find(it) != null }) }
    var homeSearch by rememberSaveable { mutableStateOf("") }
    var toolsSearch by rememberSaveable { mutableStateOf("") }
    var categoryName by rememberSaveable { mutableStateOf("全部") }
    var favoriteIds by remember { mutableStateOf(preferences.favoriteIds()) }
    var recentIds by remember { mutableStateOf(preferences.recentIds()) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showStyleDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showLicenseDialog by remember { mutableStateOf(false) }
    var showAccountDialog by remember { mutableStateOf(false) }
    var showAiDialog by remember { mutableStateOf(false) }
    var showNoticesDialog by remember { mutableStateOf(false) }
    var backendNotices by remember { mutableStateOf(emptyList<app.xingchen.toolbox.features.XingchenNotice>()) }
    val mode = runCatching { XingchenThemeMode.valueOf(themeName) }.getOrDefault(XingchenThemeMode.SYSTEM)
    val uiStyle = XingchenUiStyle.fromPreference(uiStyleId) ?: XingchenUiStyle.LIQUID_GLASS
    val glassEnabled = uiStyle.usesGlass

    XingchenTheme(mode, uiStyle) {
        val backdrop = rememberLayerBackdrop()
        val sceneBackdrop = rememberLayerBackdrop()
        val appearance = remember(glassEnabled, glassTransparency, reduceMotion, sceneBackdrop) {
            GlassAppearance(glassEnabled, glassTransparency, reduceMotion, sceneBackdrop)
        }
        val snackbar = remember { SnackbarHostState() }
        val context = LocalContext.current
        val view = LocalView.current
        val scope = rememberCoroutineScope()
        var pendingCrashReport by remember { mutableStateOf<String?>(null) }
        var historyCrashReport by remember { mutableStateOf<String?>(null) }
        val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            var refresh: kotlinx.coroutines.Job? = null
            fun foreground() {
                refresh?.cancel()
                refresh = scope.launch {
                    app.xingchen.toolbox.features.XingchenBackend.event(context, "app_open")
                    try {
                        backendNotices = app.xingchen.toolbox.features.XingchenBackend.announcements(context)
                        showNoticesDialog = backendNotices.isNotEmpty()
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                      catch (_: Exception) { /* Backend availability never blocks local tools. */ }
                }
            }
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_START) foreground()
                if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) refresh?.cancel()
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) foreground()
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer); refresh?.cancel() }
        }
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) {
                runCatching { app.xingchen.toolbox.features.AppStorageManager.trimOldTasks(context) }
            }
            pendingCrashReport = withContext(Dispatchers.IO) {
                runCatching { app.xingchen.toolbox.features.CrashReportStore.pending(context) }.getOrNull()
            }
        }
        val homeState = rememberSaveable(saver = androidx.compose.foundation.lazy.LazyListState.Saver) { androidx.compose.foundation.lazy.LazyListState() }
        val toolsState = rememberSaveable(saver = androidx.compose.foundation.lazy.LazyListState.Saver) { androidx.compose.foundation.lazy.LazyListState() }
        val favoritesState = rememberSaveable(saver = androidx.compose.foundation.lazy.LazyListState.Saver) { androidx.compose.foundation.lazy.LazyListState() }
        val mineState = rememberSaveable(saver = androidx.compose.foundation.lazy.LazyListState.Saver) { androidx.compose.foundation.lazy.LazyListState() }
        val toolStates = androidx.compose.runtime.saveable.rememberSaveableStateHolder()

        fun setStyle(value: XingchenUiStyle) {
            uiStyleId = value.id
            preferences.uiStyle = value
        }
        fun setReduceMotion(value: Boolean) {
            reduceMotion = value
            preferences.reduceMotion = value
        }
        fun setHaptics(value: Boolean) {
            hapticsEnabled = value
            preferences.hapticsEnabled = value
        }
        fun toggleFavorite(id: String) {
            val value = id !in favoriteIds
            preferences.setFavorite(id, value)
            favoriteIds = preferences.favoriteIds()
        }
        fun openTool(id: String) {
            scope.launch { app.xingchen.toolbox.features.XingchenBackend.event(context, "feature_open") }
            val retained = (listOf(id) + retainedToolIds.filterNot { it == id }).take(8)
            retainedToolIds.filterNot { it in retained }.forEach(toolStates::removeState)
            retainedToolIds = retained
            currentToolId = id
            preferences.markRecent(id)
            recentIds = preferences.recentIds()
        }

        LaunchedEffect(initialToolId, requestRevision) {
            if (requestRevision > 0 && initialToolId != null && ToolCatalog.find(initialToolId) != null) openTool(initialToolId)
        }
        val selectedTool = currentToolId?.let(ToolCatalog::find)
        BackHandler(enabled = selectedTool != null) { currentToolId = null }

        CompositionLocalProvider(LocalGlassAppearance provides appearance) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            if (selectedTool == null) {
                Box(Modifier.fillMaxSize().then(if (glassEnabled) Modifier.layerBackdrop(backdrop) else Modifier)) {
                    Box(Modifier.fillMaxSize().then(if (glassEnabled) Modifier.layerBackdrop(sceneBackdrop) else Modifier)) {
                        NebulaCanvas(Modifier.fillMaxSize())
                    }
                    AnimatedContent(
                        targetState = tab,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = {
                            fadeIn(tween(if (reduceMotion) 0 else 180)) togetherWith fadeOut(tween(if (reduceMotion) 0 else 90))
                        },
                        label = "main-page"
                    ) { visibleTab ->
                        when (visibleTab) {
                            0 -> HomeScreen(
                                search = homeSearch,
                                onSearchChange = { homeSearch = it.take(160) },
                                recentIds = recentIds,
                                favoriteIds = favoriteIds,
                                listState = homeState,
                                onOpenTool = ::openTool,
                                onFavorite = ::toggleFavorite,
                                onBrowse = { category ->
                                    categoryName = category; toolsSearch = ""; tab = 1
                                    scope.launch { toolsState.scrollToItem(0) }
                                }
                            )
                            1 -> ToolsScreen(
                                search = toolsSearch,
                                onSearchChange = { toolsSearch = it.take(160) },
                                categoryName = categoryName,
                                onCategoryChange = { categoryName = it; scope.launch { toolsState.scrollToItem(0) } },
                                favoriteIds = favoriteIds,
                                listState = toolsState,
                                onOpenTool = ::openTool,
                                onFavorite = ::toggleFavorite
                            )
                            2 -> FavoritesScreen(
                                favoriteIds = favoriteIds,
                                listState = favoritesState,
                                onOpenTool = ::openTool,
                                onFavorite = ::toggleFavorite,
                                onGoTools = { tab = 1 }
                            )
                            else -> MineScreen(
                                uiStyle = uiStyle,
                                transparency = glassTransparency,
                                reduceMotion = reduceMotion,
                                hapticsEnabled = hapticsEnabled,
                                themeMode = mode,
                                listState = mineState,
                                onStyleClick = { showStyleDialog = true },
                                onTransparencyChange = { glassTransparency = it },
                                onTransparencyFinished = { preferences.glassTransparency = glassTransparency },
                                onReduceMotionChange = ::setReduceMotion,
                                onHapticsChange = ::setHaptics,
                                onThemeClick = { showThemeDialog = true },
                                onPrivacy = { showPrivacyDialog = true },
                                onLicense = { showLicenseDialog = true },
                                onAccount = { showAccountDialog = true },
                                onAi = { showAiDialog = true },
                                onNotices = { showNoticesDialog = true },
                                onStorage = { openTool("storage_manager") },
                                 onCrashReports = {
                                     scope.launch {
                                         historyCrashReport = withContext(Dispatchers.IO) {
                                             runCatching { app.xingchen.toolbox.features.CrashReportStore.latest(context) }.getOrNull()
                                         } ?: "暂无可读取的故障报告。"
                                     }
                                 }
                            )
                        }
                    }
                }
            }

            if (selectedTool != null) {
                toolStates.SaveableStateProvider(selectedTool.id) {
                if (selectedTool.nativePage) {
                    NativeToolScreen(
                        tool = selectedTool,
                        favorite = selectedTool.id in favoriteIds,
                        backdrop = backdrop,
                        sceneBackdrop = sceneBackdrop,
                        onBack = { currentToolId = null },
                        onFavorite = { toggleFavorite(selectedTool.id) }
                    )
                } else ToolDetailScreen(
                    tool = selectedTool,
                    favorite = selectedTool.id in favoriteIds,
                    glassEnabled = glassEnabled,
                    backdrop = backdrop,
                    sceneBackdrop = sceneBackdrop,
                    onBack = { currentToolId = null },
                    onFavorite = { toggleFavorite(selectedTool.id) },
                    onCopy = { text ->
                        val copied = copyToClipboard(context, text)
                        scope.launch { snackbar.showSnackbar(if (copied) "结果已复制" else "结果过长，复制失败，请缩短输入后重试") }
                    },
                    onError = { message -> scope.launch { snackbar.showSnackbar(message) } },
                    onHaptic = { if (hapticsEnabled) view.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK) }
                )
                }
            }

            if (selectedTool == null) {
                MainTopBar(
                    tab = tab,
                    uiStyle = uiStyle,
                    onStyleClick = { showStyleDialog = true },
                    modifier = Modifier.align(Alignment.TopCenter)
                )
                GlassBottomNavigation(
                    backdrop = backdrop,
                    glassEnabled = glassEnabled,
                    selected = tab,
                    onSelected = {
                        if (tab != it && hapticsEnabled) view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        tab = it
                    },
                    transparency = glassTransparency,
                    reduceMotion = reduceMotion,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(horizontal = 36.dp, vertical = 22.dp)
                )
            }
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 92.dp, start = 16.dp, end = 16.dp)
            )
        }
        }

    if (showAiDialog) AiDialog { showAiDialog = false }
    if (showAccountDialog) AccountDialog { showAccountDialog = false }
    if (showNoticesDialog) NoticesDialog(backendNotices) { showNoticesDialog = false }
    if (showStyleDialog) {
        UiStyleDialog(
            current = uiStyle,
            onSelect = {
                setStyle(it)
                showStyleDialog = false
            },
            onDismiss = { showStyleDialog = false }
        )
    }
    if (showThemeDialog) {
        ThemeDialog(
            current = mode,
            onSelect = {
                themeName = it.name
                preferences.themeMode = it
                showThemeDialog = false
            },
            onDismiss = { showThemeDialog = false }
        )
    }
    if (showPrivacyDialog) InfoDialog(
        title = "数据与隐私",
        body = "本机计算、图片处理、文档和个人记录在手机完成，不上传。小说、影视、音乐、视频解析和临时邮箱需要联网，请求直接发往你选择的来源；下载引擎更新会访问 GitHub。邮箱地址及收件内容属于第三方邮箱服务，临时邮箱不适合接收重要账号资料。联网服务使用邮箱验证码登录；注册登录时服务端记录来源 IP、随机安装标识、应用版本和 Android API 级别用于风控。安装标识不使用 IMEI、广告 ID 或硬件序列号。风险日志按服务端策略保留，统计仅存汇总数量。本机离线工具不需要登录。应用不请求全盘存储权限；文件由系统选择器授权。记录、书架、收藏和下载保存在应用私有数据中，卸载会清除，请先导出需要保留的内容。邮件历史在本机使用 Android Keystore 加密；只有点击刷新、收件或开启自动刷新时才向邮箱来源请求。分享、另存和其他外部操作由你主动发起。",
        onDismiss = { showPrivacyDialog = false }
    )
    if (showLicenseDialog) {
        val license = rememberLicenseText()
        InfoDialog(title = "开源许可", body = license, onDismiss = { showLicenseDialog = false })
    }
    pendingCrashReport?.let { report ->
        CrashReportDialog(
            report = report,
            title = "上次崩溃报告",
            onConfirm = { app.xingchen.toolbox.features.CrashReportStore.acknowledge(context, report) },
            onDismiss = { pendingCrashReport = null }
        )
    }
    historyCrashReport?.let { report ->
        CrashReportDialog(report, "故障报告") { historyCrashReport = null }
    }
    }
}

@Composable
private fun MainTopBar(
    tab: Int,
    uiStyle: XingchenUiStyle,
    onStyleClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val title = when (tab) { 0 -> "星图"; 1 -> "工具"; 2 -> "收藏"; else -> "我的" }
    GlassCard(
        modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 14.dp, vertical = 6.dp),
        shape = RoundedCornerShape(24.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (tab == 0) Text("让每个小问题，都有清楚答案", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onStyleClick) {
                Icon(Icons.Outlined.Palette, "切换界面风格，当前${uiStyle.label}", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun HomeScreen(
    search: String,
    onSearchChange: (String) -> Unit,
    recentIds: List<String>,
    favoriteIds: Set<String>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onOpenTool: (String) -> Unit,
    onFavorite: (String) -> Unit,
    onBrowse: (String) -> Unit
) {
    val matches = remember(search) { ToolCatalog.tools.filter { it.matches(search) } }
    val daily = remember { listOf("notes", "todo", "habit_tracker", "timetable", "ledger", "draw_lots").mapNotNull(ToolCatalog::find) }
    val media = remember { listOf("image_compress", "qr_code", "image_stitch", "image_watermark", "pdf_images", "pdf_viewer").mapNotNull(ToolCatalog::find) }
    val entertainment = remember { listOf("video_parse", "online_novel", "video_search", "online_music").mapNotNull(ToolCatalog::find) }
    val utilities = remember { listOf("temp_mail", "file_hash", "compass", "screen_ruler").mapNotNull(ToolCatalog::find) }
    val fresh = remember { listOf("markdown_editor", "pdf_text", "image_metadata", "storage_manager").mapNotNull(ToolCatalog::find) }
    val density = LocalDensity.current
    val windowWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val columns = if (windowWidth < 330.dp || density.fontScale > 1.4f) 1 else 2
    val recent = remember(recentIds) { recentIds.mapNotNull(ToolCatalog::find) }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 80.dp, bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + 132.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            GlassCard(Modifier.fillMaxWidth().padding(horizontal = 20.dp), shape = RoundedCornerShape(28.dp), tint = MaterialTheme.colorScheme.primaryContainer) {
                Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("日常有解，尽在星辰", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text("随手打开，生活有解", fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp)
                    Text("${ToolCatalog.tools.size} 项工具 · 记录、创作与影音阅读", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    SearchField(value = search, onValueChange = onSearchChange, placeholder = "搜索视频、小说、邮箱、打卡…")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("全部", ToolCategory.MEDIA.label, ToolCategory.READING.label, ToolCategory.OFFICE.label, ToolCategory.IMAGE.label).forEach { category ->
                            AssistChip(onClick = { onBrowse(category) }, label = { Text(if (category == "全部") "全部工具" else category) })
                        }
                    }
                }
            }
        }
        if (search.isNotBlank()) {
            item { SectionHeader("搜索结果", if (matches.isEmpty()) "换个说法" else "${matches.size} 项") }
            if (matches.isEmpty()) item { EmptySearchCard(search, onBrowse) }
            items(matches, key = { "search_${it.id}" }) { tool -> ToolListRow(tool, tool.id in favoriteIds, onOpenTool, onFavorite) }
        } else {
            item { SectionHeader("影音与阅读", "搜索 · 阅读 · 播放 · 保存") }
            items(entertainment.chunked(columns), key = { "entertainment_${it.first().id}" }) { row ->
                FeaturedToolRow(row, favoriteIds, onOpenTool, onFavorite)
            }
            item { SectionHeader("这次的新工具", "写作 · 文档 · 图片隐私 · 空间") }
            items(fresh.chunked(columns), key = { "fresh_${it.first().id}" }) { row ->
                FeaturedToolRow(row, favoriteIds, onOpenTool, onFavorite)
            }
            item { SectionHeader("最近使用", if (recent.isEmpty()) "还没有记录" else "按时间排序") }
            if (recent.isEmpty()) {
                item { EmptyRecentCard(Modifier.padding(horizontal = 20.dp)) }
            } else {
                items(recent.take(4), key = { "recent_${it.id}" }) { tool -> ToolListRow(tool, tool.id in favoriteIds, onOpenTool, onFavorite) }
            }
            item { SectionHeader("日常记录", "便签 · 打卡 · 课表 · 记账") }
            items(daily.chunked(columns), key = { "daily_${it.first().id}" }) { row ->
                FeaturedToolRow(row, favoriteIds, onOpenTool, onFavorite)
            }
            item { SectionHeader("随手工具", "邮箱 · 校验 · 指南针 · 直尺") }
            items(utilities.chunked(columns), key = { "utilities_${it.first().id}" }) { row ->
                FeaturedToolRow(row, favoriteIds, onOpenTool, onFavorite)
            }
            item { SectionHeader("图片与文档", "选择文件 · 处理 · 导出") }
            items(media.chunked(columns), key = { "media_${it.first().id}" }) { row ->
                FeaturedToolRow(row, favoriteIds, onOpenTool, onFavorite)
            }
            item {
                OutlinedButton(onClick = { onBrowse("全部") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                    Text("查看全部 ${ToolCatalog.tools.size} 项工具")
                }
            }
        }
    }
}

@Composable
private fun ToolsScreen(
    search: String,
    onSearchChange: (String) -> Unit,
    categoryName: String,
    onCategoryChange: (String) -> Unit,
    favoriteIds: Set<String>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onOpenTool: (String) -> Unit,
    onFavorite: (String) -> Unit
) {
    val categories = listOf("全部") + ToolCategory.entries.map { it.label }
    val selected = ToolCategory.entries.firstOrNull { it.label == categoryName }
    val tools = remember(selected, search) {
        ToolCatalog.tools.filter { (selected == null || it.category == selected) && it.matches(search) }.sortedBy { !it.nativePage }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 80.dp, bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + 132.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { Column(Modifier.padding(horizontal = 20.dp)) {
            SearchField(value = search, onValueChange = onSearchChange, placeholder = "搜索 ${ToolCatalog.tools.size} 项工具")
            Spacer(Modifier.height(12.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(categories) { category ->
                    AssistChip(
                        onClick = { onCategoryChange(category) },
                        label = { Text(category) },
                        leadingIcon = if (category == categoryName) ({ Icon(Icons.Outlined.Check, null, Modifier.size(16.dp)) }) else null,
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = if (category == categoryName) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                        )
                    )
                }
            }
        } }
        item { Text("${tools.size} 项工具", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
        items(tools, key = { it.id }) { tool -> ToolListRow(tool, tool.id in favoriteIds, onOpenTool, onFavorite) }
    }
}

@Composable
private fun FavoritesScreen(
    favoriteIds: Set<String>,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onOpenTool: (String) -> Unit,
    onFavorite: (String) -> Unit,
    onGoTools: () -> Unit
) {
    val tools = remember(favoriteIds) { ToolCatalog.tools.filter { it.id in favoriteIds } }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 80.dp, bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + 132.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (tools.isEmpty()) item {
            EmptyFavorites(onGoTools, Modifier.padding(horizontal = 20.dp))
        } else {
            item { Text("已收藏 ${tools.size} 项", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
            items(tools, key = { it.id }) { tool -> ToolListRow(tool, true, onOpenTool, onFavorite) }
        }
    }
}

@Composable
private fun MineScreen(
    uiStyle: XingchenUiStyle,
    transparency: Float,
    reduceMotion: Boolean,
    hapticsEnabled: Boolean,
    themeMode: XingchenThemeMode,
    listState: androidx.compose.foundation.lazy.LazyListState,
    onStyleClick: () -> Unit,
    onTransparencyChange: (Float) -> Unit,
    onTransparencyFinished: () -> Unit,
    onReduceMotionChange: (Boolean) -> Unit,
    onHapticsChange: (Boolean) -> Unit,
    onThemeClick: () -> Unit,
    onPrivacy: () -> Unit,
    onLicense: () -> Unit,
    onAccount: () -> Unit,
    onAi: () -> Unit,
    onNotices: () -> Unit,
    onStorage: () -> Unit,
    onCrashReports: () -> Unit
) {
    val glassEnabled = uiStyle.usesGlass
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 76.dp, bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + 132.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("让星辰更合你意", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("外观与交互，都由你决定", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            SettingsCard(Modifier.padding(horizontal = 20.dp)) {
                SettingsRow(Icons.Outlined.Palette, "界面风格", "${uiStyle.label} · 适用于首页与全部工具", onClick = onStyleClick)
                HorizontalDivider(Modifier.padding(start = 52.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                SettingsRow(Icons.Outlined.DarkMode, "明暗模式", themeMode.label, onClick = onThemeClick)
            }
        }
        item {
            GlassCard(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Tune, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text("玻璃透明度", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${(transparency * 100).toInt()}%", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    Text(if (glassEnabled) "拖动即预览，文字与图标保持清晰" else "开启液态玻璃后可调节", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (glassEnabled) {
                        com.kyant.backdrop.catalog.components.LiquidSlider(
                            value = { transparency },
                            onValueChange = onTransparencyChange,
                            onValueChangeFinished = onTransparencyFinished,
                            valueRange = 0f..1f,
                            visibilityThreshold = 0.001f,
                            backdrop = LocalGlassAppearance.current!!.scene,
                            reduceMotion = reduceMotion,
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        )
                    } else {
                        Slider(value = transparency, onValueChange = {}, enabled = false,
                            valueRange = 0f..1f, modifier = Modifier.fillMaxWidth())
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("更实", style = MaterialTheme.typography.labelSmall)
                        Text("更透", style = MaterialTheme.typography.labelSmall)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("柔和" to 0.25f, "均衡" to 0.55f, "通透" to 0.85f).forEach { (label, value) ->
                            AssistChip(
                                enabled = glassEnabled,
                                onClick = { onTransparencyChange(value); onTransparencyFinished() },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }
        }
        item {
            SettingsCard(Modifier.padding(horizontal = 20.dp)) {
                SettingsSwitchRow(Icons.Outlined.AutoAwesome, "减少动态效果", "关闭页面淡入与玻璃弹性过渡", reduceMotion, onReduceMotionChange)
                HorizontalDivider(Modifier.padding(start = 52.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                SettingsSwitchRow(Icons.Outlined.Smartphone, "触感反馈", "切换入口和执行工具时轻触反馈", hapticsEnabled, onHapticsChange)
            }
        }
        item {
            SettingsCard(Modifier.padding(horizontal = 20.dp)) {
                SettingsRow(Icons.Outlined.AutoAwesome, "AI 助手", "默认模型、自定义 API、签到与额度", onClick = onAi)
                SettingsRow(Icons.Outlined.Info, "公告", "查看应用公告", onClick = onNotices)
                SettingsRow(Icons.Outlined.Shield, "账号与反馈", "邮箱验证登录、注册与意见反馈", onClick = onAccount)
                SettingsRow(Icons.Outlined.Settings, "储存空间", "查看占用、清理阅读缓存与旧临时结果", onClick = onStorage)
                HorizontalDivider(Modifier.padding(start = 52.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                SettingsRow(Icons.Outlined.Shield, "数据与隐私", "本机处理与联网来源说明", onClick = onPrivacy)
                HorizontalDivider(Modifier.padding(start = 52.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                SettingsRow(Icons.Outlined.Info, "开源许可", "Backdrop 与第三方声明", onClick = onLicense)
                HorizontalDivider(Modifier.padding(start = 52.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                SettingsRow(Icons.Outlined.Info, "故障报告", "查看、复制或分享最近的崩溃记录", onClick = onCrashReports)
            }
        }
        item {
            GlassCard(Modifier.padding(horizontal = 20.dp).fillMaxWidth(), tint = MaterialTheme.colorScheme.primaryContainer) {
                Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Star, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("星辰工具箱", fontWeight = FontWeight.SemiBold)
                        Text("${ToolCatalog.tools.size} 项实用工具 · v${app.xingchen.toolbox.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    GlassCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp), content = content)
    }
}

@Composable
private fun SettingsRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, summary: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.Medium); Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun SettingsSwitchRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.Medium); Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ToolListRow(tool: ToolSpec, favorite: Boolean, onOpen: (String) -> Unit, onFavorite: (String) -> Unit) {
    GlassCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        shape = RoundedCornerShape(20.dp),
        onClick = { onOpen(tool.id) }
    ) {
        Row(Modifier.padding(horizontal = 15.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            ToolIconBadge(tool)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(tool.title, fontWeight = FontWeight.SemiBold)
                Text(tool.subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { onFavorite(tool.id) }) { Icon(if (favorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder, "收藏", tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun FeaturedToolRow(tools: List<ToolSpec>, favoriteIds: Set<String>, onOpen: (String) -> Unit, onFavorite: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        tools.forEach { tool ->
            Box(Modifier.weight(1f)) { FeaturedToolCard(tool, tool.id in favoriteIds, onOpen, onFavorite) }
        }
    }
}

@Composable
private fun FeaturedToolCard(tool: ToolSpec, favorite: Boolean, onOpen: (String) -> Unit, onFavorite: (String) -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), tint = MaterialTheme.colorScheme.primaryContainer, onClick = { onOpen(tool.id) }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ToolIconBadge(tool, compact = true)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { onFavorite(tool.id) }, modifier = Modifier.size(48.dp)) { Icon(if (favorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder, "收藏", modifier = Modifier.size(18.dp)) }
            }
            Text(tool.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(tool.subtitle, style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ToolIconBadge(tool: ToolSpec, compact: Boolean = false) {
    val tint = when (tool.category) { ToolCategory.CALCULATE -> MaterialTheme.colorScheme.primary; ToolCategory.CONVERT -> MaterialTheme.colorScheme.secondary; ToolCategory.TEXT -> MaterialTheme.colorScheme.tertiary; ToolCategory.DEVELOP -> Color(0xFFDA7B40); ToolCategory.TIME -> Color(0xFF8A70E8); ToolCategory.OFFICE -> MaterialTheme.colorScheme.primary; ToolCategory.IMAGE -> MaterialTheme.colorScheme.tertiary; ToolCategory.DEVICE -> MaterialTheme.colorScheme.secondary; ToolCategory.MEDIA -> MaterialTheme.colorScheme.tertiary; ToolCategory.READING -> MaterialTheme.colorScheme.secondary; ToolCategory.NETWORK -> MaterialTheme.colorScheme.primary }
    Surface(shape = RoundedCornerShape(if (compact) 12.dp else 14.dp), color = tint.copy(alpha = .13f)) {
        Icon(toolIcon(tool.id, tool.category), null, tint = tint, modifier = Modifier.padding(if (compact) 9.dp else 11.dp).size(if (compact) 22.dp else 24.dp))
    }
}

@Composable
private fun SectionHeader(title: String, trailing: String) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(trailing, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SearchField(value: String, onValueChange: (String) -> Unit, placeholder: String) {
    OutlinedTextField(value, onValueChange, modifier = Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(placeholder) }, leadingIcon = { Icon(Icons.Outlined.Search, "搜索") }, trailingIcon = if (value.isNotEmpty()) ({ IconButton(onClick = { onValueChange("") }) { Icon(Icons.Outlined.Close, "清除") } }) else null, shape = RoundedCornerShape(18.dp))
}

@Composable
private fun EmptySearchCard(query: String, onBrowse: (String) -> Unit) {
    GlassCard(Modifier.fillMaxWidth().padding(horizontal = 20.dp), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("没有找到“$query”", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("试试工具名称、分类或更短的关键词。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { onBrowse("全部") }) { Text("查看全部工具") }
        }
    }
}

@Composable
private fun EmptyRecentCard(modifier: Modifier = Modifier) {
    GlassCard(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) { Text("打开一个工具后，它会出现在这里", modifier = Modifier.padding(18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
private fun EmptyFavorites(onGoTools: () -> Unit, modifier: Modifier = Modifier) {
    GlassCard(modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.FavoriteBorder, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(42.dp))
            Text("还没有收藏", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("在工具卡片上点亮爱心，常用工具会集中在这里", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = onGoTools) { Text("去工具库看看") }
        }
    }
}

@Composable
private fun ToolDetailScreen(
    tool: ToolSpec,
    favorite: Boolean,
    glassEnabled: Boolean,
    backdrop: com.kyant.backdrop.backdrops.LayerBackdrop,
    sceneBackdrop: com.kyant.backdrop.backdrops.LayerBackdrop,
    onBack: () -> Unit,
    onFavorite: () -> Unit,
    onCopy: (String) -> Unit,
    onError: (String) -> Unit,
    onHaptic: () -> Unit
) {
    val initial = remember(tool.id) {
        tool.fields.associate { field ->
            field.id to when {
                tool.id == "timestamp" && field.id == "datetime" -> java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                tool.id == "timestamp" && field.id == "timestamp" -> java.time.Instant.now().epochSecond.toString()
                tool.id in setOf("date_diff", "workdays") && field.id == "start" -> java.time.LocalDate.now().toString()
                tool.id in setOf("date_diff", "workdays") && field.id == "end" -> java.time.LocalDate.now().plusDays(7).toString()
                tool.id == "date_add" && field.id == "date" -> java.time.LocalDate.now().toString()
                else -> field.defaultValue
            }
        }
    }
    var inputState by rememberSaveable(tool.id, stateSaver = InputSaver) { mutableStateOf(initial) }
    var selectedActionId by rememberSaveable(tool.id) { mutableStateOf(tool.actions.firstOrNull()?.id.orEmpty()) }
    var result by remember(tool.id) { mutableStateOf<ToolResult?>(null) }
    var running by remember(tool.id) { mutableStateOf(false) }
    var inputError by remember(tool.id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val reduceMotion = LocalGlassAppearance.current?.reduceMotion ?: false

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (glassEnabled) Modifier.layerBackdrop(backdrop) else Modifier)) {
            Box(Modifier.fillMaxSize().then(if (glassEnabled) Modifier.layerBackdrop(sceneBackdrop) else Modifier)) {
                NebulaCanvas(Modifier.fillMaxSize())
            }
            ToolFormFrame(
                tool = tool,
                favorite = favorite,
                onBack = onBack,
                onFavorite = onFavorite,
                action = {
                    GlassPrimaryButton(
                        text = if (running) "正在处理…" else tool.actions.firstOrNull { it.id == selectedActionId }?.label ?: "执行",
                        backdrop = sceneBackdrop,
                        glassEnabled = glassEnabled,
                        transparency = LocalGlassAppearance.current?.transparency ?: 0.55f,
                        reduceMotion = reduceMotion,
                        enabled = !running,
                        onClick = execute@ {
                            if (running) return@execute
                            keyboard?.hide()
                            focusManager.clearFocus()
                            onHaptic()
                            running = true
                            val inputs = inputState.toMap()
                            val actionId = selectedActionId
                            scope.launch {
                                try {
                                    result = withContext(Dispatchers.Default) { ToolEngine.run(tool.id, actionId, inputs) }
                                    inputError = null
                                    // Wait for the measured result item before revealing it.
                                    androidx.compose.runtime.withFrameNanos { }
                                    androidx.compose.runtime.withFrameNanos { }
                                    val resultIndex = listState.layoutInfo.totalItemsCount - 1
                                    if (resultIndex >= 0) {
                                        if (reduceMotion) listState.scrollToItem(resultIndex)
                                        else listState.animateScrollToItem(resultIndex)
                                    }
                                } catch (error: kotlinx.coroutines.CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    result = null
                                    inputError = error.message?.takeIf { it.isNotBlank() } ?: "执行失败，请检查输入"
                                    onError(inputError!!)
                                } finally { running = false }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item(key = "summary") { ToolFormIntro(tool) }
                    item(key = "parameters") {
                        ToolFormParameters(tool.fields.size) {
                            if (tool.actions.size > 1) {
                                ToolFormActions(tool.actions, selectedActionId, enabled = !running) { actionId ->
                                    selectedActionId = actionId
                                    result = null
                                }
                            }
                            tool.fields.forEach { field ->
                                androidx.compose.runtime.key(field.id) {
                                    FieldEditor(field, inputState[field.id].orEmpty(), enabled = !running) { value ->
                                        val updated = inputState + (field.id to value)
                                        if (updated.values.sumOf { it.length } <= MAX_FORM_INPUT_CHARACTERS) {
                                            inputState = updated
                                            inputError = null
                                            result = null
                                        } else inputError = "本工具输入总量最多 6000 个字符，请缩短内容"
                                    }
                                }
                            }
                            inputError?.let { ToolNotice(it, error = true) }
                            if (running) ToolFormProgress()
                        }
                    }
                    item(key = "result") {
                        ToolFormResultTransition(result, reduceMotion) { output ->
                            ResultCard(output, onCopy, tool.id)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FieldEditor(field: ToolField, value: String, enabled: Boolean = true, onValueChange: (String) -> Unit) {
    if (field.choices.isNotEmpty()) {
        ChoiceField(field, value, enabled, onValueChange)
        return
    }
    val keyboardType = when (field.keyboard) {
        FieldKeyboard.TEXT -> KeyboardType.Text
        FieldKeyboard.NUMBER -> KeyboardType.Number
        FieldKeyboard.DECIMAL -> KeyboardType.Decimal
    }
    // Formulae need operators; any numeric field can opt into a full keyboard for signed/exponent input.
    var fullKeyboard by rememberSaveable(field.id) { mutableStateOf(field.id == "expression") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(field.label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
            if (field.keyboard != FieldKeyboard.TEXT) TextButton(
                enabled = enabled,
                onClick = { fullKeyboard = !fullKeyboard },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) { Text(if (fullKeyboard) "切换数字键盘" else "切换完整键盘", style = MaterialTheme.typography.labelSmall) }
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = field.label },
            placeholder = { Text(if (field.multiline) "输入或粘贴${field.label}" else "输入${field.label}") },
            minLines = if (field.multiline) 3 else 1,
            maxLines = if (field.multiline) 8 else 1,
            singleLine = !field.multiline,
            textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (fullKeyboard) KeyboardType.Text else keyboardType,
                autoCorrectEnabled = false,
                imeAction = if (field.multiline) androidx.compose.ui.text.input.ImeAction.Default else androidx.compose.ui.text.input.ImeAction.Done
            ),
            shape = RoundedCornerShape(16.dp)
        )
        if (field.hint.isNotBlank() || field.multiline) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                Text(field.hint, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (field.multiline) Text("${value.length} 字符", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ChoiceField(field: ToolField, value: String, enabled: Boolean, onValueChange: (String) -> Unit) {
    var expanded by remember(field.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(field.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
        if (field.choices.size <= 3) {
            ToolFormChoices(field.choices, value, enabled, onValueChange)
        } else Box(Modifier.fillMaxWidth()) {
            OutlinedButton(
                enabled = enabled,
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "${field.label}：$value" },
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
            ) {
                Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                Text("⌄", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
            }
            DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
                field.choices.forEach { choice ->
                    DropdownMenuItem(
                        enabled = enabled,
                        text = { Text(choice, fontWeight = if (choice == value) FontWeight.SemiBold else FontWeight.Normal) },
                        leadingIcon = if (choice == value) ({ Icon(Icons.Outlined.Check, null, Modifier.size(18.dp)) }) else null,
                        onClick = { onValueChange(choice); expanded = false }
                    )
                }
            }
        }
        if (field.hint.isNotBlank()) Text(field.hint, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ResultCard(result: ToolResult, onCopy: (String) -> Unit, toolId: String) {
    ToolFormResultPanel(result, toolId, onCopy)
}

private fun copyToClipboard(context: Context, text: String): Boolean = runCatching {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText("星辰工具结果", text))
    true
}.getOrDefault(false)

@Composable
internal fun NebulaCanvas(modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val secondary = MaterialTheme.colorScheme.secondary
    val background = MaterialTheme.colorScheme.background
    val style = LocalXingchenUiStyle.current
    Canvas(modifier) {
        // The sampled source is opaque; transparent window pixels cannot turn black in a lens.
        drawRect(background)
        if (style == XingchenUiStyle.MINIMAL) return@Canvas
        if (style == XingchenUiStyle.MATERIAL) {
            drawRect(Brush.verticalGradient(listOf(primary.copy(alpha = .055f), Color.Transparent), endY = size.height * .5f))
            return@Canvas
        }
        drawCircle(Brush.radialGradient(listOf(secondary.copy(alpha = .14f), Color.Transparent)), radius = size.minDimension * .56f, center = androidx.compose.ui.geometry.Offset(size.width * .72f, size.height * .77f))
        drawCircle(Brush.radialGradient(listOf(primary.copy(alpha = .18f), Color.Transparent)), radius = size.minDimension * .46f, center = androidx.compose.ui.geometry.Offset(size.width * .86f, size.height * .12f))
        drawCircle(Brush.radialGradient(listOf(tertiary.copy(alpha = .13f), Color.Transparent)), radius = size.minDimension * .32f, center = androidx.compose.ui.geometry.Offset(size.width * .04f, size.height * .52f))
        val path = Path().apply { moveTo(0f, size.height * .26f); cubicTo(size.width * .3f, size.height * .16f, size.width * .62f, size.height * .34f, size.width, size.height * .23f) }
        drawPath(path, color = primary.copy(alpha = .08f), style = Stroke(width = 1.5.dp.toPx()))
    }
}

@Composable
private fun UiStyleDialog(current: XingchenUiStyle, onSelect: (XingchenUiStyle) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("界面风格") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("切换首页、工具内页与卡片外观，明暗模式单独设置。", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                XingchenUiStyle.entries.forEach { style ->
                    val selected = style == current
                    Surface(
                        shape = RoundedCornerShape(if (style == XingchenUiStyle.MINIMAL) 12.dp else 20.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    ) {
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(style) })
                                .padding(horizontal = 12.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(if (style.usesGlass) "${style.label} · 默认" else style.label,
                                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(style.description, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                Text("玻璃透明度会保留，切回液态玻璃即可继续使用。", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } }
    )
}

@Composable
private fun ThemeDialog(current: XingchenThemeMode, onSelect: (XingchenThemeMode) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("明暗模式") },
        text = {
            Column(Modifier.selectableGroup()) {
                XingchenThemeMode.entries.forEach { mode ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = mode == current, role = Role.RadioButton,
                            onClick = { onSelect(mode) }).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = mode == current, onClick = null)
                        Text(mode.label, Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun InfoDialog(title: String, body: String, onDismiss: () -> Unit) {
    val scroll = rememberScrollState()
    AlertDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false), modifier = Modifier.fillMaxWidth(.92f), title = { Text(title) }, text = { Text(body, modifier = Modifier.height(360.dp).verticalScroll(scroll), lineHeight = 21.sp) }, confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } })
}

@Composable
private fun rememberLicenseText(): String {
    val context = LocalContext.current
    return remember { runCatching {
        listOf("Backdrop-LICENSE.txt", "NOTICE.txt", "GPL-3.0.txt", "jsoup-LICENSE", "commonmark-LICENSE.txt").joinToString("\n\n────────\n\n") { name ->
            "$name\n\n" + context.assets.open("licenses/$name").bufferedReader().use { it.readText() }
        }
    }.getOrElse { "部分许可文件暂未找到，请查看源码中的第三方声明。" } }
}

private fun ToolSpec.matches(query: String): Boolean = query.trim().split(Regex("\\s+")).all { word ->
    title.contains(word, ignoreCase = true) || subtitle.contains(word, ignoreCase = true) ||
        category.label.contains(word, ignoreCase = true) || id.contains(word, ignoreCase = true)
}
