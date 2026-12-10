package app.xingchen.toolbox.features

import java.text.Normalizer
import java.util.Locale

/** Only names and provider document identities enter the planner; it never guesses filesystem paths. */
data class BatchRenameSource(
    val key: String,
    val name: String,
    val documentId: String? = null,
    val canRename: Boolean = true,
    val blockedReason: String? = null
)

data class BatchRenameSibling(val documentId: String, val name: String)

enum class BatchRenameNumbering(val label: String) {
    NONE("不编号"), APPEND("追加编号"), REPLACE("仅用编号")
}

data class BatchRenameOptions(
    val prefix: String = "",
    val suffix: String = "",
    val find: String = "",
    val replacement: String = "",
    val numbering: BatchRenameNumbering = BatchRenameNumbering.NONE,
    val numberStart: Long = 1,
    val numberWidth: Int = 3,
    val numberSeparator: String = "_"
)

enum class BatchRenameIssueKind {
    INVALID_NAME, DUPLICATE_TARGET, CASE_CONFLICT, EXISTING_TARGET,
    SOURCE_CHANGED, UNAVAILABLE, CANNOT_RENAME, FOLDER_UNCHECKED, DUPLICATE_DOCUMENT
}

data class BatchRenameIssue(val kind: BatchRenameIssueKind, val message: String)

data class BatchRenameRow(
    val source: BatchRenameSource,
    val targetName: String,
    val issues: List<BatchRenameIssue> = emptyList()
) {
    val changed: Boolean get() = source.name != targetName
    val ready: Boolean get() = changed && issues.isEmpty()
}

data class BatchRenamePlan(val rows: List<BatchRenameRow>, val errors: List<String> = emptyList()) {
    val changedCount: Int get() = rows.count { it.changed }
    val readyCount: Int get() = rows.count { it.ready }
    val unchangedCount: Int get() = rows.count { !it.changed }
    val blockedCount: Int get() = rows.count { it.changed && it.issues.isNotEmpty() }
    // A batch is never silently reduced to its valid subset. Unchanged rows are always skipped.
    val canExecute: Boolean get() = errors.isEmpty() && readyCount > 0 && blockedCount == 0
}

enum class BatchRenameOutcomeStatus(val label: String) {
    PENDING("待执行"), UNCHANGED("名称不变，已跳过"), RENAMED("已重命名"),
    DIFFERENT_NAME("提供器使用了其他名称"), FAILED("未重命名"),
    UNKNOWN("结果需核对"), NOT_ATTEMPTED("未执行")
}

data class BatchRenameOutcome(
    val sourceKey: String,
    val originalName: String,
    val requestedName: String,
    val status: BatchRenameOutcomeStatus,
    val actualName: String? = null,
    val returnedUri: String? = null,
    val detail: String = ""
)

data class BatchRenameRun(
    val outcomes: List<BatchRenameOutcome>,
    val finished: Boolean = false,
    val cancelled: Boolean = false,
    val stoppedReason: String = ""
) {
    val renamedCount: Int get() = outcomes.count {
        it.status == BatchRenameOutcomeStatus.RENAMED || it.status == BatchRenameOutcomeStatus.DIFFERENT_NAME
    }
    val failedCount: Int get() = outcomes.count { it.status == BatchRenameOutcomeStatus.FAILED }
    val uncertainCount: Int get() = outcomes.count { it.status == BatchRenameOutcomeStatus.UNKNOWN }
}

/** Pure, bounded preview rules shared by the SAF engine and local JVM tests. */
object BatchRenameLogic {
    const val MAX_FILES = 100
    const val MAX_SIBLINGS = 20_000
    const val MAX_PARAMETER_CHARS = 128
    const val MAX_NAME_BYTES = 255
    const val MAX_SEQUENCE = 999_999_999_999L

