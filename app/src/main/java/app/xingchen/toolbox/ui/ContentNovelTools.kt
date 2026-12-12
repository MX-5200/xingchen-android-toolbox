@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.xingchen.toolbox.ui

import android.content.Context
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.xingchen.toolbox.features.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Composable
internal fun NovelContent() {
    val context = LocalContext.current
    val store = remember(context) { ContentLibraryStore.get(context) }
    val scope = rememberCoroutineScope()
    val request = remember { ContentRequest() }
    val chapterRequest = remember { ContentRequest() }
    var source by rememberSaveable { mutableStateOf("all") }
    var sourceStatuses by remember { mutableStateOf(emptyList<ContentSourceStatus>()) }
    var query by rememberSaveable { mutableStateOf("") }
    var tab by rememberSaveable { mutableStateOf("search") }
    var submitted by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var result by remember { mutableStateOf<ContentPage<ContentBook>?>(null) }
    var shelf by remember { mutableStateOf(emptyList<ContentBookProgress>()) }
    var shelfRevision by remember { mutableIntStateOf(0) }
    var selectedJson by rememberSaveable { mutableStateOf("") }
    var stage by rememberSaveable { mutableIntStateOf(0) }
    var novel by remember { mutableStateOf<ContentNovel?>(null) }
    var selectedChapter by rememberSaveable { mutableStateOf("") }
    var starred by remember { mutableStateOf(false) }
    var chapterQuery by rememberSaveable { mutableStateOf("") }
    var body by remember { mutableStateOf(emptyList<String>()) }
    var readerReady by remember { mutableStateOf(false) }
    var fontSize by rememberSaveable { mutableIntStateOf(19) }
    var readingTheme by rememberSaveable { mutableIntStateOf(0) }
    val readerState = rememberLazyListState()
    val book = remember(selectedJson) { runCatching { ContentCodec.bookFromJson(selectedJson) }.getOrNull() }
    val current = novel?.chapters?.firstOrNull { it.id == selectedChapter }
    val fastProgress = remember(context) { context.getSharedPreferences("content-reader-position", Context.MODE_PRIVATE) }
    fun savePosition() {
        val b = novel?.book ?: return
        if (stage != 2 || !readerReady || current == null) return
        fastProgress.edit().putString(b.key, "${current.id}|${readerState.firstVisibleItemIndex}|${readerState.firstVisibleItemScrollOffset}").apply()
        scope.launch {
            try { store.saveProgress(b, current.id, readerState.firstVisibleItemIndex, readerState.firstVisibleItemScrollOffset); shelfRevision++ }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { chapterRequest.report("阅读进度保存失败：${e.message.orEmpty()}") }
        }
    }
    fun search(reset: Boolean = true) {
        if (reset && query.isBlank()) { request.report("请输入书名或作者"); return }
        val selectedSource = source
        val keyword = if (reset) query.trim() else submitted
        val targetPage = if (reset) 1 else page + 1
        if (reset) { submitted = keyword; page = 1; result = null; sourceStatuses = emptyList() }
        request.run(scope) {
            val searchResult = ContentProviders.searchBooks(context, selectedSource, keyword, targetPage)
            val response = searchResult.page
            sourceStatuses = searchResult.statuses
            result = if (reset) response else response.copy(items = (result?.items.orEmpty() + response.items).distinctBy { it.key })
            page = targetPage
        }
    }
    fun loadNovel() {
        val b = book ?: return
        novel = null; readerReady = false; body = emptyList()
        request.run(scope) {
            val document = ContentProviders.novel(context, b)
            val progress = store.progress(document.book)
            starred = progress?.starred ?: false
            if (selectedChapter.isBlank() || document.chapters.none { it.id == selectedChapter }) {
                selectedChapter = progress?.chapter?.takeIf { id -> document.chapters.any { it.id == id } }
                    ?: document.chapters.firstOrNull { !it.locked }?.id ?: document.chapters.first().id
            }
            novel = document
        }
    }
    fun openBook(target: ContentBook) {
        request.cancel(false); chapterRequest.cancel(false)
        novel = null; selectedChapter = ""; body = emptyList(); readerReady = false; chapterQuery = ""
        selectedJson = ContentCodec.bookJson(target); stage = 1
    }
    fun loadChapter() {
        val n = novel ?: return
        val ch = current ?: return
        readerReady = false; body = emptyList()
        chapterRequest.run(scope) {
            body = ContentCodec.paragraphs(ContentProviders.chapter(context, n.book, ch))
            val progress = store.progress(n.book)
            val fast = fastProgress.getString(n.book.key, null)?.split('|')
            val index = if (fast?.getOrNull(0) == ch.id) fast.getOrNull(1)?.toIntOrNull() ?: 0 else if (progress?.chapter == ch.id) progress.paragraph else 0
            val offset = if (fast?.getOrNull(0) == ch.id) fast.getOrNull(2)?.toIntOrNull() ?: 0 else if (progress?.chapter == ch.id) progress.offset else 0
            readerState.scrollToItem(index.coerceIn(0, body.size + 1), offset.coerceAtLeast(0))
            store.saveProgress(n.book, ch.id, index.coerceIn(0, body.size + 1), offset.coerceAtLeast(0))
            readerReady = true; shelfRevision++
        }
    }
    fun readChapter(chapter: ContentChapter) {
        if (chapter.locked) { request.report("该章节需要原平台授权。目录已标出授权章节，可阅读其他公开章节。"); return }
        savePosition(); chapterRequest.cancel(false); readerReady = false; body = emptyList()
        selectedChapter = chapter.id; stage = 2
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) request.run(scope) { val imported = store.importTxt(uri); shelfRevision++; openBook(imported) }
    }
    LaunchedEffect(selectedJson) { if (book != null) loadNovel() }
    LaunchedEffect(novel, selectedChapter, stage) { if (stage == 2 && novel != null) loadChapter() }
    LaunchedEffect(shelfRevision, tab) {
        try { shelf = store.books() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (e: Exception) { request.report("书架读取失败：${e.message.orEmpty()}") }
    }
    LaunchedEffect(readerReady, selectedChapter, stage) {
        if (!readerReady || stage != 2) return@LaunchedEffect
        val readingBook = novel?.book ?: return@LaunchedEffect
        val chapterId = selectedChapter
        snapshotFlow { readerState.firstVisibleItemIndex to readerState.firstVisibleItemScrollOffset }.collectLatest { (index, offset) ->
            delay(500)
            fastProgress.edit().putString(readingBook.key, "$chapterId|$index|$offset").apply()
            try { store.saveProgress(readingBook, chapterId, index, offset) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { chapterRequest.report("阅读进度保存失败：${e.message.orEmpty()}") }
        }
    }
    val view = LocalView.current
    DisposableEffect(stage, readerReady, novel?.book?.key, selectedChapter) {
        val readingBook = novel?.book
        val chapterId = selectedChapter
        val active = stage == 2 && readerReady
        val previousScreenOn = view.keepScreenOn
        if (active) view.keepScreenOn = true
        onDispose {
            if (active && readingBook != null) fastProgress.edit().putString(readingBook.key, "$chapterId|${readerState.firstVisibleItemIndex}|${readerState.firstVisibleItemScrollOffset}").apply()
            view.keepScreenOn = previousScreenOn
        }
    }
    DisposableEffect(Unit) { onDispose { request.cancel(false); chapterRequest.cancel(false) } }
    BackHandler(stage > 0) {
        if (stage == 2) { savePosition(); chapterRequest.cancel(false); stage = 1 }
        else { request.cancel(false); selectedJson = ""; novel = null; stage = 0; shelfRevision++ }
    }

    if (stage == 2 && book != null) {
        val paper = when (readingTheme) { 1 -> Color(0xFFF3ECD9); 2 -> Color(0xFF172126); else -> MaterialTheme.colorScheme.surface }
        val ink = when (readingTheme) { 1 -> Color(0xFF40392F); 2 -> Color(0xFFDDDCD3); else -> MaterialTheme.colorScheme.onSurface }
        Column(Modifier.fillMaxSize().background(paper)) {
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = { savePosition(); chapterRequest.cancel(false); stage = 1 }) { Text("目录", color = ink) }
                TextButton(onClick = { fontSize = (fontSize - 1).coerceAtLeast(15) }, enabled = fontSize > 15) { Text("字号 −", color = ink) }
                TextButton(onClick = { fontSize = (fontSize + 1).coerceAtMost(32) }, enabled = fontSize < 32) { Text("字号 +", color = ink) }
                TextButton(onClick = { readingTheme = (readingTheme + 1) % 3 }) { Text(listOf("纸色", "夜读", "随系统")[readingTheme], color = ink) }
            }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ContentLoading(request, "正在读取目录…")
                ContentError(request) { loadNovel() }
                ContentLoading(chapterRequest, "正在载入正文…")
                ContentError(chapterRequest) { loadChapter() }
            }
            if (readerReady) LazyColumn(Modifier.fillMaxWidth().weight(1f), state = readerState, contentPadding = PaddingValues(horizontal = 22.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                item {
                    Text(book.title, color = ink.copy(alpha = 0.6f), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(14.dp))
                    Text(current?.title.orEmpty(), color = ink, style = MaterialTheme.typography.headlineSmall)
                }
                items(body.size) { index -> SelectionContainer { Text(body[index], color = ink, fontSize = fontSize.sp, lineHeight = (fontSize * 1.75f).sp, textAlign = TextAlign.Justify) } }
                item {
                    val chapters = novel?.chapters.orEmpty()
                    val index = chapters.indexOfFirst { it.id == selectedChapter }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(enabled = index > 0, onClick = { readChapter(chapters[index - 1]) }) { Text("上一章") }
                        FilledTonalButton(enabled = index >= 0 && index + 1 < chapters.size, onClick = { readChapter(chapters[index + 1]) }) { Text("下一章") }
                    }
                    Spacer(Modifier.height(22.dp))
                }
            }
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (stage == 1 && book != null) {
            item {
                TextButton(onClick = { request.cancel(false); selectedJson = ""; novel = null; stage = 0; shelfRevision++ }) { Text("返回书架与搜索") }
                ContentHero(if (book.source == "local") "本机阅读" else ContentProviders.sourceName(context, book.source), book.title,
                    novel?.book?.author?.takeIf { it.isNotBlank() } ?: book.author.ifBlank { "目录与阅读位置保存在本机" }) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(enabled = novel != null && !request.loading, onClick = { current?.let { readChapter(it) } }) { Text("继续阅读") }
                        OutlinedButton(onClick = {
                            val target = novel?.book ?: book
                            scope.launch { try { store.starBook(target, !starred); starred = !starred; shelfRevision++ }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (e: Exception) { request.report(e.message ?: "收藏失败") } }
                        }) { Icon(if (starred) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (starred) "已收藏" else "加入书架") }
                    }
                }
            }
            item { ContentLoading(request, "正在读取目录…"); ContentError(request) { loadNovel() } }
            novel?.let { document ->
                item {
                    if (document.book.description.isNotBlank()) Text(document.book.description, style = MaterialTheme.typography.bodyMedium, maxLines = 6, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${document.chapters.size} 章 · ${document.chapters.count { !it.locked }} 章公开可读", Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    OutlinedTextField(chapterQuery, { chapterQuery = it }, Modifier.fillMaxWidth(), label = { Text("查找章节") }, singleLine = true)
                }
                items(document.chapters.filter { chapterQuery.isBlank() || it.title.contains(chapterQuery, true) }, key = { it.id }) { chapter ->
                    GlassCard(Modifier.fillMaxWidth(), tint = if (chapter.id == selectedChapter) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface, onClick = { readChapter(chapter) }) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(chapter.title, style = MaterialTheme.typography.bodyLarge)
                            if (chapter.locked) Text("需要原平台授权", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else if (chapter.id == selectedChapter) Text("上次阅读", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        } else {
            item {
                ContentHero("星辰阅读", "把喜欢的故事，随身带着", "搜索原站公开章节，收藏并续读；也可导入本机 TXT。") {
                    OutlinedButton(onClick = { picker.launch(arrayOf("text/plain", "text/*", "application/octet-stream")) }, enabled = !request.loading) { Text("导入本机 TXT") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilterChip(selected = tab == "search", onClick = { tab = "search" }, label = { Text("书源搜索") })
                    FilterChip(selected = tab == "shelf", onClick = { tab = "shelf"; shelfRevision++ }, label = { Text("我的书架 · ${shelf.size}") })
                }
            }
            if (tab == "search") {
                item {
                    ContentSourceSelector(ContentKind.BOOK, source) { selected -> request.cancel(false); source = selected; result = null; sourceStatuses = emptyList(); submitted = ""; page = 1 }
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("书名或作者") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }))
                    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { search() }) { Text("搜索书籍") }
                        if (source == "gutenberg") TextButton(onClick = { query = "l.zh"; search() }) { Text("浏览中文经典") }
                    }
                    ContentSearchStatuses(sourceStatuses, enabled = !request.loading) { retry -> source = retry; query = submitted.ifBlank { query }; search() }
                }
                item { ContentLoading(request, "正在搜索书源…"); ContentError(request) { search() } }
                result?.let { response ->
                    if (response.items.isEmpty() && !request.loading) item { ContentEmpty("没有找到匹配的书籍", "试试更短的书名、作者名，或切换另一个书源。") }
                    items(response.items, key = { it.key }) { entry -> ContentListCard(entry.title, listOf(ContentProviders.sourceName(context, entry.source), entry.author).filter(String::isNotBlank).joinToString(" · "), entry.description, entry.cover) { openBook(entry) } }
                    if (response.hasNext) item { OutlinedButton(onClick = { search(false) }, enabled = !request.loading, modifier = Modifier.fillMaxWidth()) { Text("加载更多") } }
                }
                if (result == null && !request.loading && request.error == null) item { ContentEmpty("从一个书名开始", "可同时搜索多个已启用来源；支持中文维基文库、原站公开章节和自定义 TXT 书目。") }
            } else {
                item { ContentLoading(request, "正在导入…"); ContentError(request) { request.run(scope) { shelf = store.books() } } }
                if (shelf.isEmpty()) item { ContentEmpty("书架还空着", "搜索一本书加入书架，或导入 TXT；读到的位置会自动记住。") }
                items(shelf, key = { it.book.key }) { saved -> ContentListCard(saved.book.title,
                    listOfNotNull(if (saved.starred) "已收藏" else "最近阅读", saved.book.author.takeIf { it.isNotBlank() }).joinToString(" · "),
                    if (saved.chapter.isBlank()) saved.book.description else "已保存阅读位置，点按继续", saved.book.cover) { openBook(saved.book) } }
            }
        }
    }
}
