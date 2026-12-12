@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.xingchen.toolbox.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.xingchen.toolbox.features.*

@Composable
internal fun VideoLibraryContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val request = remember { ContentRequest() }
    var source by rememberSaveable { mutableStateOf("all") }
    var sourceStatuses by remember { mutableStateOf(emptyList<ContentSourceStatus>()) }
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var results by remember { mutableStateOf<ContentPage<ContentVideo>?>(null) }
    var selectedId by rememberSaveable { mutableStateOf("") }
    var detailSource by rememberSaveable { mutableStateOf("") }
    var detail by remember { mutableStateOf<ContentVideo?>(null) }
    var lineIndex by rememberSaveable { mutableIntStateOf(0) }
    var episodeIndex by rememberSaveable { mutableIntStateOf(-1) }
    var episodeQuery by rememberSaveable { mutableStateOf("") }
    fun load(reset: Boolean = true) {
        val selectedSource = source
        val targetPage = if (reset) 1 else page + 1
        val keyword = submitted
        if (reset) { results = null; page = 1; sourceStatuses = emptyList() }
        request.run(scope) {
            val searchResult = ContentProviders.videos(context, selectedSource, keyword, targetPage)
            val response = searchResult.page
            sourceStatuses = searchResult.statuses
            results = if (reset) response else response.copy(items = (results?.items.orEmpty() + response.items).distinctBy { "${it.source}:${it.id}" })
            page = targetPage
        }
    }
    fun search() { selectedId = ""; detail = null; episodeIndex = -1; submitted = query.trim(); load() }
    fun loadDetail() {
        if (selectedId.isBlank()) return
        val selectedSource = detailSource; val id = selectedId
        detail = null
        request.run(scope) {
            detail = ContentProviders.video(context, selectedSource, id)
            if (lineIndex !in detail!!.lines.indices) lineIndex = 0
            val count = detail?.lines?.getOrNull(lineIndex)?.episodes?.size ?: 0
            if (episodeIndex >= count) episodeIndex = -1
        }
    }
    fun chooseSource(selected: String) {
        request.cancel(false)
        detail?.title?.let { query = it; submitted = it }
        source = selected; selectedId = ""; detail = null; episodeIndex = -1; results = null; page = 1
        load()
    }
    LaunchedEffect(Unit) { if (selectedId.isBlank()) load() }
    LaunchedEffect(selectedId, detailSource) { if (selectedId.isNotBlank()) loadDetail() }
    DisposableEffect(Unit) { onDispose { request.cancel(false) } }
    BackHandler(selectedId.isNotBlank()) { request.cancel(false); selectedId = ""; detail = null; episodeIndex = -1; if (results == null) load() }
    val line = detail?.lines?.getOrNull(lineIndex)
    val episode = line?.episodes?.getOrNull(episodeIndex)
    Column(Modifier.fillMaxSize()) {
        if (episode != null && detail != null) {
            key(episode.url) { StreamPlayer(episode.url, "${detail!!.title} · ${episode.title}", modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (selectedId.isBlank()) {
                item {
                    ContentHero("星辰片库", "从搜索，到下一集", "并发搜索已启用片源，查看简介、来源和完整选集；可添加自己的 MacCMS JSON 片源。")
                    ContentSourceSelector(ContentKind.VIDEO, source, ::chooseSource)
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("影片、剧集或演员") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }))
                    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { search() }) { Text("搜索片库") }
                        TextButton(onClick = { query = ""; submitted = ""; load() }, enabled = !request.loading) { Text("最近更新") }
                    }
                    ContentSearchStatuses(sourceStatuses, enabled = !request.loading) { retry -> source = retry; load() }
                }
                item { ContentLoading(request, "正在读取片源…"); ContentError(request) { load() } }
                results?.let { response ->
                    if (response.items.isEmpty() && !request.loading) item { ContentEmpty("暂未找到匹配的影片", "请查看各来源状态；试试不同关键词，或选择单一片源重试。") }
                    items(response.items, key = { "${it.source}:${it.id}" }) { video ->
                        ContentListCard(video.title, listOf(ContentProviders.sourceName(context, video.source), video.year, video.area, video.category, video.remarks).filter(String::isNotBlank).joinToString(" · "), video.description, video.cover) {
                            request.cancel(false); lineIndex = 0; episodeIndex = -1; episodeQuery = ""; detailSource = video.source; selectedId = video.id; detail = null
                        }
                    }
                    if (response.hasNext) item { OutlinedButton(onClick = { load(false) }, enabled = !request.loading, modifier = Modifier.fillMaxWidth()) { Text("加载更多影片") } }
                }
            } else {
                item { TextButton(onClick = { request.cancel(false); selectedId = ""; detail = null; episodeIndex = -1; if (results == null) load() }) { Text("返回搜索结果") } }
                item { ContentLoading(request, "正在读取影片详情…"); ContentError(request) { loadDetail() } }
                detail?.let { video ->
                    item {
                        ContentHero(ContentProviders.sourceName(context, video.source), video.title,
                            listOf(video.year, video.area, video.category, video.remarks).filter(String::isNotBlank).joinToString(" · ")) {
                            if (episodeIndex < 0 && line?.episodes?.isNotEmpty() == true) Button(onClick = { episodeIndex = 0 }) { Text("播放 ${line.episodes.first().title}") }
                        }
                        if (video.actor.isNotBlank()) Text("主演 · ${video.actor}", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (video.description.isNotBlank()) Text(video.description, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 8)
                    }
                    item {
                        Text("切换搜索来源", style = MaterialTheme.typography.titleMedium)
                        ContentSourceSelector(ContentKind.VIDEO, source, ::chooseSource)
                        if (video.lines.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            video.lines.forEachIndexed { index, choice -> FilterChip(selected = index == lineIndex, onClick = {
                                // Different lines need not have identical episode numbering/order.
                                episodeIndex = -1
                                lineIndex = index
                            }, label = { Text(choice.name) }) }
                        }
                    }
                    if (video.lines.isEmpty()) item { ContentEmpty("原站没有返回可直放线路", "可以切换另一片源继续搜索。本页面只播放原站实际返回的视频流。") }
                    line?.let { selectedLine ->
                        item {
                            Text("选集 · ${selectedLine.episodes.size} 集", style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(episodeQuery, { episodeQuery = it }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("查找集数") }, singleLine = true)
                            if (episode != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(enabled = episodeIndex > 0, onClick = { episodeIndex-- }) { Text("上一集") }
                                FilledTonalButton(enabled = episodeIndex + 1 < selectedLine.episodes.size, onClick = { episodeIndex++ }) { Text("下一集") }
                                TextButton(onClick = { episodeIndex = -1 }) { Text("停止播放") }
                            }
                        }
                        items(selectedLine.episodes.withIndex().filter { episodeQuery.isBlank() || it.value.title.contains(episodeQuery, true) }, key = { it.index }) { indexed ->
                            GlassCard(Modifier.fillMaxWidth(), tint = if (indexed.index == episodeIndex) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface, onClick = { episodeIndex = indexed.index }) {
                                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(indexed.value.title, style = MaterialTheme.typography.bodyLarge)
                                    if (indexed.index == episodeIndex) Text("正在播放", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
