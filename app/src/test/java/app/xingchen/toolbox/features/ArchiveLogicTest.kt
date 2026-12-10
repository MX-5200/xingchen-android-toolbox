package app.xingchen.toolbox.features

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

/** Real ZIP streams, corrupted headers, CRCs and filesystem targets; no Android mocks. */
class ArchiveLogicTest {
    private fun bad(block: () -> Unit) {
        try { block(); fail("Expected a readable rejection") }
        catch (failure: IllegalArgumentException) { assertTrue(failure.message?.isNotBlank() == true) }
    }
    private fun <T> workspace(block: (File) -> T): T {
        val root = Files.createTempDirectory("xingchen-archive-test-").toFile().canonicalFile
        try { return block(root) }
        finally { root.deleteRecursively() }
    }
    private fun zip(file: File, entries: List<Pair<String, ByteArray>>, charset: Charset = Charsets.UTF_8, stored: Boolean = false): File {
        ZipOutputStream(file.outputStream(), charset).use { zip ->
            entries.forEach { (name, data) ->
                val entry = ZipEntry(name)
                if (stored) {
                    entry.method = ZipEntry.STORED; entry.size = data.size.toLong(); entry.compressedSize = data.size.toLong()
                    entry.crc = CRC32().apply { update(data) }.value
                }
                zip.putNextEntry(entry); zip.write(data); zip.closeEntry()
            }
        }
        return file
    }
    private fun offset(bytes: ByteArray, signature: Long, start: Int = 0): Int = (start..bytes.size - 4).first { u32(bytes, it) == signature }
    private fun central(bytes: ByteArray): Int = offset(bytes, 0x02014b50L)
    private fun put16(bytes: ByteArray, at: Int, value: Int) { bytes[at] = value.toByte(); bytes[at + 1] = (value ushr 8).toByte() }
    private fun put32(bytes: ByteArray, at: Int, value: Long) {
        repeat(4) { bytes[at + it] = (value ushr (it * 8)).toByte() }
    }
    private fun u16(bytes: ByteArray, at: Int) = (bytes[at].toInt() and 255) or ((bytes[at + 1].toInt() and 255) shl 8)
    private fun u32(bytes: ByteArray, at: Int) = (0..3).fold(0L) { value, byte -> value or ((bytes[at + byte].toLong() and 255) shl (8 * byte)) }

    /** Structurally consistent declared metadata without allocating the claimed expanded data. */
    private fun declaredLargeZip(file: File): File {
        val local = ByteArrayOutputStream()
        val directory = ByteArrayOutputStream()
        repeat(5) { index ->
            val name = "$index.txt".toByteArray()
            val header = ByteArray(30)
            put32(header, 0, 0x04034b50L); put16(header, 4, 20); put16(header, 6, 0x800); put16(header, 8, 8)
            put32(header, 18, 100_000); put32(header, 22, ArchiveLogic.MAX_ENTRY_BYTES); put16(header, 26, name.size)
            val position = local.size()
            local.write(header); local.write(name); local.write(ByteArray(100_000))
            val central = ByteArray(46)
            put32(central, 0, 0x02014b50L); put16(central, 4, 20); put16(central, 6, 20)
            put16(central, 8, 0x800); put16(central, 10, 8); put32(central, 20, 100_000)
            put32(central, 24, ArchiveLogic.MAX_ENTRY_BYTES); put16(central, 28, name.size); put32(central, 42, position.toLong())
            directory.write(central); directory.write(name)
        }
        val end = ByteArray(22)
        put32(end, 0, 0x06054b50L); put16(end, 8, 5); put16(end, 10, 5)
        put32(end, 12, directory.size().toLong()); put32(end, 16, local.size().toLong())
        file.outputStream().use { output -> local.writeTo(output); directory.writeTo(output); output.write(end) }
        return file
    }

    @Test fun chineseUtf8BrowseSelectionAndRepackKeepHierarchyAndBytes() = workspace { root ->
        val source = zip(File(root, "source.zip"), listOf("文档/" to byteArrayOf(), "文档/说明😀.txt" to "你好，星辰".toByteArray(), "另一个.txt" to byteArrayOf(1, 2)))
        val before = source.readBytes()
        val catalog = ArchiveLogic.inspect(source)
        assertEquals(2, catalog.fileCount)
        val first = ArchiveLogic.browse(catalog)
        assertEquals("文档", first.first().path)
        assertEquals(2, first.first().indices.size)
        val selection = ArchiveLogic.selection(catalog, setOf(0))
        assertEquals(listOf("文档", "文档/说明😀.txt"), selection.members.map { it.path })
        val output = File(root, "selected.zip")
        output.outputStream().use { ArchiveLogic.repack(source, catalog, setOf(0), it) }
        val exported = ArchiveLogic.inspect(output)
        assertEquals(listOf("文档", "文档/说明😀.txt"), exported.members.map { it.path })
        ZipFile(output).use { zip -> assertEquals("你好，星辰", zip.getInputStream(zip.getEntry("文档/说明😀.txt")).readBytes().toString(Charsets.UTF_8)) }
        assertArrayEquals(before, source.readBytes())
    }