    /** Treat the last dot as the extension boundary. Dotfiles and a trailing dot have no extension. */
    fun splitExtension(name: String): Pair<String, String> {
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && dot < name.lastIndex) name.substring(0, dot) to name.substring(dot)
        else name to ""
    }

    /** Conservative collision key: Unicode NFC and locale-independent case folding. */
    fun nameKey(name: String): String = Normalizer.normalize(
        Normalizer.normalize(name, Normalizer.Form.NFC).uppercase(Locale.ROOT).lowercase(Locale.ROOT),
        Normalizer.Form.NFC
    )

    fun nameProblem(name: String): String? {
        if (name.isBlank() || name == "." || name == "..") return "文件名不能为空或仅为点号"
        if (name.last() == '.' || name.last() == ' ') return "文件名不能以点号或空格结尾"
        if (name.any { it in "\\/:*?\"<>|" || Character.isISOControl(it) || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }) {
            return "文件名包含路径分隔符、控制字符或不支持的符号"
        }
        var index = 0
        while (index < name.length) {
            val character = name[index]
            if (Character.isHighSurrogate(character)) {
                if (index + 1 >= name.length || !Character.isLowSurrogate(name[index + 1])) return "文件名包含不完整的 Unicode 字符"
                index += 2
            } else {
                if (Character.isLowSurrogate(character)) return "文件名包含不完整的 Unicode 字符"
                index++
            }
        }
        if (name.toByteArray(Charsets.UTF_8).size > MAX_NAME_BYTES) return "新文件名超过 $MAX_NAME_BYTES 个 UTF-8 字节"
        return null
    }

    fun optionProblems(options: BatchRenameOptions, count: Int): List<String> = buildList {
        if (listOf(options.prefix, options.suffix, options.find, options.replacement).any { it.length > MAX_PARAMETER_CHARS }) {
            add("每个前后缀、查找和替换参数最多 $MAX_PARAMETER_CHARS 个字符")
        }
        if (options.numberSeparator.length > 16) add("编号分隔符最多 16 个字符")
        if (options.numbering != BatchRenameNumbering.NONE) {
            if (options.numberStart !in 0..MAX_SEQUENCE) add("起始编号须为 0–$MAX_SEQUENCE 的整数")
            if (options.numberWidth !in 1..12) add("编号最少位数须为 1–12")
            if (count > 0 && options.numberStart > MAX_SEQUENCE - (count - 1).toLong()) add("最后一个编号超出上限，请减小起始编号")
        }
    }

    private fun targetName(original: String, options: BatchRenameOptions, index: Int): String {
        val (stem, extension) = splitExtension(original)
        val replaced = if (options.find.isEmpty()) stem else stem.replace(options.find, options.replacement)
        val number = if (options.numbering == BatchRenameNumbering.NONE) ""
            else (options.numberStart + index).toString().padStart(options.numberWidth, '0')
        val body = when (options.numbering) {
            BatchRenameNumbering.NONE -> replaced
            BatchRenameNumbering.APPEND -> replaced + options.numberSeparator + number
            BatchRenameNumbering.REPLACE -> number
        }
        return options.prefix + body + options.suffix + extension
    }

    /**
     * siblings must be a complete, provider-enumerated snapshot of one explicitly granted directory.
     * Null never means an empty directory. Existing selected files still occupy their old names;
     * swaps and case-only changes are rejected rather than using temporary names or overwriting.
     */
    fun plan(
        sources: List<BatchRenameSource>,
        options: BatchRenameOptions,
        siblings: List<BatchRenameSibling>? = null,
        folderProblem: String? = null,
        checkCancelled: () -> Unit = {}
    ): BatchRenamePlan {
        checkCancelled()
        if (sources.size > MAX_FILES) return BatchRenamePlan(emptyList(), listOf("每批最多 $MAX_FILES 个文件，请缩小选择"))
        if (siblings != null && siblings.size > MAX_SIBLINGS) return BatchRenamePlan(emptyList(), listOf("文件夹条目过多，无法完整核对冲突"))
        val errors = optionProblems(options, sources.size)
        if (errors.isNotEmpty()) return BatchRenamePlan(emptyList(), errors)
        val duplicateKeys = sources.groupingBy { it.key }.eachCount().filterValues { it > 1 }.keys
        val duplicateIds = sources.mapNotNull { it.documentId }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        val existing = siblings?.groupBy { it.documentId }
        val existingNames = siblings?.groupBy {
            checkCancelled()
            nameKey(it.name)
        }
        val rows = sources.mapIndexed { index, source ->
            checkCancelled()
            val target = targetName(source.name, options, index)
            val issues = mutableListOf<BatchRenameIssue>()
            fun issue(kind: BatchRenameIssueKind, message: String) { issues += BatchRenameIssue(kind, message) }
            if (source.blockedReason != null) issue(BatchRenameIssueKind.UNAVAILABLE, source.blockedReason)
            if (!source.canRename) issue(BatchRenameIssueKind.CANNOT_RENAME, "提供器不支持重命名或未授予写入权限；请重新选择可写文件")
            if (source.key in duplicateKeys || source.documentId != null && source.documentId in duplicateIds) {
                issue(BatchRenameIssueKind.DUPLICATE_DOCUMENT, "同一文档被重复选择，请仅保留一项")
            }
            if (source.name.isEmpty()) issue(BatchRenameIssueKind.UNAVAILABLE, "无法读取原文件名，请重新选择")
            nameProblem(target)?.let { issue(BatchRenameIssueKind.INVALID_NAME, it) }
            if (siblings == null) issue(BatchRenameIssueKind.FOLDER_UNCHECKED, folderProblem ?: "请授权文件所在文件夹，以完整核对现有文件名")
            else {
                val matches = source.documentId?.let { existing?.get(it) }.orEmpty()
                when {
                    matches.size != 1 -> issue(BatchRenameIssueKind.SOURCE_CHANGED, "所选文件不在已核对文件夹的直接子项中，或提供器身份不唯一")
                    matches.single().name != source.name -> issue(BatchRenameIssueKind.SOURCE_CHANGED, "原文件名已变化，请重新生成预览")
                }
                if (source.name != target && nameKey(source.name) == nameKey(target)) {
                    issue(BatchRenameIssueKind.CASE_CONFLICT, "仅大小写或 Unicode 规范形式变化无法安全确认，已拒绝此项")
                }
                val collisions = existingNames?.get(nameKey(target)).orEmpty().filter { it.documentId != source.documentId }
                if (collisions.isNotEmpty()) {
                    issue(if (collisions.any { it.name == target }) BatchRenameIssueKind.EXISTING_TARGET else BatchRenameIssueKind.CASE_CONFLICT,
                        "文件夹中已存在同名或大小写冲突项；不会覆盖或自动加序号")
                }
            }
            BatchRenameRow(source, target, issues.distinct())
        }
        val targetGroups = rows.groupBy { nameKey(it.targetName) }.filterValues { it.size > 1 }
        val checked = rows.map { row ->
            checkCancelled()
            val group = targetGroups[nameKey(row.targetName)]
            if (group == null) row else {
                val exact = group.count { it.targetName == row.targetName } > 1
                row.copy(issues = row.issues + BatchRenameIssue(
                    if (exact) BatchRenameIssueKind.DUPLICATE_TARGET else BatchRenameIssueKind.CASE_CONFLICT,
                    if (exact) "本批次有多个文件生成相同的新名称" else "本批次新名称存在大小写或 Unicode 规范形式冲突"
                ))
            }
        }
        checkCancelled()
        return BatchRenamePlan(checked)
    }

    fun report(run: BatchRenameRun): String = buildString {
        appendLine(if (!run.finished) "批量重命名：执行中，以下为已取得的结果" else if (run.cancelled) "批量重命名：已停止后续操作" else "批量重命名：本轮已结束")
        appendLine("确认已改名 ${run.renamedCount} 项，未重命名 ${run.failedCount} 项，结果需核对 ${run.uncertainCount} 项")
        if (run.stoppedReason.isNotBlank()) appendLine(run.stoppedReason)
        appendLine("已成功的更改不会因取消而回滚；未执行项不会自动重试。")
        run.outcomes.forEachIndexed { index, outcome ->
            appendLine()
            appendLine("${index + 1}. ${outcome.status.label}")
            appendLine("原名：${outcome.originalName.ifEmpty { "（无法读取）" }}")
            appendLine("预览：${outcome.requestedName.ifEmpty { "（空名称）" }}")
            outcome.actualName?.let { appendLine("实际：$it") }
            if (outcome.detail.isNotBlank()) appendLine(outcome.detail)
        }
    }
}
