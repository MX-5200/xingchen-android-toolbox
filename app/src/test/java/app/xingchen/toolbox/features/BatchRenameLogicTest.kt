package app.xingchen.toolbox.features

import java.util.Locale
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

/** No Android classes: validate preview promises and never rely on a real provider for conflicts. */
class BatchRenameLogicTest {
    private fun source(id: String, name: String, canRename: Boolean = true, reason: String? = null) =
        BatchRenameSource("uri-$id", name, id, canRename, reason)

    private fun plan(sources: List<BatchRenameSource>, options: BatchRenameOptions = BatchRenameOptions(),
        additional: List<BatchRenameSibling> = emptyList()): BatchRenamePlan = BatchRenameLogic.plan(sources, options,
        sources.mapNotNull { it.documentId?.let { id -> BatchRenameSibling(id, it.name) } } + additional)

    private fun has(row: BatchRenameRow, issue: BatchRenameIssueKind) = row.issues.any { it.kind == issue }

    @Test fun extensionRulesRetainLastExtensionAndHandleDotfiles() {
        assertEquals("archive.tar" to ".gz", BatchRenameLogic.splitExtension("archive.tar.gz"))
        assertEquals("photo" to ".JPG", BatchRenameLogic.splitExtension("photo.JPG"))
        assertEquals(".nomedia" to "", BatchRenameLogic.splitExtension(".nomedia"))
        assertEquals(".config" to ".json", BatchRenameLogic.splitExtension(".config.json"))
        assertEquals("name." to "", BatchRenameLogic.splitExtension("name."))
        assertEquals("" to "", BatchRenameLogic.splitExtension(""))
    }

    @Test fun prefixesReplacementAndSuffixPreserveExtensionExactly() {
        val result = plan(listOf(source("1", "IMG_123.JPG")), BatchRenameOptions(prefix = "旅行-", suffix = "-原图", find = "IMG_", replacement = ""))
        assertEquals("旅行-123-原图.JPG", result.rows.single().targetName)
        assertTrue(result.canExecute)
    }

    @Test fun replaceIsLiteralCaseSensitiveAndOnlyTouchesStem() {
        val options = BatchRenameOptions(find = ".", replacement = "\$")
        val result = plan(listOf(source("1", "a.b.txt")), options)
        assertEquals("a\$b.txt", result.rows.single().targetName)
        assertEquals("A.txt", plan(listOf(source("2", "A.txt")), BatchRenameOptions(find = "a", replacement = "b")).rows.single().targetName)
        assertEquals("a.txt", plan(listOf(source("3", "a.txt")), BatchRenameOptions(find = "txt", replacement = "png")).rows.single().targetName)
    }

    @Test fun emptySearchDoesNotInsertReplacementBetweenCharacters() {
        val result = plan(listOf(source("1", "abc.txt")), BatchRenameOptions(find = "", replacement = "xyz"))
        assertEquals("abc.txt", result.rows.single().targetName)
        assertEquals(1, result.unchangedCount)
        assertFalse(result.canExecute)
    }

    @Test fun sequentialAppendUsesSelectionOrderIncludingUnchangedRows() {
        val result = plan(listOf(source("a", "b.JPG"), source("b", "a.jpg")),
            BatchRenameOptions(prefix = "P-", suffix = "-S", numbering = BatchRenameNumbering.APPEND,
                numberStart = 9, numberWidth = 3, numberSeparator = "_"))
        assertEquals(listOf("P-b_009-S.JPG", "P-a_010-S.jpg"), result.rows.map { it.targetName })
        assertTrue(result.canExecute)
    }

    @Test fun numberingReplacementHandlesDotfilesAndLargeNumbersWithoutTruncating() {
        val result = plan(listOf(source("1", ".nomedia"), source("2", "old.MP4")),
            BatchRenameOptions(prefix = "file-", numbering = BatchRenameNumbering.REPLACE, numberStart = 999, numberWidth = 2))
        assertEquals(listOf("file-999", "file-1000.MP4"), result.rows.map { it.targetName })
        assertTrue(result.canExecute)
    }

