package app.xingchen.toolbox.ui

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.xingchen.toolbox.features.ContentCodec
import app.xingchen.toolbox.features.ContentHttp

private fun Context.contentActivity(): ComponentActivity? {
    var candidate: Context = this
    while (candidate is ContextWrapper) {
        if (candidate is ComponentActivity) return candidate
        val next = candidate.baseContext
        if (next === candidate) break
        candidate = next
    }
    return candidate as? ComponentActivity
}

/** Shared embedded HLS/DASH/file player. Its caller owns only the URL, never the player lifetime. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun StreamPlayer(url: String, title: String, headers: Map<String, String> = emptyMap(), modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val application = context.applicationContext
    val lifecycle = context.contentActivity()?.lifecycle
    val preferences = remember(application) { application.getSharedPreferences("content-player-progress", Context.MODE_PRIVATE) }
    val progressKey = remember(url) { ContentCodec.digest(url) }
    var error by remember(url) { mutableStateOf<String?>(null) }
    var buffering by remember(url) { mutableStateOf(true) }
    var fullScreen by rememberSaveable(url) { mutableStateOf(false) }
    val player = remember(url, headers) {
        val http = DefaultHttpDataSource.Factory().setUserAgent(ContentHttp.USER_AGENT).setDefaultRequestProperties(headers)
            .setConnectTimeoutMs(12000).setReadTimeoutMs(20000).setAllowCrossProtocolRedirects(true)
        ExoPlayer.Builder(application).setMediaSourceFactory(DefaultMediaSourceFactory(
            app.xingchen.toolbox.features.accountMediaDataSource(application, DefaultDataSource.Factory(application, http))))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true).build()
    }
    DisposableEffect(player, lifecycle) {
        var resumeWhenStarted = false
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) { buffering = playbackState == Player.STATE_BUFFERING }
            override fun onPlayerError(failure: PlaybackException) {
                buffering = false
                error = "播放失败（${failure.errorCodeName}）。可以重试，或切换其他来源与线路。"
            }
        }
        player.addListener(listener)
        try {
            ContentCodec.webUrl(url)
            player.setMediaItem(MediaItem.Builder().setUri(url).setMediaMetadata(MediaMetadata.Builder().setTitle(title).build()).build())
            val position = preferences.getLong(progressKey, 0L).coerceAtLeast(0L)
            if (position > 0) player.seekTo(position)
            player.prepare(); player.playWhenReady = true
        } catch (failure: Exception) { buffering = false; error = failure.message ?: "播放地址无效" }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { resumeWhenStarted = player.playWhenReady; player.pause() }
            if (event == Lifecycle.Event.ON_START && resumeWhenStarted) { player.play(); resumeWhenStarted = false }
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            val saved = if (player.playbackState == Player.STATE_ENDED) 0L else player.currentPosition.coerceAtLeast(0L)
            preferences.edit().putLong(progressKey, saved).apply()
            player.removeListener(listener); player.release()
        }
    }
    val video: @Composable (Modifier) -> Unit = { videoModifier ->
        Box(videoModifier.background(Color.Black)) {
            AndroidView(
                factory = { viewContext -> PlayerView(viewContext).apply {
                    this.player = player; useController = true; keepScreenOn = true
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                } },
                modifier = Modifier.fillMaxSize(),
                onRelease = { it.player = null; it.keepScreenOn = false },
                update = { it.player = player }
            )
            if (buffering) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!fullScreen) video(Modifier.fillMaxWidth().aspectRatio(16f / 9f).heightIn(min = 180.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = { fullScreen = true }) { Text("全屏") }
        }
        error?.let { message ->
            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(14.dp)) {
                    Text(message, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { error = null; buffering = true; player.prepare(); player.play() }) { Text("重新播放") }
                }
            }
        }
    }
    if (fullScreen) Dialog(onDismissRequest = { fullScreen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = { fullScreen = false }) { Text("收起", color = Color.White) }
            }
            video(Modifier.fillMaxWidth().weight(1f))
        }
    }
}
