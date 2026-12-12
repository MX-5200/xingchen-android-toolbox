package app.xingchen.toolbox.features

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class StorageSnapshot(
    val apkBytes: Long, val nativeBytes: Long, val runtimeBytes: Long,
    val importedBytes: Long, val downloadBytes: Long, val cacheBytes: Long,
    val groups: List<StorageGroupInfo>
)
internal data class StorageGroupInfo(val group: StoragePolicy.Group, val total: Long, val reclaimable: Long, val files: Int)

internal object AppStorageManager {
    suspend fun inspect(context: Context): StorageSnapshot = withContext(Dispatchers.IO) {
        val entries = StoragePolicy.scan(context.cacheDir)
        val now = System.currentTimeMillis()
        fun size(directory: File) = StoragePolicy.scan(directory).sumOf { it.bytes }
        val info = context.applicationInfo
        StorageSnapshot(
            (listOfNotNull(info.sourceDir) + info.splitSourceDirs.orEmpty()).sumOf { File(it).length() },
            size(File(info.nativeLibraryDir)),
            size(File(context.noBackupFilesDir, "youtubedl-android")),
            size(File(context.filesDir, "content-books")),
            size(File(context.filesDir, "xingchen-downloads")),
            entries.sumOf { it.bytes },
            StoragePolicy.Group.entries.map { group ->
                val eligible = StoragePolicy.candidates(entries, group, now)
                StorageGroupInfo(group, entries.filter { StoragePolicy.group(it.relative) == group }.sumOf { it.bytes },
                    eligible.sumOf { it.bytes }, eligible.size)
            }
        )
    }
    /** Recheck each path and age immediately before unlinking; only the fixed cache allowlist is writable. */
    suspend fun clear(context: Context, group: StoragePolicy.Group): Long = withContext(Dispatchers.IO) {
        val root = context.cacheDir.canonicalFile
        val now = System.currentTimeMillis()
        val selected = StoragePolicy.candidates(StoragePolicy.scan(root), group, now)
        var removed = 0L
        selected.forEach { entry ->
            currentCoroutineContext().ensureActive()
            val file = StoragePolicy.checkedFile(root, entry.relative) ?: return@forEach
            if (!file.isFile || file.lastModified() != entry.modified || file.length() != entry.bytes) return@forEach
            if (StoragePolicy.candidates(listOf(entry), group, System.currentTimeMillis()).isEmpty()) return@forEach
            if (file.delete()) removed += entry.bytes
        }
        removed
    }
    /** Lite builds cannot start this runtime. Removing whole directories also permits clean reinitialization after a standard-build upgrade. */
    suspend fun removeUnusedRuntime(context: Context): Long = withContext(Dispatchers.IO) {
        require(!app.xingchen.toolbox.BuildConfig.BUNDLED_MEDIA_ENGINE) { "标准版运行组件使用中，不能在此移除" }
        val parent = context.noBackupFilesDir.canonicalFile
        val root = StoragePolicy.checkedFile(parent, "youtubedl-android") ?: error("运行组件路径无效")
        require(root.parentFile == parent)
        val bytes = StoragePolicy.scan(root).sumOf { it.bytes }
        fun remove(file: File, depth: Int) {
            require(depth <= 20 && !java.nio.file.Files.isSymbolicLink(file.toPath())) { "组件路径异常，未继续清理" }
            val resolved = file.canonicalFile
            require(resolved == root || resolved.path.startsWith(root.path + File.separator)) { "组件路径不在应用目录内" }
            if (resolved.isDirectory) resolved.listFiles().orEmpty().forEach { remove(it, depth + 1) }
            if (resolved.exists()) check(resolved.delete()) { "组件文件暂时无法移除，请退出其他任务后重试" }
        }
        if (root.exists()) remove(root, 0)
        bytes
    }
    /** Cold-start maintenance ignores recent work and never touches imported or downloaded files. */
    suspend fun trimOldTasks(context: Context) = withContext(Dispatchers.IO) {
        clear(context, StoragePolicy.Group.TASKS)
        val root = context.cacheDir.canonicalFile
        val old = StoragePolicy.scan(root).filter {
            StoragePolicy.group(it.relative) == StoragePolicy.Group.OUTPUTS &&
                it.modified > 0 && System.currentTimeMillis() - it.modified > 7 * StoragePolicy.DAY
        }.sortedBy { it.modified }
        var bytes = StoragePolicy.scan(root).filter { StoragePolicy.group(it.relative) == StoragePolicy.Group.OUTPUTS }.sumOf { it.bytes }
        old.forEach { entry ->
            currentCoroutineContext().ensureActive()
            if (bytes <= 128L * 1024 * 1024) return@forEach
            val file = StoragePolicy.checkedFile(root, entry.relative) ?: return@forEach
            if (file.isFile && file.length() == entry.bytes && file.lastModified() == entry.modified && file.delete()) bytes -= entry.bytes
        }
    }
}