    @Test fun sequenceMustRemainWithinExplicitBoundsWithoutOverflow() {
        val one = listOf(source("1", "a.txt"))
        assertTrue(plan(one, BatchRenameOptions(numbering = BatchRenameNumbering.REPLACE, numberStart = BatchRenameLogic.MAX_SEQUENCE)).canExecute)
        val tooLarge = plan(one + source("2", "b.txt"), BatchRenameOptions(numbering = BatchRenameNumbering.REPLACE, numberStart = BatchRenameLogic.MAX_SEQUENCE))
        assertTrue(tooLarge.errors.isNotEmpty())
        assertTrue(tooLarge.rows.isEmpty())
        assertTrue(plan(one, BatchRenameOptions(numbering = BatchRenameNumbering.REPLACE, numberStart = Long.MAX_VALUE)).errors.isNotEmpty())
        assertTrue(plan(one, BatchRenameOptions(numbering = BatchRenameNumbering.REPLACE, numberStart = -1)).errors.isNotEmpty())
        assertTrue(plan(one, BatchRenameOptions(numbering = BatchRenameNumbering.REPLACE, numberWidth = 0)).errors.isNotEmpty())
        assertTrue(plan(one, BatchRenameOptions(numbering = BatchRenameNumbering.REPLACE, numberWidth = 13)).errors.isNotEmpty())
    }

    @Test fun disabledNumberingIgnoresUnusedSequenceFields() {
        val result = plan(listOf(source("1", "a.txt")), BatchRenameOptions(prefix = "X", numberStart = -1, numberWidth = 0))
        assertTrue(result.canExecute)
    }

    @Test fun duplicateGeneratedTargetsBlockWholeBatchRatherThanSilentlySelectingValidSubset() {
        val result = plan(listOf(source("1", "a.txt"), source("2", "b.txt"), source("3", "z.png")),
            BatchRenameOptions(find = "a", replacement = "b", prefix = "x-"),
            additional = listOf(BatchRenameSibling("4", "x-b.txt")))
        // Use a common suffix/name transform with literal replacement for an exact duplicate pair.
        val duplicate = plan(listOf(source("1", "a-a.txt"), source("2", "b-b.txt"), source("3", "c.png")),
            BatchRenameOptions(find = "a", replacement = "b", prefix = "x-"))
        assertTrue(has(duplicate.rows[0], BatchRenameIssueKind.DUPLICATE_TARGET))
        assertTrue(has(duplicate.rows[1], BatchRenameIssueKind.DUPLICATE_TARGET))
        assertTrue(duplicate.rows[2].ready)
        assertFalse(duplicate.canExecute)
        assertFalse(result.canExecute)
    }

    @Test fun generatedCaseAndNormalizedUnicodeCollisionsAreConservativelyBlocked() {
        val result = plan(listOf(source("1", "Photo.jpg"), source("2", "photo.jpg")), BatchRenameOptions(prefix = "new-"))
        assertTrue(result.rows.all { has(it, BatchRenameIssueKind.CASE_CONFLICT) })
        val unicode = plan(listOf(source("3", "é.txt"), source("4", "e\u0301.txt")), BatchRenameOptions(prefix = "new-"))
        assertTrue(unicode.rows.all { has(it, BatchRenameIssueKind.CASE_CONFLICT) })
        assertFalse(unicode.canExecute)
    }

    @Test fun existingSiblingNameAndCaseConflictAreBlockedEvenIfSiblingIsNotSelected() {
        val exact = plan(listOf(source("1", "a.txt")), BatchRenameOptions(prefix = "new-"), listOf(BatchRenameSibling("other", "new-a.txt")))
        assertTrue(has(exact.rows.single(), BatchRenameIssueKind.EXISTING_TARGET))
        val insensitive = plan(listOf(source("1", "a.txt")), BatchRenameOptions(prefix = "new-"), listOf(BatchRenameSibling("other", "NEW-A.TXT")))
        assertTrue(has(insensitive.rows.single(), BatchRenameIssueKind.CASE_CONFLICT))
        assertFalse(exact.canExecute)
        assertFalse(insensitive.canExecute)
    }