    @Test fun deselectingOneDescendantAfterSelectAllKeepsOtherFilesAndDoesNotReincludeIt() = workspace { root ->
        val file = zip(File(root, "selection.zip"), listOf("folder/" to byteArrayOf(), "folder/a.txt" to byteArrayOf(1), "folder/b.txt" to byteArrayOf(2)))
        val catalog = ArchiveLogic.inspect(file)
        val selected = ArchiveLogic.unselect(catalog, setOf(0, 1, 2), setOf(1))
        assertEquals(setOf(2), selected)
        assertEquals(listOf("folder/b.txt"), ArchiveLogic.selection(catalog, selected).members.map { it.path })
    }

    @Test fun browsingIncludesImplicitFoldersAndSearchesWholePaths() = workspace { root ->
        val file = zip(File(root, "implicit.zip"), listOf("材料/报销/车票.txt" to byteArrayOf(7), "材料/收据.txt" to byteArrayOf(8)))
        val catalog = ArchiveLogic.inspect(file)
        val folder = ArchiveLogic.browse(catalog).single()
        assertEquals("材料", folder.label); assertTrue(folder.directory); assertEquals(setOf(0, 1), folder.indices)
        val nested = ArchiveLogic.browse(catalog, "材料").first()
        assertEquals("材料/报销", nested.path)
        assertEquals("材料/报销/车票.txt", ArchiveLogic.browse(catalog, query = "车票").single().path)
        assertEquals(listOf(0, 1), ArchiveLogic.selection(catalog, folder.indices).members.map { it.index })
    }

    @Test fun oldChineseNamesRequireExplicitEncodingButUtf8FlagWins() = workspace { root ->
        val old = zip(File(root, "gb.zip"), listOf("中文目录/测试.txt" to "原样内容".toByteArray()), Charset.forName("GB18030"))
        bad { ArchiveLogic.inspect(old) }
        val catalog = ArchiveLogic.inspect(old, ArchiveNameEncoding.GB18030)
        assertEquals("中文目录/测试.txt", catalog.members.single().path)
        val target = File(root, "utf.zip")
        target.outputStream().use { ArchiveLogic.repack(old, catalog, setOf(0), it) }
        assertEquals("中文目录/测试.txt", ArchiveLogic.inspect(target).members.single().path)
        assertEquals("中文目录/测试.txt", ArchiveLogic.inspect(target, ArchiveNameEncoding.GB18030).members.single().path)
    }

    @Test fun forbiddenPathsNeverBecomeFilesystemTargets() {
        listOf("../escape.txt", "a/../../escape", "/absolute", "C:/windows", "a\\b", "a//b", "./a", "a/./b", "a/../b", "a/ ",
            "a./b", "a\u0000b", "a\u202eb", "NUL.txt", "folder/COM1", "a:b", "a?b", "a|b", "a\n.txt", "a/", "a\ud800.txt").forEach { path ->
            bad { ArchiveLogic.checkedPath(path, false) }
        }
        bad { ArchiveLogic.checkedPath((1..21).joinToString("/") { "a" }) }
        assertEquals("照片/春节😀.jpg", ArchiveLogic.checkedPath("照片/春节😀.jpg"))
        assertEquals("café.txt", ArchiveLogic.checkedPath("cafe\u0301.txt"))
    }

    @Test fun inspectingTraversalDoesNotCreateAnythingOutsideNewCache() = workspace { root ->
        val escapedName = "${root.name}-outside"
        val file = zip(File(root, "unsafe.zip"), listOf("../$escapedName" to "bad".toByteArray()))
        bad { ArchiveLogic.inspect(file) }
        assertFalse(File(root.parentFile, escapedName).exists())
        assertEquals(setOf("unsafe.zip"), root.list().orEmpty().toSet())
    }

