package app.xingchen.toolbox.features

import android.content.Context
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.runBlocking
import java.io.IOException

/** Media3 invokes open on its loader thread, including HLS segments and audio streams. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun accountMediaDataSource(context: Context, upstream: DataSource.Factory): DataSource.Factory = DataSource.Factory {
    val delegate = upstream.createDataSource()
    object : DataSource by delegate {
        override fun open(dataSpec: DataSpec): Long {
            if (dataSpec.uri.scheme?.lowercase() in setOf("http", "https")) {
                try { runBlocking { XingchenBackend.requireOnlineAllowed(context.applicationContext) } }
                catch (e: Exception) { throw IOException(e.message ?: "联网权限检查失败", e) }
            }
            return delegate.open(dataSpec)
        }
    }
}
