package app.xingchen.toolbox.features

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/** A real provider document, never an inferred disk path. Directories also participate in conflicts. */
data class BatchRenameFolderEntry(
    val uri: String,
    val documentId: String,
    val name: String,
    val directory: Boolean,
    val supportsRename: Boolean
)

data class BatchRenameFolder(
    val treeUri: String,
    val name: String,
    val writeGranted: Boolean,
    val entries: List<BatchRenameFolderEntry>
) {
    val siblings: List<BatchRenameSibling> get() = entries.map { BatchRenameSibling(it.documentId, it.name) }
}

data class BatchRenamePrepared(
    val selectedUris: List<String>,
    val folderUri: String?,
    val folderName: String?,
    val options: BatchRenameOptions,
    val plan: BatchRenamePlan
)

/** SAF only. No MANAGE_EXTERNAL_STORAGE, file paths, overwrite fallback, or automatic retry. */
object BatchRenameEngine {
    const val MAX_URI_CHARS = 2048
    const val MAX_SELECTION_URI_CHARS = 64_000
    private val documentColumns = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_FLAGS
    )

    private data class Metadata(val id: String, val name: String, val mime: String, val flags: Int)
    private class ProviderCheck(message: String) : IllegalStateException(message)
    private fun checked(condition: Boolean, message: String) { if (!condition) throw ProviderCheck(message) }

    /** Persistence is best effort; current session grants may still be usable when this returns false. */
    fun retainPermission(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        true
    } catch (_: SecurityException) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) { /* Transient grants are enough for this page; reselect after grant loss. */ }
        false
    } catch (_: Exception) { false }

    fun validSelection(uris: List<Uri>): Boolean = uris.size <= BatchRenameLogic.MAX_FILES &&
        uris.all { it.scheme == "content" && it.toString().length <= MAX_URI_CHARS } &&
        uris.sumOf { it.toString().length } <= MAX_SELECTION_URI_CHARS

    suspend fun openFolder(context: Context, tree: Uri): BatchRenameFolder = withContext(Dispatchers.IO) {
        val work = currentCoroutineContext()
        readFolder(context, tree) { work.ensureActive() }
    }

    suspend fun prepare(
        context: Context,
        selected: List<Uri>,
        tree: Uri?,
        options: BatchRenameOptions
    ): BatchRenamePrepared = withContext(Dispatchers.IO) {
        checked(validSelection(selected), "每批最多 ${BatchRenameLogic.MAX_FILES} 项；选择地址过长时请减少文件数量")
        val work = currentCoroutineContext()
        var folderProblem: String? = null
        val folder = if (tree == null) null else try {
            readFolder(context, tree) { work.ensureActive() }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { folderProblem = readFailure(failure); null }
        val children = folder?.entries?.associateBy { it.documentId }
        val sources = selected.map { uri ->
            work.ensureActive()
            var id: String? = null
            try {
                checked(DocumentsContract.isDocumentUri(context, uri), "此来源只提供内容链接，不支持文档重命名；请从系统文件提供器重新选择")
                val documentId = DocumentsContract.getDocumentId(uri)
                id = documentId
                val belongs = folder != null && uri.authority == tree?.authority && children?.containsKey(documentId) == true
                val accessUri = if (belongs) DocumentsContract.buildDocumentUriUsingTree(requireNotNull(tree), documentId) else uri
                val metadata = readMetadata(context, accessUri)
                checked(metadata.id == documentId, "提供器返回的文档身份不一致，请重新选择")
                val reason = when {
                    metadata.mime == DocumentsContract.Document.MIME_TYPE_DIR -> "此工具仅重命名文件，不处理文件夹"
                    folder != null && !belongs -> "此文件不是已授权文件夹的直接子文件；请换成正确文件夹或移除此项"
                    else -> null
                }
                BatchRenameSource(uri.toString(), metadata.name, id,
                    metadata.flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0 && canWrite(context, accessUri), reason)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                BatchRenameSource(uri.toString(), "", id, false, readFailure(failure))
            }
        }
        val plan = BatchRenameLogic.plan(sources, options, folder?.siblings, folderProblem) { work.ensureActive() }
        BatchRenamePrepared(selected.map(Uri::toString), tree?.toString(), folder?.name, options, plan)
    }

    /**
     * The approval applies to this exact preview. Recheck before the batch and immediately before
     * each rename. SAF has no atomic 'rename only if absent' primitive: an external concurrent
     * writer is still a provider race. Never invent a rollback or replay an ambiguous mutation.
     *
     * A binder rename is non-cancellable. Its returned URI and outcome are published before honoring
     * cancellation, so cancelling stops subsequent files rather than losing an already changed file.
     */
    suspend fun execute(
        context: Context,
        approved: BatchRenamePrepared,
        onUpdate: suspend (BatchRenameRun) -> Unit
    ): BatchRenameRun {
        checked(approved.plan.canExecute && approved.folderUri != null, "请先生成没有冲突的完整预览")
        val work = currentCoroutineContext()
        var run = BatchRenameRun(approved.plan.rows.map { row ->
            BatchRenameOutcome(row.source.key, row.source.name, row.targetName,
                if (row.changed) BatchRenameOutcomeStatus.PENDING else BatchRenameOutcomeStatus.UNCHANGED)
        })
        suspend fun publish() = withContext(NonCancellable + Dispatchers.Main.immediate) { onUpdate(run) }
        fun stopPending(reason: String, cancelled: Boolean = false) {
            run = run.copy(finished = true, cancelled = cancelled, stoppedReason = reason,
                outcomes = run.outcomes.map { if (it.status == BatchRenameOutcomeStatus.PENDING)
                    it.copy(status = BatchRenameOutcomeStatus.NOT_ATTEMPTED, detail = reason) else it })
        }
        publish()
        try {
            val fresh = prepare(context, approved.selectedUris.map(Uri::parse), Uri.parse(approved.folderUri), approved.options)
            val matches = fresh.plan.rows.size == approved.plan.rows.size && fresh.plan.canExecute &&
                fresh.plan.rows.zip(approved.plan.rows).all { (now, before) ->
                    now.source.key == before.source.key && now.source.documentId == before.source.documentId &&
                        now.source.name == before.source.name && now.targetName == before.targetName
                }
            if (!matches) {
                stopPending("执行前核对发现文件、授权或冲突状态已变化；本轮没有重命名任何文件，请重新生成预览")
                publish()
                return run
            }
            for ((index, row) in approved.plan.rows.withIndex()) {
                work.ensureActive()
                if (!row.changed) continue
                withContext(NonCancellable) {
                    val outcome = withContext(Dispatchers.IO) {
                        renameOne(context, Uri.parse(approved.folderUri), row) { work[kotlinx.coroutines.Job]?.isActive == false }
                    }
                    run = run.copy(outcomes = run.outcomes.toMutableList().also { it[index] = outcome })
                    // Publish before returning to the cancelled caller dispatcher, which may discard
                    // a withContext result even though renameDocument already changed the file.
                    publish()
                }
                val outcome = run.outcomes[index]
                if (outcome.status == BatchRenameOutcomeStatus.UNKNOWN || outcome.status == BatchRenameOutcomeStatus.DIFFERENT_NAME) {
                    stopPending("提供器结果与预览不同或尚无法核实，已停止后续文件；请重新选择并核对")
                    publish()
                    return run
                }
                work.ensureActive()
            }
            run = run.copy(finished = true)
            publish()
            return run
        } catch (cancelled: CancellationException) {
            stopPending("已取消后续操作；已完成的重命名不会回滚，请核对逐项结果", cancelled = true)
            publish()
            throw cancelled
        } catch (failure: Exception) {
            stopPending("已停止后续操作：${readFailure(failure)}")
            publish()
            return run
        }
    }

    private fun renameOne(context: Context, tree: Uri, row: BatchRenameRow, cancelled: () -> Boolean): BatchRenameOutcome {
        val base = BatchRenameOutcome(row.source.key, row.source.name, row.targetName, BatchRenameOutcomeStatus.FAILED)
        var enteredRename = false
        var returnedUri: Uri? = null
        return try {
            val folder = readFolder(context, tree) { if (cancelled()) throw CancellationException("Stop before rename") }
            val id = row.source.documentId ?: throw ProviderCheck("文档身份不可用，请重新选择")
            val current = folder.entries.singleOrNull { it.documentId == id }
                ?: throw ProviderCheck("原文件已离开所选文件夹，请重新选择")
            checked(current.name == row.source.name, "原文件名已变化，请重新生成预览")
            checked(folder.writeGranted && current.supportsRename && !current.directory, "文件不可重命名或写入授权已失效，请重新选择")
            checked(BatchRenameLogic.nameProblem(row.targetName) == null, "预览中的新名称无效")
            checked(folder.entries.none { it.documentId != id && BatchRenameLogic.nameKey(it.name) == BatchRenameLogic.nameKey(row.targetName) },
                "执行前发现同名或大小写冲突；未覆盖任何文件")
            checked(BatchRenameLogic.nameKey(current.name) != BatchRenameLogic.nameKey(row.targetName), "仅大小写变化已拒绝，请更换名称")
            val source = DocumentsContract.buildDocumentUriUsingTree(tree, id)
            val metadata = readMetadata(context, source)
            checked(metadata.id == id && metadata.name == row.source.name, "文件在检查过程中变化，请重新生成预览")
            checked(canWrite(context, source) && metadata.flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0,
                "文件不支持重命名或写入权限已丢失，请重新选择")
            if (cancelled()) return base.copy(status = BatchRenameOutcomeStatus.NOT_ATTEMPTED, detail = "已取消，此项尚未执行")
            enteredRename = true
            returnedUri = DocumentsContract.renameDocument(context.contentResolver, source, row.targetName)
            val changed = returnedUri
            if (changed == null || changed.scheme != "content" || changed.authority != source.authority ||
                changed.toString().length > MAX_URI_CHARS || !DocumentsContract.isDocumentUri(context, changed)) {
                base.copy(status = BatchRenameOutcomeStatus.UNKNOWN,
                    detail = "提供器没有返回可核实的新文档地址；操作可能已经发生，请重新选择核对，勿直接重试")
            } else {
                val actual = readMetadata(context, changed)
                checked(actual.id == DocumentsContract.getDocumentId(changed), "提供器返回的文档身份不一致，请重新选择核对")
                val status = when (actual.name) {
                    row.targetName -> BatchRenameOutcomeStatus.RENAMED
                    row.source.name -> BatchRenameOutcomeStatus.FAILED
                    else -> BatchRenameOutcomeStatus.DIFFERENT_NAME
                }
                base.copy(status = status, actualName = actual.name, returnedUri = changed.toString(), detail = when (status) {
                    BatchRenameOutcomeStatus.RENAMED -> "已用提供器返回的新 URI 更新所选文件"
                    BatchRenameOutcomeStatus.FAILED -> "提供器仍返回原文件名，未确认发生名称变更；请调整规则或换用可写提供器"
                    else -> "提供器实际文件名与预览不同；已保留返回的新 URI，后续文件停止执行"
                })
            }
        } catch (cancelledError: CancellationException) {
            if (enteredRename) base.copy(status = BatchRenameOutcomeStatus.UNKNOWN,
                returnedUri = returnedUri?.takeIf { it.scheme == "content" && it.authority == tree.authority && it.toString().length <= MAX_URI_CHARS }?.toString(),
                detail = "重命名调用已经发出但被提供器中断，结果需重新选择核对；后续文件不会继续执行")
            else base.copy(status = BatchRenameOutcomeStatus.NOT_ATTEMPTED, detail = "已取消，此项尚未执行")
        } catch (failure: Exception) {
            if (!enteredRename) base.copy(detail = readFailure(failure))
            else base.copy(status = BatchRenameOutcomeStatus.UNKNOWN,
                returnedUri = returnedUri?.takeIf { it.scheme == "content" && it.authority == tree.authority && it.toString().length <= MAX_URI_CHARS }?.toString(),
                detail = "重命名调用已发出，但结果未能核实（${readFailure(failure)}）；请重新选择核对，勿直接重试")
        }
    }

    private fun canWrite(context: Context, uri: Uri): Boolean = context.checkUriPermission(uri, Process.myPid(), Process.myUid(),
        Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED

    private fun readMetadata(context: Context, uri: Uri): Metadata {
        checked(uri.scheme == "content", "请选择系统文档提供器中的文件")
        val cursor = context.contentResolver.query(uri, documentColumns, null, null, null)
            ?: throw ProviderCheck("提供器未返回文件信息，请重新选择")
        return cursor.use {
            checked(it.moveToFirst(), "文件已不存在或授权已失效，请重新选择")
            metadata(it)
        }
    }

    private fun metadata(cursor: android.database.Cursor): Metadata {
        fun required(column: String): String {
            val position = cursor.getColumnIndex(column)
            checked(position >= 0 && !cursor.isNull(position), "提供器未返回完整文档信息，无法安全重命名")
            return cursor.getString(position)
        }
        val id = required(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
        val name = required(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val mime = required(DocumentsContract.Document.COLUMN_MIME_TYPE)
        checked(id.isNotEmpty() && id.length <= MAX_URI_CHARS && name.isNotEmpty() && name.length <= 2048,
            "提供器返回的文档信息过长或不完整，无法安全重命名")
        val flagColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)
        val flags = if (flagColumn < 0 || cursor.isNull(flagColumn)) 0 else cursor.getInt(flagColumn)
        return Metadata(id, name, mime, flags)
    }

    private fun readFolder(context: Context, tree: Uri, checkCancelled: () -> Unit): BatchRenameFolder {
        checkCancelled()
        checked(tree.scheme == "content" && tree.toString().length <= MAX_URI_CHARS && DocumentsContract.isTreeUri(tree),
            "请选择文件所在的系统文件夹；仅选择单文件不能完整核对冲突")
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val info = readMetadata(context, root)
        checked(info.mime == DocumentsContract.Document.MIME_TYPE_DIR, "所选授权不是文件夹，请重新选择")
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
        val cursor = context.contentResolver.query(children, documentColumns, null, null, null)
            ?: throw ProviderCheck("提供器无法完整列出文件夹，未执行任何重命名")
        val entries = cursor.use {
            val found = ArrayList<BatchRenameFolderEntry>()
            val ids = HashSet<String>()
            while (it.moveToNext()) {
                checkCancelled()
                checked(found.size < BatchRenameLogic.MAX_SIBLINGS, "文件夹超过 ${BatchRenameLogic.MAX_SIBLINGS} 个直接条目，请选择较小文件夹")
                val child = metadata(it)
                checked(ids.add(child.id), "提供器返回了重复的文档身份，无法安全检查冲突")
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, child.id)
                checked(uri.toString().length <= MAX_URI_CHARS, "提供器文档地址过长，请换用其他文件夹")
                found += BatchRenameFolderEntry(uri.toString(), child.id, child.name,
                    child.mime == DocumentsContract.Document.MIME_TYPE_DIR,
                    child.flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0)
            }
            checked(!it.extras.getBoolean(DocumentsContract.EXTRA_LOADING, false), "文件夹仍在云端加载，无法确认完整冲突列表；待加载完成后重新核对")
            val total = it.extras.getInt(android.content.ContentResolver.EXTRA_TOTAL_COUNT, -1)
            checked(total < 0 || total <= found.size, "提供器只返回了部分文件，无法安全核对冲突")
            found
        }
        checkCancelled()
        return BatchRenameFolder(tree.toString(), info.name, canWrite(context, root), entries)
    }

    private fun readFailure(failure: Exception): String = when (failure) {
        is ProviderCheck -> failure.message ?: "提供器检查未通过，请重新选择"
        is SecurityException -> "读取或写入授权已失效，请重新选择文件和所在文件夹"
        is FileNotFoundException -> "文件或文件夹已不存在，请重新选择"
        is UnsupportedOperationException -> "此提供器不支持所需的文档操作，请换用系统文件提供器"
        else -> "提供器操作失败（${failure.javaClass.simpleName}），请重新选择并核对文件"
    }
}
