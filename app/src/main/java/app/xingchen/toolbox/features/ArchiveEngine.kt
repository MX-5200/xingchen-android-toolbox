package app.xingchen.toolbox.features

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A bounded, read-only copy makes cloud/nonseekable document-provider ZIPs usable too. */
data class ArchiveSession(val file: File, val displayName: String, val catalog: ArchiveCatalog)
data class ArchiveSourceDocument(val uri: Uri, val name: String, val bytes: Long?)
data class ArchivePreparedExtraction(
    val root: File,
    val source: File,
    val requestedIndices: Set<Int>,
    val items: List<ArchiveExtractedMember>
) {
    val fileCount: Int get() = items.count { !it.directory }
    val bytes: Long get() = items.sumOf { it.bytes }
}
data class ArchiveDirectoryResult(val name: String, val uri: Uri, val fileCount: Int, val bytes: Long)

/**
 * No original document is written. ZIP results use the existing xingchen-media FileProvider
 * cache; extraction is CRC-checked in app cache before the separate, explicit SAF export.
 * Export creates a fresh subdirectory, never merges into or overwrites an existing directory.
 */
object ArchiveEngine {
    private val mutex = Mutex()
    private val sourcePattern = Regex("source-[a-f0-9-]{36}\\.zip")
    private val extractionPattern = Regex("extract-[a-f0-9-]{36}")