    @Test fun duplicateCaseUnicodeAndAncestorTypeCollisionsAreRejected() = workspace { root ->
        val collisions = listOf(
            listOf("a.txt", "A.txt"), listOf("café.txt", "cafe\u0301.txt"), listOf("folder", "folder/file"),
            listOf("Folder/a", "folder/b"), listOf("a/b", "a"), listOf("dir/", "DIR/")
        )
        collisions.forEachIndexed { i, names ->
            val file = zip(File(root, "$i.zip"), names.map { it to byteArrayOf() })
            bad { ArchiveLogic.inspect(file) }
        }
        // Java's writer rejects identical names. Patch equal-length distinct central/local names
        // to exercise a real duplicate ZIP instead of relying on its writer's safeguard.
        val repeated = zip(File(root, "duplicate.zip"), listOf("a" to byteArrayOf(), "b" to byteArrayOf()))
        val bytes = repeated.readBytes()
        var cursor = 0
        while (cursor < bytes.size - 4) {
            if (u32(bytes, cursor) == 0x04034b50L && bytes[cursor + 30] == 'b'.code.toByte()) bytes[cursor + 30] = 'a'.code.toByte()
            if (u32(bytes, cursor) == 0x02014b50L && bytes[cursor + 46] == 'b'.code.toByte()) bytes[cursor + 46] = 'a'.code.toByte()
            cursor++
        }
        repeated.writeBytes(bytes); bad { ArchiveLogic.inspect(repeated) }
    }

    @Test fun symlinkDeviceAndDirectoryAttributeMismatchAreRejected() = workspace { root ->
        listOf(0xa1ff0000L, 0x21ff0000L, 0x41ed0000L, 0x00000400L, 0x00000010L).forEachIndexed { index, attributes ->
            val file = zip(File(root, "attr$index.zip"), listOf("file" to byteArrayOf()))
            val bytes = file.readBytes(); put32(bytes, central(bytes) + 38, attributes); file.writeBytes(bytes)
            bad { ArchiveLogic.inspect(file) }
        }
    }

    @Test fun encryptionUnsupportedMethodSplitAndZip64AreReadableRejections() = workspace { root ->
        val mutations: List<(ByteArray) -> Unit> = listOf(
            { bytes -> val at = central(bytes); put16(bytes, at + 8, u16(bytes, at + 8) or 1) },
            { bytes -> put16(bytes, central(bytes) + 10, 99) },
            { bytes -> put16(bytes, central(bytes) + 34, 1) },
            { bytes -> put32(bytes, central(bytes) + 24, 0xffffffffL) },
            { bytes -> put16(bytes, offset(bytes, 0x06054b50L) + 4, 1) }
        )
        mutations.forEachIndexed { index, mutate ->
            val file = zip(File(root, "reject$index.zip"), listOf("a" to byteArrayOf(1)))
            val bytes = file.readBytes(); mutate(bytes); file.writeBytes(bytes)
            bad { ArchiveLogic.inspect(file) }
        }
    }

    @Test fun headerSizeRatioAndEntryCountLimitsAreCheckedBeforeInflation() = workspace { root ->
        val file = zip(File(root, "bomb.zip"), listOf("a" to byteArrayOf(1)))
        val bytes = file.readBytes(); val at = central(bytes)
        put32(bytes, at + 24, ArchiveLogic.MAX_ENTRY_BYTES + 1); file.writeBytes(bytes)
        bad { ArchiveLogic.inspect(file) }
        put32(bytes, at + 24, 8L * 1024 * 1024); put32(bytes, at + 20, 1); file.writeBytes(bytes)
        bad { ArchiveLogic.inspect(file) }
        val many = zip(File(root, "many.zip"), (0..ArchiveLogic.MAX_ENTRIES).map { "$it" to byteArrayOf() })
        bad { ArchiveLogic.inspect(many) }
        val totals = declaredLargeZip(File(root, "totals.zip"))
        try { ArchiveLogic.inspect(totals); fail("Total declared inflation must be rejected before reading payload") }
        catch (failure: IllegalArgumentException) { assertTrue(failure.message.orEmpty().contains("总量")) }
    }

