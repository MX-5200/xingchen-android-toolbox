package app.xingchen.toolbox.features

import java.io.File
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.text.Normalizer
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** UTF-8 is the default; GB18030 is an explicit choice for older Chinese ZIP names. */
enum class ArchiveNameEncoding(val label: String, val charsetName: String) {
    UTF8("UTF-8", "UTF-8"), GB18030("旧中文 ZIP（GB18030）", "GB18030");
    val charset: Charset get() = Charset.forName(charsetName)
}

data class ArchiveMember(
    val index: Int,
    val path: String,
    val storedName: String,
    val directory: Boolean,
    val bytes: Long,
    val compressedBytes: Long,
    val crc: Long,
    val method: Int,
    val localOffset: Long
)

data class ArchiveCatalog(val encoding: ArchiveNameEncoding, val archiveBytes: Long, val members: List<ArchiveMember>) {
    val fileCount: Int get() = members.count { !it.directory }
    val expandedBytes: Long get() = members.sumOf { it.bytes }
}

data class ArchiveSelection(val members: List<ArchiveMember>) {
    val fileCount: Int get() = members.count { !it.directory }
    val directoryCount: Int get() = members.count { it.directory }
    val bytes: Long get() = members.sumOf { it.bytes }
}

data class ArchiveBrowseItem(val path: String, val label: String, val directory: Boolean, val indices: Set<Int>, val bytes: Long)
data class ArchiveInput(val name: String, val knownBytes: Long? = null, val open: () -> InputStream)
data class ArchiveSummary(val files: Int, val directories: Int, val bytes: Long)
data class ArchiveExtractedMember(val path: String, val file: File, val directory: Boolean, val bytes: Long, val crc: Long)

/**
 * Platform-free ZIP contracts. Central and local headers are checked before java.util.zip
 * sees any payload. No ZIP64, split archives, encryption, links or recursive archive expansion.
 * Header sizes are only a preflight: actual inflated bytes and CRC are checked while copying.
 */
object ArchiveLogic {
    const val MAX_ARCHIVE_BYTES = 256L * 1024 * 1024
    const val MAX_ENTRY_BYTES = 128L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 512L * 1024 * 1024
    const val MAX_ENTRIES = 2000
    const val MAX_COMPRESS_FILES = 500
    const val MAX_PATH_BYTES = 1024
    const val MAX_DEPTH = 20
    const val BUFFER_BYTES = 64 * 1024
    private const val MAX_RATIO = 2000L
    private val invalidCharacters = setOf('\\', ':', '*', '?', '"', '<', '>', '|')
    private val deviceName = Regex("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?")

    /** Reject ambiguous paths rather than silently repairing them. Output paths are NFC. */
    fun checkedPath(raw: String, directory: Boolean = raw.endsWith('/')): String {
        require(raw.isNotEmpty() && raw.toByteArray(Charsets.UTF_8).size <= MAX_PATH_BYTES) { "ZIP 路径为空或超过 1024 字节" }
        require(!raw.startsWith('/') && raw.endsWith('/') == directory) { "ZIP 含绝对路径或不一致的目录名称" }
        require(raw.none { it in invalidCharacters || Character.isISOControl(it) || Character.getType(it) == Character.FORMAT.toInt() }) {
            "ZIP 含控制字符、反斜杠或不安全的路径字符"
        }
        // Reject unpaired UTF-16 surrogates too; these can otherwise be replaced on re-encoding.
        var character = 0
        while (character < raw.length) {
            val ch = raw[character]
            if (Character.isHighSurrogate(ch)) {
                require(character + 1 < raw.length && Character.isLowSurrogate(raw[character + 1])) { "ZIP 文件名含无效 Unicode" }
                character += 2
            } else {
                require(!Character.isLowSurrogate(ch)) { "ZIP 文件名含无效 Unicode" }
                character++
            }
        }
        val path = Normalizer.normalize(if (directory) raw.dropLast(1) else raw, Normalizer.Form.NFC)
        val parts = path.split('/')
        require(parts.size in 1..MAX_DEPTH) { "ZIP 目录层级最多 $MAX_DEPTH 层" }
        require(parts.all { part ->
            part.isNotEmpty() && part != "." && part != ".." && part == part.trim() &&
                !part.endsWith('.') && part.toByteArray(Charsets.UTF_8).size <= 240 && !deviceName.matches(part)
        }) { "ZIP 含上级目录、空目录名、保留名称或过长文件名" }
        return path
    }