    suspend fun open(context: Context, uri: Uri, encoding: ArchiveNameEncoding = ArchiveNameEncoding.UTF8,
        onProgress: (UtilityProgress) -> Unit = {}): ArchiveSession {
        var made: File? = null
        return try {
            withContext(Dispatchers.IO) {
                mutex.withLock {
                    require(uri.scheme == "content") { "请从系统文件选择器打开 ZIP" }
                    val coroutine = currentCoroutineContext()
                    val info = documentInfo(context, uri)
                    val declaredBytes = info.second
                    require(declaredBytes == null || declaredBytes in 0..ArchiveLogic.MAX_ARCHIVE_BYTES) { "压缩包最多 256 MiB" }
                    val target = newSource(context); made = target
                    context.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { output ->
                        ArchiveLogic.copy(input, output, ArchiveLogic.MAX_ARCHIVE_BYTES, checkCancelled = { coroutine.ensureActive() },
                            onBytes = { onProgress(UtilityProgress(it, info.second)) })
                    } } ?: error("无法读取所选 ZIP，请重新选择或先将云盘文件下载到本机")
                    val catalog = ArchiveLogic.inspect(target, encoding) { coroutine.ensureActive() }
                    ArchiveSession(target, info.first, catalog)
                }
            }
        } catch (failure: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { runCatching { made?.let { removeOwnedSource(context, it) } } }
            throw failure
        }
    }

    suspend fun documents(context: Context, uris: List<Uri>): List<ArchiveSourceDocument> = withContext(Dispatchers.IO) {
        require(uris.size in 1..ArchiveLogic.MAX_COMPRESS_FILES && uris.distinct().size == uris.size) { "请选择 1–500 个不同文件" }
        val found = uris.map { uri ->
            ensureActive()
            require(uri.scheme == "content") { "请从系统文件选择器选择文件" }
            require(context.contentResolver.getType(uri) != DocumentsContract.Document.MIME_TYPE_DIR) { "当前压缩支持多选文件，请勿选择文件夹" }
            val info = documentInfo(context, uri)
            val declaredBytes = info.second
            require(declaredBytes == null || declaredBytes in 0..ArchiveLogic.MAX_ENTRY_BYTES) { "单个输入文件最多 128 MiB" }
            ArchiveSourceDocument(uri, info.first, info.second)
        }
        val names = ArchiveLogic.uniqueFileNames(found.map { it.name })
        found.mapIndexed { index, item -> item.copy(name = names[index]) }
    }

    suspend fun compress(context: Context, documents: List<ArchiveSourceDocument>, name: String,
        onProgress: (UtilityProgress) -> Unit = {}): MediaOutput = output(context, name) { target ->
        require(documents.isNotEmpty() && documents.all { it.uri.scheme == "content" }) { "请先选择需要压缩的文件" }
        val coroutine = currentCoroutineContext()
        val total = if (documents.all { it.bytes != null }) documents.sumOf { it.bytes ?: 0L } else null
        require(total == null || total <= ArchiveLogic.MAX_TOTAL_BYTES) { "输入文件合计最多 512 MiB，请分批压缩" }
        val inputs = documents.map { document -> ArchiveInput(document.name, document.bytes) {
            context.contentResolver.openInputStream(document.uri) ?: error("无法读取 ${document.name}，请重新选择文件")
        } }
        target.outputStream().use { stream ->
            ArchiveLogic.compress(inputs, stream, { coroutine.ensureActive() }) { onProgress(UtilityProgress(it, total)) }
        }
    }

    suspend fun selectedZip(context: Context, session: ArchiveSession, selected: Set<Int>, name: String,
        onProgress: (UtilityProgress) -> Unit = {}): MediaOutput = output(context, name) { target ->
        val catalog = validateSession(context, session)
        val chosen = ArchiveLogic.selection(catalog, selected)
        val coroutine = currentCoroutineContext()
        target.outputStream().use { stream ->
            ArchiveLogic.repack(session.file, catalog, selected, stream, { coroutine.ensureActive() }) {
                onProgress(UtilityProgress(it, chosen.bytes))
            }
        }
    }

    private suspend fun output(context: Context, requestedName: String, write: suspend (File) -> ArchiveSummary): MediaOutput {
        var made: File? = null
        return try {
            withContext(Dispatchers.IO) {
                mutex.withLock {
                    val name = ArchiveLogic.zipName(requestedName)
                    val target = File(mediaRoot(context), "${UUID.randomUUID()}-archive.zip")
                    require(target.createNewFile()) { "无法创建 ZIP 缓存，请检查剩余空间" }; made = target
                    val summary = write(target)
                    val coroutine = currentCoroutineContext()
                    val verified = ArchiveLogic.inspect(target) { coroutine.ensureActive() }
                    require(verified.fileCount == summary.files && verified.expandedBytes == summary.bytes) { "输出 ZIP 目录与实际处理数据不一致，请重新生成" }
                    MediaOutput(target, "application/zip", name, note = "${summary.files} 个文件、${summary.directories} 个显式目录；实际原始数据 ${summary.bytes} 字节。输入未修改；条目名以 UTF-8 保存。")
                }
            }
        } catch (failure: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { made?.let { file ->
                    if (file.parentFile?.canonicalFile == mediaRoot(context) && !Files.isSymbolicLink(file.toPath())) file.delete()
                } }
            }
            throw failure
        }
    }

    suspend fun prepareExtraction(context: Context, session: ArchiveSession, selected: Set<Int>,
        onProgress: (UtilityProgress) -> Unit = {}): ArchivePreparedExtraction {
        var made: File? = null
        return try {
            withContext(Dispatchers.IO) {
                mutex.withLock {
                    val catalog = validateSession(context, session)
                    val chosen = ArchiveLogic.selection(catalog, selected)
                    val root = File(archiveRoot(context), "extract-${UUID.randomUUID()}")
                    require(root.mkdir()) { "无法创建解压暂存目录，请检查剩余空间" }; made = root
                    val coroutine = currentCoroutineContext()
                    val items = ArchiveLogic.extract(session.file, catalog, selected, root, { coroutine.ensureActive() }) {
                        onProgress(UtilityProgress(it, chosen.bytes))
                    }
                    ArchivePreparedExtraction(root, session.file, selected.toSet(), items)
                }
            }
        } catch (failure: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { runCatching { made?.let { removeOwnedExtraction(context, it) } } }
            throw failure
        }
    }

    /** Call only after a user clicked the page's directory-export action and chose a SAF tree. */
    suspend fun exportToDirectory(context: Context, prepared: ArchivePreparedExtraction, tree: Uri,
        onProgress: (UtilityProgress) -> Unit = {}): ArchiveDirectoryResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(tree.scheme == "content" && DocumentsContract.isTreeUri(tree)) { "请选择系统文件提供器中的文件夹" }
            validatePrepared(context, prepared)
            val coroutine = currentCoroutineContext()
            val resolver = context.contentResolver
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            require(documentMime(context, parent) == DocumentsContract.Document.MIME_TYPE_DIR) { "所选位置不是可写文件夹" }
            val existing = children(context, parent)
            val knownIds = existing.mapTo(HashSet()) { it.id }.apply { add(DocumentsContract.getDocumentId(parent)) }
            val createdIds = HashSet<String>()
            fun verifyVacant(directory: Uri, label: String) {
                coroutine.ensureActive()
                val actual = children(context, directory)
                require(actual.none { it.name.equals(label, ignoreCase = true) }) { "所选目录中出现同名内容，已停止以避免覆盖" }
                actual.forEach { knownIds += it.id }
            }
            val name = "星辰解压-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())}-${UUID.randomUUID().toString().take(8)}"
            require(existing.none { it.name.equals(name, ignoreCase = true) }) { "目标子目录已存在，请重新选择；已有内容未覆盖" }
            var createdRoot: Uri? = null
            val createdDirectories = ArrayList<Uri>()
            var providerReturnedRoot = false
            try {
                verifyVacant(parent, name)
                val root = DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
                    ?: error("所选文件提供器无法创建子目录")
                providerReturnedRoot = true
                val rootId = DocumentsContract.getDocumentId(root)
                require(rootId !in knownIds && root != parent) { "文件提供器返回已有目录，已停止以保护原文件" }
                require(documentInfo(context, root).first == name && documentMime(context, root) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    "文件提供器改变了目标目录名称，已停止写入"
                }
                require(children(context, root).isEmpty()) { "新建目录不是空目录，已停止写入" }
                createdRoot = root // Cleanup can only remove a directory verified new and empty before our writes.
                knownIds += rootId; createdIds += rootId; createdDirectories += root
                val directories = hashMapOf("" to root)
                val names = hashMapOf("" to HashSet<String>())
                fun directory(path: String): Uri {
                    directories[path]?.let { return it }
                    val parentPath = path.substringBeforeLast('/', "")
                    val parentUri = directory(parentPath)
                    val label = path.substringAfterLast('/')
                    val used = names.getValue(parentPath)
                    require(used.add(label.lowercase(Locale.ROOT))) { "解压目录名称冲突，已有内容未覆盖" }
                    verifyVacant(parentUri, label)
                    val made = DocumentsContract.createDocument(resolver, parentUri, DocumentsContract.Document.MIME_TYPE_DIR, label)
                        ?: error("文件提供器无法创建解压目录")
                    val actualName = documentInfo(context, made).first
                    val madeId = DocumentsContract.getDocumentId(made)
                    require(knownIds.add(madeId)) { "文件提供器返回重复目录，已停止写入" }
                    require(actualName == label && documentMime(context, made) == DocumentsContract.Document.MIME_TYPE_DIR &&
                        children(context, made).isEmpty()) { "文件提供器改变了目录名称或返回已有内容" }
                    createdIds += madeId; createdDirectories += made
                    directories[path] = made; names[path] = HashSet()
                    return made
                }
                var written = 0L
                prepared.items.forEach { member ->
                    coroutine.ensureActive()
                    if (member.directory) directory(member.path)
                    else {
                        val parentPath = member.path.substringBeforeLast('/', "")
                        val targetDirectory = directory(parentPath)
                        val label = member.path.substringAfterLast('/')
                        require(names.getValue(parentPath).add(label.lowercase(Locale.ROOT))) { "解压文件名冲突，已有内容未覆盖" }
                        verifyVacant(targetDirectory, label)
                        // MIME octet-stream avoids provider-specific extension rewriting.
                        val destination = DocumentsContract.createDocument(resolver, targetDirectory, "application/octet-stream", label)
                            ?: error("文件提供器无法创建解压文件")
                        val destinationId = DocumentsContract.getDocumentId(destination)
                        require(knownIds.add(destinationId)) { "文件提供器返回已有文件，已停止以避免覆盖" }
                        require(documentInfo(context, destination).first == label) { "文件提供器改变了文件名，已停止写入" }
                        createdIds += destinationId
                        val before = written
                        resolver.openOutputStream(destination, "w")?.use { output -> member.file.inputStream().use { input ->
                            written += ArchiveLogic.copy(input, output, member.bytes, member.bytes, member.crc, { coroutine.ensureActive() }) {
                                onProgress(UtilityProgress(before + it, prepared.bytes))
                            }
                        } } ?: error("无法写入所选文件夹")
                    }
                }
                coroutine.ensureActive()
                ArchiveDirectoryResult(name, root, prepared.fileCount, written)
            } catch (failure: Throwable) {
                val removed = withContext(NonCancellable + Dispatchers.IO) {
                    val ownedRoot = createdRoot
                    if (ownedRoot == null) !providerReturnedRoot
                    else runCatching {
                        // Do not recursively delete if another actor added anything to our new directory.
                        val onlyOurContents = createdDirectories.all { directory -> children(context, directory).all { it.id in createdIds } }
                        onlyOurContents && DocumentsContract.deleteDocument(resolver, ownedRoot)
                    }.getOrDefault(false)
                }
                if (failure is CancellationException) throw failure
                if (failure is Error) throw failure
                throw IllegalArgumentException("导出未完成：${failure.message ?: "文件提供器写入失败"}。" +
                    if (removed) "本次新建子目录已回收，原文件未改动。" else "可能留下不完整子目录「$name」，请到所选位置核对；已有文件未覆盖。", failure)
            }
        }
    }

    suspend fun release(context: Context, session: ArchiveSession? = null, prepared: ArchivePreparedExtraction? = null) = withContext(Dispatchers.IO) {
        mutex.withLock {
            prepared?.let { removeOwnedExtraction(context, it.root) }
            session?.let { removeOwnedSource(context, it.file) }
        }
    }

    private suspend fun validateSession(context: Context, session: ArchiveSession): ArchiveCatalog {
        require(session.file.parentFile?.canonicalFile == archiveRoot(context) && sourcePattern.matches(session.file.name) &&
            !Files.isSymbolicLink(session.file.toPath())) { "ZIP 缓存已失效，请重新打开" }
        val coroutine = currentCoroutineContext()
        val current = ArchiveLogic.inspect(session.file, session.catalog.encoding) { coroutine.ensureActive() }
        require(current == session.catalog) { "ZIP 缓存已变化，请重新打开后选择条目" }
        return current
    }

    private fun validatePrepared(context: Context, prepared: ArchivePreparedExtraction) {
        require(prepared.root.parentFile?.canonicalFile == archiveRoot(context) && extractionPattern.matches(prepared.root.name) &&
            prepared.root.isDirectory && !Files.isSymbolicLink(prepared.root.toPath())) { "解压缓存已失效，请重新准备解压" }
        require(prepared.items.size in 1..ArchiveLogic.MAX_ENTRIES && prepared.bytes <= ArchiveLogic.MAX_TOTAL_BYTES) { "解压缓存条目或大小无效" }
        val root = prepared.root.canonicalFile
        prepared.items.forEach { item ->
            val checked = ArchiveLogic.checkedPath(item.path + if (item.directory) "/" else "", item.directory)
            require(item.file.canonicalFile == File(root, checked).absoluteFile && !Files.isSymbolicLink(item.file.toPath()) &&
                item.file.canonicalPath.startsWith(root.path + File.separator)) { "解压缓存路径无效" }
            require(if (item.directory) item.file.isDirectory else item.file.isFile && item.file.length() == item.bytes) { "解压缓存被清理或已变化，请重新准备解压" }
        }
    }

    private fun archiveRoot(context: Context): File = cacheRoot(context, "xingchen-archives")
    private fun mediaRoot(context: Context): File = cacheRoot(context, "xingchen-media")
    private fun cacheRoot(context: Context, name: String): File {
        val root = File(context.cacheDir, name)
        require(!Files.isSymbolicLink(root.toPath()) && (root.isDirectory || root.mkdir())) { "无法建立应用缓存目录" }
        return root.canonicalFile
    }
    private fun newSource(context: Context): File = File(archiveRoot(context), "source-${UUID.randomUUID()}.zip").also {
        require(it.createNewFile()) { "无法创建 ZIP 读取缓存" }
    }
    private fun removeOwnedSource(context: Context, file: File) {
        if (file.parentFile?.canonicalFile == archiveRoot(context) && sourcePattern.matches(file.name)) Files.deleteIfExists(file.toPath())
    }
    private fun removeOwnedExtraction(context: Context, directory: File) {
        if (directory.parentFile?.canonicalFile != archiveRoot(context) || !extractionPattern.matches(directory.name)) return
        if (!Files.exists(directory.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        // walkFileTree does not follow links; a replaced symlink can never redirect cleanup.
        Files.walkFileTree(directory.toPath(), object : SimpleFileVisitor<java.nio.file.Path>() {
            override fun visitFile(file: java.nio.file.Path, attributes: BasicFileAttributes): FileVisitResult {
                Files.delete(file); return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: java.nio.file.Path, failure: java.io.IOException?): FileVisitResult {
                if (failure != null) throw failure
                Files.delete(dir); return FileVisitResult.CONTINUE
            }
        })
    }
    private fun documentInfo(context: Context, uri: Uri): Pair<String, Long?> {
        return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            require(cursor.moveToFirst()) { "无法读取所选文件信息" }
            val name = cursor.getString(0) ?: "所选文件"
            val bytes = if (cursor.isNull(1)) null else cursor.getLong(1).takeIf { it >= 0 }
            name to bytes
        } ?: error("文件提供器无法提供文件信息")
    }
    private fun documentMime(context: Context, uri: Uri): String? = context.contentResolver.getType(uri)
    private data class Child(val id: String, val name: String)
    private fun children(context: Context, parent: Uri): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(parent, DocumentsContract.getDocumentId(parent))
        return context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
            val found = ArrayList<Child>()
            while (cursor.moveToNext()) {
                require(found.size < 10_000) { "目标目录条目过多，请改选较空的文件夹" }
                found += Child(cursor.getString(0), cursor.getString(1))
            }
            found
        } ?: error("无法核对目标目录，未写入任何文件")
    }
}
