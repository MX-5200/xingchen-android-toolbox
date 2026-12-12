@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.xingchen.toolbox.ui

import android.content.ComponentName
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.xingchen.toolbox.features.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun contentMusicItem(song: ContentSong, uri: String): MediaItem = MediaItem.Builder().setMediaId(song.key).setUri(uri)
    .setMediaMetadata(MediaMetadata.Builder().setTitle(song.title).setArtist(song.artist).setAlbumTitle(song.album)
        .setExtras(Bundle().apply { putString("content_song", ContentCodec.songJson(song)) }).build()).build()

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun MusicContent() {
    val context = LocalContext.current
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val application = context.applicationContext
    val store = remember(application) { ContentLibraryStore.get(application) }
    val scope = rememberCoroutineScope()
    val request = remember { ContentRequest() }
    val playRequest = remember { ContentRequest() }
    var tab by rememberSaveable { mutableStateOf("local") }
    var source by rememberSaveable { mutableStateOf("all") }
    var sourceStatuses by remember { mutableStateOf(emptyList<ContentSourceStatus>()) }
    var query by rememberSaveable { mutableStateOf("") }
    var submitted by rememberSaveable { mutableStateOf("") }
    var page by rememberSaveable { mutableIntStateOf(1) }
    var results by remember { mutableStateOf<ContentPage<ContentSong>?>(null) }
    var locals by remember { mutableStateOf(emptyList<ContentSong>()) }
    var favourites by remember { mutableStateOf(emptyList<ContentSong>()) }
    var libraryRevision by remember { mutableIntStateOf(0) }
    var controllerRetry by remember { mutableIntStateOf(0) }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var connected by remember { mutableStateOf(false) }
    var currentSong by remember { mutableStateOf<ContentSong?>(null) }
    var requestedSong by remember { mutableStateOf<ContentSong?>(null) }
    var currentFavourite by remember { mutableStateOf(false) }
    var displayQueue by remember { mutableStateOf(emptyList<ContentSong>()) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var scrub by remember { mutableFloatStateOf(0f) }
    var scrubbing by remember { mutableStateOf(false) }
    var repeatOne by remember { mutableStateOf(false) }
    var playerError by remember { mutableStateOf<String?>(null) }
    fun refresh() {
        request.run(scope) { locals = store.songs(false); favourites = store.songs(true) }
    }
    fun search(reset: Boolean = true) {
        if (reset && query.isBlank()) { request.report("请输入歌名或歌手"); return }
        val keyword = if (reset) query.trim() else submitted
        val targetPage = if (reset) 1 else page + 1
        val selectedSource = source
        if (reset) { results = null; page = 1; submitted = keyword; sourceStatuses = emptyList() }
        request.run(scope) {
            val searchResult = ContentProviders.songs(context, selectedSource, keyword, targetPage)
            val response = searchResult.page
            sourceStatuses = searchResult.statuses
            results = if (reset) response else response.copy(items = (results?.items.orEmpty() + response.items).distinctBy { it.key })
            page = targetPage
        }
    }
    fun play(song: ContentSong, queue: List<ContentSong> = displayQueue) {
        requestedSong = song
        val control = controller
        if (control == null || !control.isConnected) { playRequest.report("播放器尚未连接，请稍候或重连"); return }
        playerError = null
        playRequest.run(scope) {
            val uri = ContentProviders.songUri(context, song)
            displayQueue = queue.ifEmpty { listOf(song) }
            if (song.source == "local" && displayQueue.all { it.source == "local" } && displayQueue.size in 2..100) {
                val items = displayQueue.map { contentMusicItem(it, it.uri) }
                val selected = displayQueue.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
                control.setMediaItems(items, selected, 0L)
            } else control.setMediaItem(contentMusicItem(song, uri))
            control.prepare(); control.play(); currentSong = song; position = 0L
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) request.run(scope) {
            val imported = store.importMusic(uris)
            locals = store.songs(false); favourites = store.songs(true); tab = "local"; libraryRevision++
            imported.firstOrNull()?.let { play(it, imported) }
        }
    }
    DisposableEffect(application, controllerRetry) {
        var disposed = false
        connected = false
        val token = SessionToken(application, ComponentName(application, ContentPlaybackService::class.java))
        val future = MediaController.Builder(application, token).buildAsync()
        future.addListener({
            if (!disposed) {
                try { controller = future.get(); connected = true }
                catch (e: Exception) { playRequest.report("播放器连接失败，请点重新连接：${e.cause?.message ?: e.message.orEmpty()}") }
            }
        }, ContextCompat.getMainExecutor(application))
        onDispose { disposed = true; controller = null; connected = false; MediaController.releaseFuture(future) }
    }
    DisposableEffect(controller) {
        val control = controller
        fun sync() {
            if (control == null || !control.isConnected) return
            playing = control.isPlaying
            buffering = control.playbackState == Player.STATE_BUFFERING
            repeatOne = control.repeatMode == Player.REPEAT_MODE_ONE
            val item = control.currentMediaItem
            currentSong = item?.mediaMetadata?.extras?.getString("content_song")?.let { runCatching { ContentCodec.songFromJson(it) }.getOrNull() }
            duration = control.duration.coerceAtLeast(0L)
            position = control.currentPosition.coerceAtLeast(0L)
        }
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) { sync() }
            override fun onPlayerError(error: PlaybackException) { playerError = "播放失败（${error.errorCodeName}），可重新获取音频或换源。"; buffering = false }
        }
        control?.addListener(listener); sync()
        onDispose { control?.removeListener(listener) }
    }
    LaunchedEffect(controller) {
        val control = controller ?: return@LaunchedEffect
        while (true) {
            if (control.isConnected) {
                position = control.currentPosition.coerceAtLeast(0L)
                duration = control.duration.coerceAtLeast(0L)
                playing = control.isPlaying
            }
            delay(600)
        }
    }
    LaunchedEffect(libraryRevision) {
        try { locals = store.songs(false); favourites = store.songs(true) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (e: Exception) { request.report("音乐库读取失败：${e.message.orEmpty()}") }
    }
    LaunchedEffect(currentSong?.key, libraryRevision) {
        currentFavourite = false
        currentSong?.let { song ->
            try { currentFavourite = store.isSongStarred(song) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { playRequest.report("收藏读取失败：${e.message.orEmpty()}") }
        }
    }
    DisposableEffect(Unit) { onDispose { request.cancel(false); playRequest.cancel(false) } }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ContentHero("星辰音乐", "让旋律，接着走", "本机音乐与原站在线搜索，支持收藏、锁屏控制和后台播放。") {
                Button(onClick = { picker.launch(arrayOf("audio/*")) }, enabled = !request.loading) { Text("选择本机音乐") }
            }
        }
        if (!connected) item {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("正在连接媒体服务…", style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { controllerRetry++ }) { Text("重新连接") }
                }
            }
        }
        currentSong?.let { song -> item {
            GlassCard(Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ContentCover(song.cover, song.title, Modifier.size(72.dp))
                     Text(if (buffering) "音频缓冲中" else if (playing) "正在播放" else "已暂停", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(song.title, style = MaterialTheme.typography.headlineSmall)
                    Text(listOf(song.artist, song.album).filter(String::isNotBlank).joinToString(" · ").ifBlank { "本机音乐" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (song.source == "itunes-preview") {
                        Text("仅播放原站提供的短试听；完整曲目请前往 Apple 原站。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        TextButton(onClick = { runCatching { uriHandler.openUri("https://music.apple.com/us/song/${song.id}") }.onFailure { playRequest.report("无法打开原站") } }) { Text("前往原站") }
                    }
                    if (buffering) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Slider(value = if (scrubbing) scrub else position.coerceAtMost(duration.coerceAtLeast(1L)).toFloat(), onValueChange = { scrubbing = true; scrub = it },
                        onValueChangeFinished = { controller?.seekTo(scrub.toLong()); scrubbing = false }, valueRange = 0f..duration.coerceAtLeast(1L).toFloat(), enabled = duration > 0L && connected)
                    Text("${contentTime(if (scrubbing) scrub.toLong() else position)} / ${contentTime(duration)}", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val index = displayQueue.indexOfFirst { it.key == song.key }
                        OutlinedButton(enabled = connected && (controller?.hasPreviousMediaItem() == true || index > 0), onClick = {
                            if (controller?.hasPreviousMediaItem() == true) controller?.seekToPreviousMediaItem() else displayQueue.getOrNull(index - 1)?.let { play(it) }
                        }) { Text("上一首") }
                        Button(enabled = connected, onClick = {
                            if (playing) controller?.pause() else {
                                if (controller?.playbackState == Player.STATE_ENDED) controller?.seekTo(0)
                                controller?.prepare(); controller?.play()
                            }
                        }) { Text(if (playing) "暂停" else "播放") }
                        OutlinedButton(enabled = connected && (controller?.hasNextMediaItem() == true || index >= 0 && index + 1 < displayQueue.size), onClick = {
                            if (controller?.hasNextMediaItem() == true) controller?.seekToNextMediaItem() else displayQueue.getOrNull(index + 1)?.let { play(it) }
                        }) { Text("下一首") }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = currentFavourite, onClick = {
                            scope.launch {
                                try { store.starSong(song, !currentFavourite); currentFavourite = !currentFavourite; libraryRevision++ }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (e: Exception) { playRequest.report(e.message ?: "收藏失败") }
                            }
                        }, label = { Text(if (currentFavourite) "已收藏" else "收藏") }, leadingIcon = { Icon(if (currentFavourite) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder, null, Modifier.size(18.dp)) })
                        FilterChip(selected = repeatOne, onClick = { controller?.repeatMode = if (repeatOne) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE }, label = { Text("单曲循环") })
                        TextButton(onClick = { playRequest.cancel(false); requestedSong = null; controller?.stop(); controller?.clearMediaItems(); currentSong = null; playerError = null }) { Text("停止") }
                    }
                }
            }
        } }
        item {
            ContentLoading(playRequest, "正在获取音频…")
            ContentError(playRequest) { (requestedSong ?: currentSong)?.let { play(it) } ?: run { controllerRetry++ } }
            playerError?.let { message ->
                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large) {
                    Column(Modifier.padding(16.dp)) { Text(message, style = MaterialTheme.typography.bodyMedium); TextButton(onClick = { currentSong?.let { play(it) } }) { Text("重新获取音频") } }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = tab == "local", onClick = { tab = "local" }, label = { Text("本机 · ${locals.size}") })
                FilterChip(selected = tab == "online", onClick = { tab = "online" }, label = { Text("在线搜索") })
                FilterChip(selected = tab == "favourites", onClick = { tab = "favourites" }, label = { Text("收藏 · ${favourites.size}") })
            }
        }
        if (tab == "online") {
            item {
                ContentSourceSelector(ContentKind.MUSIC, source) { selected -> request.cancel(false); source = selected; results = null; sourceStatuses = emptyList(); submitted = ""; page = 1 }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("歌名或歌手") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }))
                Button(onClick = { search() }, modifier = Modifier.padding(top = 8.dp), enabled = !request.loading) { Text("搜索音乐") }
                 if (query.isNotBlank()) TextButton(onClick = { query = ""; submitted = ""; results = null; sourceStatuses = emptyList() }, enabled = !request.loading) { Text("清除搜索") }
                ContentSearchStatuses(sourceStatuses, enabled = !request.loading) { retry -> source = retry; query = submitted.ifBlank { query }; search() }
            }
            item { ContentLoading(request, "正在搜索音乐…"); ContentError(request) { search() } }
            results?.let { response ->
                if (response.items.isEmpty() && !request.loading) item { ContentEmpty("没有找到匹配的音乐", "换一个关键词，或切换另一个原站来源。") }
                items(response.items, key = { it.key }) { song ->
                    ContentListCard(song.title, listOf(ContentProviders.sourceName(context, song.source), song.artist, contentTime(song.durationMs)).filter(String::isNotBlank).joinToString(" · "), song.album, song.cover) { play(song, response.items) }
                }
                if (response.hasNext) item { OutlinedButton(onClick = { search(false) }, enabled = !request.loading, modifier = Modifier.fillMaxWidth()) { Text("加载更多歌曲") } }
            }
            if (results == null && !request.loading && request.error == null) item { ContentEmpty("想听什么，搜一下", "在线歌曲每次播放时从原站获取音频；受限歌曲会明确显示原因。") }
        } else {
            item { ContentLoading(request, "正在读取音乐…"); ContentError(request) { refresh() } }
            val list = if (tab == "local") locals else favourites
            if (list.isEmpty()) item { ContentEmpty(if (tab == "local") "把音乐带进来" else "还没有收藏", if (tab == "local") "通过系统文件选择器选择音频，即可在这里播放。" else "播放喜欢的歌曲后点收藏，下次可以直接找到。") }
            items(list, key = { it.key }) { song -> ContentListCard(song.title, listOf(song.artist, contentTime(song.durationMs)).filter(String::isNotBlank).joinToString(" · "), song.album, song.cover) { play(song, list) } }
        }
    }
}