    fun zipName(raw: String): String {
        require(raw.isNotBlank()) { "请输入 ZIP 文件名" }
        val name = if (raw.endsWith(".zip", ignoreCase = true)) raw else "$raw.zip"
        val checked = checkedPath(name, false)
        require('/' !in checked && checked.length <= 120) { "请输入最多 120 个字符的 ZIP 文件名，不含目录" }
        return checked
    }

    /** Deterministic names for separately selected documents; no input is renamed on disk. */
    fun uniqueFileNames(names: List<String>): List<String> {
        require(names.size in 1..MAX_COMPRESS_FILES) { "一次请选择 1–$MAX_COMPRESS_FILES 个文件" }
        val used = HashSet<String>()
        return names.map { raw ->
            val original = checkedPath(raw, false)
            require('/' !in original) { "所选文件名不能包含目录" }
            val dot = original.lastIndexOf('.').takeIf { it > 0 } ?: original.length
            val stem = original.substring(0, dot)
            val suffix = original.substring(dot)
            var result = original
            var number = 2
            while (!used.add(key(result))) {
                require(number <= MAX_COMPRESS_FILES + 1) { "文件同名过多，请分批压缩" }
                result = "$stem (${number++})$suffix"
                checkedPath(result, false)
            }
            result
        }
    }