    @Test fun localNamesDescriptorsOverlapsAndTruncationAreNotTrusted() = workspace { root ->
        val original = zip(File(root, "source.zip"), listOf("a" to byteArrayOf(1), "b" to byteArrayOf(2))).readBytes()
        val localName = File(root, "name.zip"); localName.writeBytes(original.copyOf().apply { this[30] = 'z'.code.toByte() })
        bad { ArchiveLogic.inspect(localName) }
        val descriptor = File(root, "descriptor.zip"); descriptor.writeBytes(original.copyOf().apply {
            val at = offset(this, 0x08074b50L); this[at + 4] = (this[at + 4].toInt() xor 1).toByte()
        })
        bad { ArchiveLogic.inspect(descriptor) }
        val overlap = File(root, "overlap.zip"); overlap.writeBytes(original.copyOf().apply {
            val second = offset(this, 0x02014b50L, central(this) + 4); put32(this, second + 42, 0)
        })
        bad { ArchiveLogic.inspect(overlap) }
        val truncated = File(root, "cut.zip"); truncated.writeBytes(original.copyOf(original.size - 4))
        bad { ArchiveLogic.inspect(truncated) }
    }

    @Test fun storedPayloadCorruptionIsCaughtByCrcBeforeExport() = workspace { root ->
        val file = zip(File(root, "badcrc.zip"), listOf("text.txt" to "123456789".toByteArray()), stored = true)
        val bytes = file.readBytes(); bytes[30 + "text.txt".length] = 'X'.code.toByte(); file.writeBytes(bytes)
        val catalog = ArchiveLogic.inspect(file) // Headers still match; payload is independently checked.
        val cache = File(root, "extract").apply { mkdir() }
        bad { ArchiveLogic.extract(file, catalog, setOf(0), cache) }
        bad { ByteArrayOutputStream().use { ArchiveLogic.repack(file, catalog, setOf(0), it) } }
    }

    @Test fun extractionPreservesEmptyFilesDirectoriesAndSelectedBytes() = workspace { root ->
        val file = zip(File(root, "extract.zip"), listOf("empty/" to byteArrayOf(), "docs/empty.txt" to byteArrayOf(), "docs/chinese.txt" to "内容".toByteArray(), "skip.txt" to byteArrayOf(4)))
        val catalog = ArchiveLogic.inspect(file)
        val target = File(root, "new").apply { mkdir() }
        val extracted = ArchiveLogic.extract(file, catalog, setOf(0, 1, 2), target)
        assertEquals(3, extracted.size)
        assertTrue(File(target, "empty").isDirectory)
        assertEquals(0L, File(target, "docs/empty.txt").length())
        assertEquals("内容", File(target, "docs/chinese.txt").readText())
        assertFalse(File(target, "skip.txt").exists())
        bad { ArchiveLogic.extract(file, catalog, setOf(0), target) } // Never merges into an existing directory.
    }

    @Test fun symbolicLinkExtractionRootIsNeverFollowed() = workspace { root ->
        val file = zip(File(root, "safe.zip"), listOf("a" to byteArrayOf(1)))
        val outside = File(root, "outside").apply { mkdir() }
        val link = File(root, "link")
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        bad { ArchiveLogic.extract(file, ArchiveLogic.inspect(file), setOf(0), link) }
        assertTrue(outside.list().orEmpty().isEmpty())
    }

    @Test fun compressionDeduplicatesDocumentNamesWithoutChangingInputAndKeepsEmptyFiles() = workspace { root ->
        val inputs = listOf("报告.txt" to "甲".toByteArray(), "报告.txt" to "乙".toByteArray(), "EMPTY.txt" to byteArrayOf(), "empty.txt" to byteArrayOf(8))
        val closes = mutableListOf<String>()
        val made = File(root, "created.zip")
        made.outputStream().use { output ->
            val result = ArchiveLogic.compress(inputs.map { (name, bytes) -> ArchiveInput(name, bytes.size.toLong()) {
                object : ByteArrayInputStream(bytes) { override fun close() { closes += name; super.close() } }
            } }, output)
            assertEquals(4, result.files)
        }
        assertEquals(listOf("报告.txt", "报告 (2).txt", "EMPTY.txt", "empty (2).txt"), ArchiveLogic.inspect(made).members.map { it.path })
        assertEquals(4, closes.size)
        ZipFile(made).use { zip -> assertEquals("乙", zip.getInputStream(zip.getEntry("报告 (2).txt")).readBytes().toString(Charsets.UTF_8)) }
    }