    @Test fun selectedSourceNamesStillOccupyTheirNamesUntilEachRenameHasBeenVerified() {
        val result = plan(listOf(source("1", "a.txt"), source("2", "a_001.txt")),
            BatchRenameOptions(numbering = BatchRenameNumbering.APPEND, numberStart = 1, numberWidth = 3))
        assertEquals("a_001.txt", result.rows[0].targetName)
        assertTrue(has(result.rows[0], BatchRenameIssueKind.EXISTING_TARGET))
        assertFalse(result.canExecute)
    }

    @Test fun caseOnlyRenameAndNormalizationOnlyRenameAreRejected() {
        val case = plan(listOf(source("1", "a.TXT")), BatchRenameOptions(find = "a", replacement = "A"))
        assertTrue(has(case.rows.single(), BatchRenameIssueKind.CASE_CONFLICT))
        val unicode = plan(listOf(source("1", "e\u0301.txt")), BatchRenameOptions(find = "e\u0301", replacement = "é"))
        assertTrue(has(unicode.rows.single(), BatchRenameIssueKind.CASE_CONFLICT))
        assertFalse(unicode.canExecute)
    }

    @Test fun unchangedRowsAreSkippedAndDoNotBlockOtherValidChanges() {
        val result = plan(listOf(source("1", "a.txt"), source("2", "b.txt")), BatchRenameOptions(find = "a", replacement = "c"))
        assertTrue(result.canExecute)
        assertEquals(1, result.readyCount)
        assertEquals(1, result.unchangedCount)
        assertFalse(result.rows[1].ready)
    }

    @Test fun noFolderSnapshotNeverMeansEmptyDirectory() {
        val result = BatchRenameLogic.plan(listOf(source("1", "a.txt")), BatchRenameOptions(prefix = "x"))
        assertTrue(has(result.rows.single(), BatchRenameIssueKind.FOLDER_UNCHECKED))
        assertFalse(result.canExecute)
        val failing = BatchRenameLogic.plan(listOf(source("1", "a.txt")), BatchRenameOptions(prefix = "x"), folderProblem = "授权已失效")
        assertTrue(failing.rows.single().issues.any { it.message == "授权已失效" })
    }

    @Test fun changedMissingOrAmbiguousSourceIsBlocked() {
        val input = listOf(source("1", "a.txt"))
        val missing = BatchRenameLogic.plan(input, BatchRenameOptions(prefix = "x"), emptyList())
        val renamed = BatchRenameLogic.plan(input, BatchRenameOptions(prefix = "x"), listOf(BatchRenameSibling("1", "b.txt")))
        val duplicate = BatchRenameLogic.plan(input, BatchRenameOptions(prefix = "x"), listOf(BatchRenameSibling("1", "a.txt"), BatchRenameSibling("1", "a.txt")))
        listOf(missing, renamed, duplicate).forEach {
            assertTrue(has(it.rows.single(), BatchRenameIssueKind.SOURCE_CHANGED))
            assertFalse(it.canExecute)
        }
    }

    @Test fun unavailableAndNonWritableFilesAreVisibleAndPreventExecution() {
        val result = plan(listOf(source("1", "a.txt", canRename = false, reason = "权限已丢失")), BatchRenameOptions(prefix = "x"))
        assertTrue(has(result.rows.single(), BatchRenameIssueKind.UNAVAILABLE))
        assertTrue(has(result.rows.single(), BatchRenameIssueKind.CANNOT_RENAME))
        assertFalse(result.canExecute)
    }

    @Test fun duplicateDocumentSelectionIsRejectedEvenWithDifferentUiKeys() {
        val result = plan(listOf(source("1", "a.txt"), source("1", "a.txt").copy(key = "alias")), BatchRenameOptions(numbering = BatchRenameNumbering.REPLACE))
        assertTrue(result.rows.all { has(it, BatchRenameIssueKind.DUPLICATE_DOCUMENT) })
        assertFalse(result.canExecute)
    }