    /** Only standard stored/deflated ZIPs are accepted, including data-descriptor writers. */
    fun inspect(file: File, encoding: ArchiveNameEncoding = ArchiveNameEncoding.UTF8, checkCancelled: () -> Unit = {}): ArchiveCatalog {
        require(file.isFile && file.length() in 22..MAX_ARCHIVE_BYTES) { "请选择完整 ZIP；压缩包最多 256 MiB" }
        return RandomAccessFile(file, "r").use { input ->
            checkCancelled()
            val tailSize = minOf(file.length(), 22L + 65535).toInt()
            val tail = ByteArray(tailSize)
            input.seek(file.length() - tailSize); input.readFully(tail)
            val eocdIndex = (tail.size - 22 downTo 0).firstOrNull { i ->
                u32(tail, i) == 0x06054b50L && i + 22 + u16(tail, i + 20) == tail.size
            } ?: throw IllegalArgumentException("不是完整的标准 ZIP，或压缩包末尾已损坏")
            val eocdOffset = file.length() - tailSize + eocdIndex
            require(u16(tail, eocdIndex + 4) == 0 && u16(tail, eocdIndex + 6) == 0 &&
                u16(tail, eocdIndex + 8) == u16(tail, eocdIndex + 10)) { "暂不支持分卷 ZIP" }
            val count = u16(tail, eocdIndex + 10)
            val centralSize = u32(tail, eocdIndex + 12)
            val centralOffset = u32(tail, eocdIndex + 16)
            require(count != 0xffff && centralSize != 0xffffffffL && centralOffset != 0xffffffffL) { "暂不支持 ZIP64 压缩包" }
            require(count <= MAX_ENTRIES) { "压缩包最多 $MAX_ENTRIES 个条目，请分批处理" }
            require(centralOffset <= eocdOffset && centralSize == eocdOffset - centralOffset) { "ZIP 目录范围不正确或含不支持的扩展" }
            input.seek(centralOffset)
            val members = ArrayList<ArchiveMember>(count)
            val spans = ArrayList<Pair<Long, Long>>(count)
            val explicit = HashSet<String>()
            val kinds = HashMap<String, Boolean>()
            val spellings = HashMap<String, String>()
            var expanded = 0L
            repeat(count) { index ->
                checkCancelled()
                require(input.filePointer <= eocdOffset - 46) { "ZIP 目录不完整" }
                val header = ByteArray(46); input.readFully(header)
                require(u32(header, 0) == 0x02014b50L) { "ZIP 中央目录已损坏" }
                val flags = u16(header, 8)
                val method = u16(header, 10)
                val crc = u32(header, 16)
                val compressed = u32(header, 20)
                val bytes = u32(header, 24)
                val nameLength = u16(header, 28)
                val extraLength = u16(header, 30)
                val commentLength = u16(header, 32)
                val attributes = u32(header, 38)
                val offset = u32(header, 42)
                require(flags and 0x2041 == 0) { "暂不支持密码或加密 ZIP" }
                require(flags and 0x080e.inv() == 0 && method in setOf(ZipEntry.STORED, ZipEntry.DEFLATED)) { "ZIP 使用了不支持的压缩方法或扩展标记" }
                require(u16(header, 34) == 0) { "暂不支持分卷 ZIP" }
                require(bytes != 0xffffffffL && compressed != 0xffffffffL && offset != 0xffffffffL) { "暂不支持 ZIP64 压缩包" }
                require(nameLength in 1..MAX_PATH_BYTES && input.filePointer + nameLength + extraLength + commentLength <= eocdOffset) { "ZIP 文件名或目录长度不正确" }
                val rawName = ByteArray(nameLength); input.readFully(rawName)
                val name = decode(rawName, if (flags and 0x0800 != 0) Charsets.UTF_8 else encoding.charset)
                val directory = name.endsWith('/')
                val path = checkedPath(name, directory)
                val unixType = (attributes ushr 16).toInt() and 0xf000
                require(unixType in setOf(0, 0x8000, 0x4000) && attributes and 0x0400 == 0L) { "ZIP 含符号链接或特殊文件，已拒绝处理" }
                require((unixType != 0x4000 && attributes and 0x10 == 0L) || directory) { "ZIP 目录属性与名称不一致" }
                require(unixType != 0x8000 || !directory) { "ZIP 文件属性与目录名称不一致" }
                require(bytes <= MAX_ENTRY_BYTES && compressed <= MAX_ARCHIVE_BYTES) { "ZIP 单文件解压后最多 128 MiB" }
                require(!directory || bytes == 0L && crc == 0L) { "ZIP 目录含异常数据" }
                require(method != ZipEntry.STORED || bytes == compressed) { "ZIP 存储条目大小不一致" }
                require(bytes <= 1024 * 1024 || compressed > 0 && bytes <= compressed * MAX_RATIO) { "ZIP 压缩比例异常，可能是解压炸弹" }
                require(expanded <= MAX_TOTAL_BYTES - bytes) { "ZIP 解压总量最多 512 MiB" }
                expanded += bytes
                val canonicalKey = key(path)
                require(explicit.add(canonicalKey)) { "ZIP 含重复、大小写冲突或 Unicode 等价路径" }
                val parts = path.split('/')
                var ancestor = ""
                for (i in parts.indices) {
                    ancestor = if (i == 0) parts[i] else "$ancestor/${parts[i]}"
                    val directoryKind = i < parts.lastIndex || directory
                    val ancestorKey = key(ancestor)
                    val spelling = spellings.putIfAbsent(ancestorKey, ancestor)
                    require(spelling == null || spelling == ancestor) { "ZIP 目录含大小写或 Unicode 等价名称冲突" }
                    val previous = kinds.putIfAbsent(ancestorKey, directoryKind)
                    require(previous == null || previous == directoryKind) { "ZIP 中文件与目录相互覆盖" }
                }
                val extra = ByteArray(extraLength); input.readFully(extra); checkExtra(extra)
                input.seek(input.filePointer + commentLength)
                val nextCentral = input.filePointer
                spans += checkLocal(input, offset, centralOffset, flags, method, crc, compressed, bytes, rawName)
                input.seek(nextCentral)
                members += ArchiveMember(index, path, name, directory, bytes, compressed, crc, method, offset)
            }
            require(input.filePointer == eocdOffset) { "ZIP 目录条数与目录长度不一致" }
            var previousEnd = 0L
            spans.sortedBy { it.first }.forEach { (start, end) ->
                require(start >= previousEnd) { "ZIP 条目数据重叠，已拒绝处理" }
                previousEnd = end
            }
            checkCancelled()
            ArchiveCatalog(encoding, file.length(), members)
        }
    }