    @Test fun deterministicConflictNamesAndZipNamesIgnoreTurkishLocale() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(listOf("I.TXT", "i (2).txt", "I (2) (2).TXT"), ArchiveLogic.uniqueFileNames(listOf("I.TXT", "i.txt", "I (2).TXT")))
            assertEquals("春节.zip", ArchiveLogic.zipName("春节"))
            assertEquals("files.ZIP", ArchiveLogic.zipName("files.ZIP"))
        } finally { Locale.setDefault(before) }
        bad { ArchiveLogic.zipName("") }; bad { ArchiveLogic.zipName("../bad") }; bad { ArchiveLogic.zipName("name/child.zip") }
    }

    @Test fun actualByteBudgetCrcAndZeroByteReadAreIndependentOfHeaders() {
        val source = object : InputStream() {
            val bytes = ByteArrayInputStream("123456789".toByteArray())
            override fun read() = bytes.read()
            override fun read(buffer: ByteArray, offset: Int, length: Int) = 0
        }
        val target = ByteArrayOutputStream()
        assertEquals(9L, ArchiveLogic.copy(source, target, 9, 9, 0xcbf43926L))
        assertEquals("123456789", target.toString("UTF-8"))
        bad { ArchiveLogic.copy(ByteArrayInputStream(byteArrayOf(1, 2)), ByteArrayOutputStream(), 1) }
        bad { ArchiveLogic.copy(ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), 2, 2) }
        bad { ArchiveLogic.copy(ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), 1, 1, 0) }
    }

    @Test fun exactBudgetWorksAndOverrunIsRejectedBeforeWritingPastLimit() {
        val buffer = ByteArray(1024) { 7 }
        var written = 0
        val output = object : OutputStream() {
            override fun write(value: Int) { written++ }
            override fun write(bytes: ByteArray, offset: Int, length: Int) { written += length }
        }
        assertEquals(1024L, ArchiveLogic.copy(ByteArrayInputStream(buffer), output, 1024))
        written = 0
        bad { ArchiveLogic.copy(ByteArrayInputStream(buffer + byteArrayOf(1)), output, 1024) }
        assertTrue(written <= 1024)
    }

    @Test fun cancellationAfterReadAndAtEofPropagatesWithoutClaimingSuccessOrClosingCallerStreams() {
        var cancelled = false; var writes = 0
        val input = object : InputStream() {
            override fun read(): Int = -1
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int { cancelled = true; buffer[offset] = 1; return 1 }
        }
        val output = object : OutputStream() { override fun write(value: Int) { writes++ } }
        try {
            ArchiveLogic.copy(input, output, 1, checkCancelled = { if (cancelled) throw CancellationException("cancel") })
            fail("Must propagate cancellation")
        } catch (_: CancellationException) { assertEquals(0, writes) }
        val eof = object : InputStream() { override fun read(): Int { cancelled = true; return -1 } }
        cancelled = false
        try {
            ArchiveLogic.copy(eof, output, 1, checkCancelled = { if (cancelled) throw CancellationException("eof") })
            fail("EOF cancellation must propagate")
        } catch (_: CancellationException) { assertEquals(0, writes) }
    }

    @Test fun compressAndRepackDoNotOwnCallerOutputAndCancelDuringPayload() = workspace { root ->
        val bytes = "document".toByteArray()
        var closed = false
        val target = object : ByteArrayOutputStream() { override fun close() { closed = true; super.close() } }
        ArchiveLogic.compress(listOf(ArchiveInput("document.txt") { ByteArrayInputStream(bytes) }), target)
        assertFalse(closed)
        val zip = File(root, "source.zip").apply { writeBytes(target.toByteArray()) }
        val catalog = ArchiveLogic.inspect(zip)
        var cancel = false
        try {
            ArchiveLogic.repack(zip, catalog, setOf(0), ByteArrayOutputStream(), { if (cancel) throw CancellationException("stop") }, { cancel = true })
            fail("Cancellation must stop selected export")
        } catch (_: CancellationException) { }
        assertArrayEquals(target.toByteArray(), zip.readBytes())
    }

    @Test fun emptyArchiveInvalidSelectionAndStaleLengthDoNotProduceResults() = workspace { root ->
        val empty = zip(File(root, "empty.zip"), emptyList())
        assertTrue(ArchiveLogic.inspect(empty).members.isEmpty())
        val file = zip(File(root, "one.zip"), listOf("a" to byteArrayOf()))
        val catalog = ArchiveLogic.inspect(file)
        bad { ArchiveLogic.selection(catalog, emptySet()) }
        bad { ArchiveLogic.selection(catalog, setOf(-1)) }
        bad { ArchiveLogic.selection(catalog, setOf(1)) }
        file.appendBytes(byteArrayOf(0))
        bad { ArchiveLogic.repack(file, catalog, setOf(0), ByteArrayOutputStream()) }
    }
}