    @Test fun filenameValidationProtectsPathsControlsTrailingDotsAndMalformedUnicode() {
        listOf("", " ", ".", "..", "name.", "name ", "a/b", "a\\b", "a:b", "a*b", "a?b", "a\"b", "a<b", "a>b", "a|b",
            "a\nb", "a\u0000b", "a\u202eb", "a\u2066b", "\ud800", "\udc00").forEach {
            assertNotNull("Expected invalid: $it", BatchRenameLogic.nameProblem(it))
        }
        listOf(".hidden", "图像😀.JPEG", "a b.txt", "a..b", "résumé.txt").forEach { assertNull(BatchRenameLogic.nameProblem(it)) }
    }

    @Test fun utf8NameLimitCountsBytesRatherThanCharacters() {
        assertNull(BatchRenameLogic.nameProblem("a".repeat(255)))
        assertNotNull(BatchRenameLogic.nameProblem("a".repeat(256)))
        assertNull(BatchRenameLogic.nameProblem("中".repeat(85)))
        assertNotNull(BatchRenameLogic.nameProblem("中".repeat(86)))
        val tooLong = plan(listOf(source("1", "中".repeat(80) + ".txt")), BatchRenameOptions(prefix = "前缀前缀"))
        assertTrue(has(tooLong.rows.single(), BatchRenameIssueKind.INVALID_NAME))
        assertFalse(tooLong.canExecute)
    }

    @Test fun filenameKeyUsesLocaleIndependentCaseAndCanonicalUnicode() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(BatchRenameLogic.nameKey("IMAGE.JPG"), BatchRenameLogic.nameKey("image.jpg"))
            assertEquals(BatchRenameLogic.nameKey("é.txt"), BatchRenameLogic.nameKey("e\u0301.txt"))
            assertEquals(BatchRenameLogic.nameKey("straße.txt"), BatchRenameLogic.nameKey("STRASSE.TXT"))
            assertEquals(BatchRenameLogic.nameKey("οσ.txt"), BatchRenameLogic.nameKey("ος.txt"))
        } finally { Locale.setDefault(original) }
    }

    @Test fun inputsAndDirectoryEnumerationAreExplicitlyBounded() {
        val tooMany = (1..101).map { source(it.toString(), "$it.txt") }
        assertTrue(BatchRenameLogic.plan(tooMany, BatchRenameOptions()).errors.isNotEmpty())
        assertTrue(BatchRenameLogic.plan(listOf(source("1", "a.txt")), BatchRenameOptions(),
            (0..BatchRenameLogic.MAX_SIBLINGS).map { BatchRenameSibling(it.toString(), "$it.txt") }).errors.isNotEmpty())
        assertTrue(plan(listOf(source("1", "a.txt")), BatchRenameOptions(prefix = "x".repeat(129))).errors.isNotEmpty())
        assertFalse(plan(emptyList()).canExecute)
    }

    @Test fun previewCancellationNeverReturnsAnIncompletePlan() {
        var calls = 0
        try {
            BatchRenameLogic.plan(listOf(source("1", "a.txt"), source("2", "b.txt")), BatchRenameOptions(prefix = "x"),
                listOf(BatchRenameSibling("1", "a.txt"), BatchRenameSibling("2", "b.txt")), checkCancelled = {
                    if (++calls == 3) throw CancellationException("cancel")
                })
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { assertEquals(3, calls) }
    }

    @Test fun reportKeepsPartialUnknownAndNotAttemptedOutcomesWithoutInventingRollback() {
        val run = BatchRenameRun(listOf(
            BatchRenameOutcome("a", "a.txt", "new-a.txt", BatchRenameOutcomeStatus.RENAMED, "new-a.txt", "content://private/a"),
            BatchRenameOutcome("b", "b.txt", "new-b.txt", BatchRenameOutcomeStatus.UNKNOWN, detail = "请重新选择核对"),
            BatchRenameOutcome("c", "c.txt", "new-c.txt", BatchRenameOutcomeStatus.NOT_ATTEMPTED)
        ), finished = true, cancelled = true, stoppedReason = "已取消后续操作")
        assertEquals(1, run.renamedCount)
        assertEquals(1, run.uncertainCount)
        val report = BatchRenameLogic.report(run)
        assertTrue(report.contains("不会因取消而回滚"))
        assertTrue(report.contains("结果需核对"))
        assertTrue(report.contains("未执行"))
        assertTrue(report.contains("new-a.txt"))
        assertFalse(report.contains("content://"))
    }
}