    private fun checkLocal(input: RandomAccessFile, offset: Long, central: Long, flags: Int, method: Int,
        crc: Long, compressed: Long, bytes: Long, rawName: ByteArray): Pair<Long, Long> {
        require(offset >= 0 && offset <= central - 30) { "ZIP 本地条目超出数据区" }
        input.seek(offset)
        val local = ByteArray(30); input.readFully(local)
        require(u32(local, 0) == 0x04034b50L && u16(local, 6) == flags && u16(local, 8) == method) { "ZIP 本地条目与目录不一致" }
        val nameLength = u16(local, 26)
        val extraLength = u16(local, 28)
        require(nameLength == rawName.size && offset + 30 + nameLength + extraLength <= central) { "ZIP 本地文件名或扩展区不正确" }
        val localName = ByteArray(nameLength); input.readFully(localName)
        require(rawName.contentEquals(localName)) { "ZIP 本地路径与中央目录不同" }
        val extra = ByteArray(extraLength); input.readFully(extra); checkExtra(extra)
        val dataStart = input.filePointer
        require(compressed <= central - dataStart) { "ZIP 条目数据不完整" }
        var end = dataStart + compressed
        if (flags and 8 == 0) {
            require(u32(local, 14) == crc && u32(local, 18) == compressed && u32(local, 22) == bytes) { "ZIP 本地大小或校验值不一致" }
        } else {
            require(end <= central - 12) { "ZIP 数据描述符不完整" }
            input.seek(end)
            val descriptor = ByteArray(minOf(16L, central - end).toInt()); input.readFully(descriptor)
            val signed = descriptor.size >= 16 && u32(descriptor, 0) == 0x08074b50L &&
                u32(descriptor, 4) == crc && u32(descriptor, 8) == compressed && u32(descriptor, 12) == bytes
            val unsigned = u32(descriptor, 0) == crc && u32(descriptor, 4) == compressed && u32(descriptor, 8) == bytes
            require(signed || unsigned) { "ZIP 数据描述符与中央目录不一致" }
            end += if (signed) 16 else 12
        }
        return offset to end
    }

    private fun checkExtra(extra: ByteArray) {
        var position = 0
        while (position < extra.size) {
            require(position <= extra.size - 4) { "ZIP 扩展字段不完整" }
            val kind = u16(extra, position)
            val size = u16(extra, position + 2)
            require(kind != 1 && kind != 0x9901) { "暂不支持 ZIP64 或 AES 加密 ZIP" }
            require(kind != 0x000d && kind != 0x756e) { "ZIP 含 Unix 链接或特殊文件扩展，暂不支持" }
            position += 4
            require(size <= extra.size - position) { "ZIP 扩展字段长度不正确" }
            position += size
        }
    }

    fun selection(catalog: ArchiveCatalog, indices: Set<Int>): ArchiveSelection {
        require(indices.isNotEmpty()) { "请至少选择一个条目" }
        require(indices.all { it in catalog.members.indices }) { "选择的条目已变化，请重新选择" }
        val directories = indices.map { catalog.members[it] }.filter { it.directory }.map { it.path + "/" }
        return ArchiveSelection(catalog.members.filter { member -> member.index in indices || directories.any(member.path::startsWith) })
    }

    /** Removing one child also removes selected ancestor markers; siblings stay selected. */
    fun unselect(catalog: ArchiveCatalog, selected: Set<Int>, removed: Set<Int>): Set<Int> {
        require((selected + removed).all { it in catalog.members.indices }) { "选择的条目已变化，请重新选择" }
        val removedPaths = removed.map { catalog.members[it].path }
        return selected.filterTo(HashSet()) { index ->
            val member = catalog.members[index]
            index !in removed && (!member.directory || removedPaths.none { it.startsWith(member.path + "/") })
        }
    }

    /** Direct children, including directories omitted by the ZIP writer; search spans all paths. */
    fun browse(catalog: ArchiveCatalog, folder: String = "", query: String = ""): List<ArchiveBrowseItem> {
        if (query.isNotBlank()) return catalog.members.filter { it.path.contains(query, ignoreCase = true) }.map { member ->
            val descendants = if (member.directory) catalog.members.filter { it.path == member.path || it.path.startsWith(member.path + "/") } else listOf(member)
            ArchiveBrowseItem(member.path, member.path, member.directory, descendants.map { it.index }.toSet(), descendants.sumOf { it.bytes })
        }.sortedWith(compareByDescending<ArchiveBrowseItem> { it.directory }.thenBy { key(it.path) })
        val prefix = if (folder.isEmpty()) "" else "$folder/"
        val groups = catalog.members.filter { it.path.startsWith(prefix) && it.path.length > prefix.length }
            .groupBy { it.path.removePrefix(prefix).substringBefore('/') }
        return groups.map { (label, entries) ->
            val path = prefix + label
            ArchiveBrowseItem(path, label, entries.any { it.directory || it.path != path }, entries.map { it.index }.toSet(), entries.sumOf { it.bytes })
        }.sortedWith(compareByDescending<ArchiveBrowseItem> { it.directory }.thenBy { key(it.label) })
    }

