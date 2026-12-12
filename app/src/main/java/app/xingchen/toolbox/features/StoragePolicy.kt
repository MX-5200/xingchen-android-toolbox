package app.xingchen.toolbox.features

import java.io.File
import java.nio.file.Files

/** Cache-only policy: never traverses links, databases, imports, downloads or runtime packages. */
internal object StoragePolicy {
    const val HOUR = 60L * 60 * 1000
    const val DAY = 24 * HOUR
    data class Entry(val relative: String, val bytes: Long, val modified: Long)
    enum class Group(val title: String, val description: String) {
        READING("在线阅读缓存", "可重新下载的章节；保留导入的 TXT 和书架进度"),
        OUTPUTS("临时导出结果", "仅清理生成超过 1 小时的结果，请先另存需要保留的文件"),
        TASKS("遗留任务文件", "仅清理 24 小时未更新的任务；保留近期任务")
    }
    private val taskRoots = setOf("xingchen-pdf-tasks", "xingchen-local-media-tasks", "xingchen-archives",
        "xingchen-batch-image", "xingchen-pdf-text-tasks")
    fun group(relative: String): Group? = when (relative.substringBefore('/')) {
        "content-text" -> Group.READING
        "xingchen-media", "xingchen-ocr" -> Group.OUTPUTS
        in taskRoots -> Group.TASKS
        else -> null
    }
    fun candidates(entries: List<Entry>, group: Group, now: Long): List<Entry> = entries.filter {
        group(it.relative) == group && it.modified > 0 && it.modified <= now &&
            now - it.modified >= when (group) { Group.READING -> 0; Group.OUTPUTS -> HOUR; Group.TASKS -> DAY }
    }
    /** A canonical path alone would follow symlinks. Check the lexical path before returning it. */
    fun checkedFile(root: File, relative: String): File? = runCatching {
        require(relative.isNotBlank() && !File(relative).isAbsolute && '\\' !in relative)
        val base = root.canonicalFile.toPath()
        val target = base.resolve(relative).normalize()
        require(target.startsWith(base) && target != base)
        var cursor = base
        for (part in base.relativize(target)) {
            cursor = cursor.resolve(part)
            require(!Files.isSymbolicLink(cursor))
        }
        target.toFile().canonicalFile.also { require(it.toPath().startsWith(base)) }
    }.getOrNull()
    fun scan(root: File): List<Entry> {
        if (!root.isDirectory) return emptyList()
        val result = ArrayList<Entry>()
        val base = root.canonicalFile
        fun visit(directory: File, depth: Int) {
            if (depth > 12 || result.size >= 20000) return
            directory.listFiles().orEmpty().forEach { file ->
                if (Files.isSymbolicLink(file.toPath())) return@forEach
                val relative = file.relativeTo(base).invariantSeparatorsPath
                if (checkedFile(base, relative) == null) return@forEach
                if (file.isDirectory) visit(file, depth + 1)
                else if (file.isFile) result += Entry(relative, file.length(), file.lastModified())
            }
        }
        visit(base, 0)
        return result
    }
}