    /** Owns the opened input streams, never the destination stream. Empty files are valid. */
    fun compress(inputs: List<ArchiveInput>, output: OutputStream, checkCancelled: () -> Unit = {}, onBytes: (Long) -> Unit = {}): ArchiveSummary {
        val names = uniqueFileNames(inputs.map { it.name })
        require(inputs.all { it.knownBytes == null || it.knownBytes in 0..MAX_ENTRY_BYTES }) { "单个输入文件最多 128 MiB" }
        require(inputs.sumOf { it.knownBytes ?: 0L } <= MAX_TOTAL_BYTES) { "输入文件合计最多 512 MiB" }
        var total = 0L
        val bounded = BoundedOutput(output, MAX_ARCHIVE_BYTES, checkCancelled)
        ZipOutputStream(bounded, Charsets.UTF_8).use { zip ->
            inputs.forEachIndexed { index, source ->
                checkCancelled()
                zip.putNextEntry(ZipEntry(names[index]))
                val before = total
                val copied = source.open().use { input ->
                    copy(input, zip, minOf(MAX_ENTRY_BYTES, MAX_TOTAL_BYTES - before), checkCancelled = checkCancelled,
                        onBytes = { onBytes(before + it) })
                }
                total += copied
                zip.closeEntry()
            }
            checkCancelled()
        }
        checkCancelled()
        return ArchiveSummary(inputs.size, 0, total)
    }

    /** Selected paths retain their hierarchy; output names are UTF-8 and input stays read-only. */
    fun repack(source: File, catalog: ArchiveCatalog, indices: Set<Int>, output: OutputStream,
        checkCancelled: () -> Unit = {}, onBytes: (Long) -> Unit = {}): ArchiveSummary {
        require(source.length() == catalog.archiveBytes) { "ZIP 缓存已变化，请重新打开" }
        val chosen = selection(catalog, indices)
        var total = 0L
        ZipFile(source, catalog.encoding.charset).use { original ->
            ZipOutputStream(BoundedOutput(output, MAX_ARCHIVE_BYTES, checkCancelled), Charsets.UTF_8).use { zip ->
                chosen.members.forEach { member ->
                    checkCancelled()
                    zip.putNextEntry(ZipEntry(member.path + if (member.directory) "/" else ""))
                    if (!member.directory) {
                        val entry = original.getEntry(member.storedName) ?: error("ZIP 条目已丢失")
                        val before = total
                        total += original.getInputStream(entry).use { input ->
                            copy(input, zip, member.bytes, member.bytes, member.crc, checkCancelled) { onBytes(before + it) }
                        }
                    }
                    zip.closeEntry()
                }
                checkCancelled()
            }
        }
        checkCancelled()
        return ArchiveSummary(chosen.fileCount, chosen.directoryCount, total)
    }

    /** Extract only into a newly-created, empty app cache directory. Never follows symlinks. */
    fun extract(source: File, catalog: ArchiveCatalog, indices: Set<Int>, root: File,
        checkCancelled: () -> Unit = {}, onBytes: (Long) -> Unit = {}): List<ArchiveExtractedMember> {
        require(root.isDirectory && !Files.isSymbolicLink(root.toPath()) && root.canonicalFile == root.absoluteFile && root.list().orEmpty().isEmpty()) {
            "解压暂存目录必须是新的空目录"
        }
        require(source.length() == catalog.archiveBytes) { "ZIP 缓存已变化，请重新打开" }
        val chosen = selection(catalog, indices)
        val results = ArrayList<ArchiveExtractedMember>(chosen.members.size)
        var total = 0L
        ZipFile(source, catalog.encoding.charset).use { original ->
            chosen.members.forEach { member ->
                checkCancelled()
                val target = safeTarget(root, member.path, member.directory)
                if (!member.directory) {
                    val entry = original.getEntry(member.storedName) ?: error("ZIP 条目已丢失")
                    val before = total
                    total += Files.newOutputStream(target.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { output ->
                        original.getInputStream(entry).use { input ->
                            copy(input, output, member.bytes, member.bytes, member.crc, checkCancelled) { onBytes(before + it) }
                        }
                    }
                }
                results += ArchiveExtractedMember(member.path, target, member.directory, member.bytes, member.crc)
            }
        }
        checkCancelled()
        return results
    }

    private fun safeTarget(root: File, path: String, directory: Boolean): File {
        val parts = checkedPath(path + if (directory) "/" else "", directory).split('/')
        var parent = root
        parts.forEachIndexed { index, part ->
            val current = File(parent, part)
            val folder = index < parts.lastIndex || directory
            require(!Files.isSymbolicLink(current.toPath()) && current.canonicalFile.path.startsWith(root.path + File.separator)) { "解压路径超出暂存目录" }
            if (folder) {
                if (!Files.exists(current.toPath(), LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(current.toPath())
                require(current.isDirectory && !Files.isSymbolicLink(current.toPath())) { "解压路径与已有文件冲突" }
            } else require(!Files.exists(current.toPath(), LinkOption.NOFOLLOW_LINKS)) { "解压文件已存在，未覆盖" }
            parent = current
        }
        return parent
    }

    /** Bounded actual bytes + optional CRC/length verification; leaves both streams open. */
    fun copy(input: InputStream, output: OutputStream, limit: Long, expectedBytes: Long? = null, expectedCrc: Long? = null,
        checkCancelled: () -> Unit = {}, onBytes: (Long) -> Unit = {}): Long {
        require(limit in 0..MAX_TOTAL_BYTES) { "文件大小预算无效" }
        require(expectedBytes == null || expectedBytes in 0..limit) { "ZIP 条目超过实际大小预算" }
        val buffer = ByteArray(BUFFER_BYTES)
        val crc = CRC32()
        var copied = 0L
        while (true) {
            checkCancelled()
            var size = input.read(buffer)
            if (size < 0) break
            if (size == 0) {
                checkCancelled()
                val next = input.read()
                if (next < 0) break
                buffer[0] = next.toByte(); size = 1
            }
            checkCancelled()
            require(copied <= limit - size && (expectedBytes == null || copied <= expectedBytes - size)) { "实际解压数据超过声明或安全上限，已停止" }
            output.write(buffer, 0, size)
            crc.update(buffer, 0, size); copied += size; onBytes(copied)
        }
        checkCancelled()
        require(expectedBytes == null || copied == expectedBytes) { "ZIP 条目不完整：实际大小与目录不一致" }
        require(expectedCrc == null || crc.value == expectedCrc) { "ZIP 条目 CRC 校验失败，未交付损坏结果" }
        return copied
    }

    private class BoundedOutput(private val target: OutputStream, private val limit: Long, private val check: () -> Unit) : FilterOutputStream(target) {
        private var bytes = 0L
        override fun write(value: Int) {
            check(); require(bytes < limit) { "输出 ZIP 超过 256 MiB，请分批处理" }
            target.write(value); bytes++
        }
        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            check(); require(length >= 0 && bytes <= limit - length) { "输出 ZIP 超过 256 MiB，请分批处理" }
            target.write(buffer, offset, length); bytes += length
        }
        override fun close() { flush() } // ZipOutputStream owns its wrapper, not the caller's stream.
    }

    private fun decode(raw: ByteArray, charset: Charset): String = try {
        charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString()
    } catch (failure: java.nio.charset.CharacterCodingException) {
        throw IllegalArgumentException("ZIP 文件名编码不正确；旧中文压缩包可切换 GB18030 后重新打开", failure)
    }
    private fun key(path: String): String = Normalizer.normalize(path, Normalizer.Form.NFC).lowercase(Locale.ROOT)
    private fun u16(bytes: ByteArray, offset: Int): Int = (bytes[offset].toInt() and 255) or ((bytes[offset + 1].toInt() and 255) shl 8)
    private fun u32(bytes: ByteArray, offset: Int): Long = u16(bytes, offset).toLong() or (u16(bytes, offset + 2).toLong() shl 16)
}
