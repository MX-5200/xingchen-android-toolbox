package app.xingchen.toolbox.features

/** Bounded, plain-text diagnostics. Values entered by users are not deliberately collected. */
internal object CrashReportCodec {
    const val MAX_REPORT_CHARS = 48_000
    // Look past the output boundary before redacting, so truncation cannot expose part of a secret.
    private const val MAX_INPUT_CHARS = MAX_REPORT_CHARS + 4096
    private val headers = Regex("""(?i)\b(?:authorization|proxy-authorization|cookie|set-cookie)\b["']?\s*[:=]\s*""")
    private val credentials = Regex("""(?i)\b(?:password|passwd|pwd|(?:(?:access|refresh|id)[_ -]?)?token|secret|client[_ -]?secret|session(?:[_ -]?(?:id|token))?|api[_ -]?key)\b["']?\s*[:=]\s*""")
    private val authSchemes = Regex("""(?i)\b(?:Bearer|Basic)\s+""")
    private val links = Regex("""(?i)https?://[^\s<>]++""")
    private val uriPaths = Regex("""(?i)\b(?:file|content)://[^\r\n]*""")
    // Paths can contain spaces. Drop the rest of their line rather than leave a private filename.
    private val unixPaths = Regex("""(?<![\p{L}\p{N}._/\\])/[^\s/\\<>:"'|?*][^\r\n]*""")
    private val windowsPaths = Regex("""(?i)(?:\b[A-Z]:[\\/]|\\\\[^\s\\]+\\)[^\r\n]*""")
    private val uuids = Regex("""(?i)(?<![A-Za-z0-9])[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}(?![A-Za-z0-9])""")
    private val hexIds = Regex("""(?i)(?<![A-Za-z0-9])[a-f0-9]{32,}+(?![A-Za-z0-9])""")
    private val jwtIds = Regex("""\beyJ[A-Za-z0-9_-]++\.[A-Za-z0-9_-]++(?:\.[A-Za-z0-9_-]++)?""")
    private val longIds = Regex("""(?<![A-Za-z0-9])[A-Za-z0-9_+/=-]{48,}+(?![A-Za-z0-9])""")

    fun sanitize(input: String): String {
        var clean = redactValues(input.take(MAX_INPUT_CHARS), headers, header = true)
        clean = redactValues(clean, credentials)
        clean = redactValues(clean, authSchemes, authScheme = true)
        return clean.replace(links, "[链接已隐藏]")
            .let(::redactEmails)
            .replace(uriPaths, "[文件路径已隐藏]")
            .replace(windowsPaths, "[文件路径已隐藏]")
            .replace(unixPaths, "[文件路径已隐藏]")
            .replace(uuids, "[长标识已隐藏]")
            .replace(hexIds, "[长标识已隐藏]")
            .replace(jwtIds, "[长标识已隐藏]")
            .replace(longIds, "[长标识已隐藏]")
            .take(MAX_REPORT_CHARS)
    }

    private fun redactEmails(input: String): String {
        if ('@' !in input) return input
        val localStarts = IntArray(input.length) { -1 }
        val domainEnds = IntArray(input.length) { -1 }

        var index = 0
        var runStart = -1
        while (index < input.length) {
            val codePoint = Character.codePointAt(input, index)
            val width = Character.charCount(codePoint)
            if (isEmailLocal(codePoint)) {
                if (runStart < 0) runStart = index
                repeat(width) { localStarts[index + it] = runStart }
            } else runStart = -1
            index += width
        }

        index = input.length
        var runEnd = -1
        while (index > 0) {
            val codePoint = Character.codePointBefore(input, index)
            val width = Character.charCount(codePoint)
            val start = index - width
            if (isEmailDomain(codePoint)) {
                if (runEnd < 0) runEnd = index
                for (position in start until index) domainEnds[position] = runEnd
            } else runEnd = -1
            index = start
        }

        val output = StringBuilder(input.length)
        var cursor = 0
        var pendingStart = -1
        var pendingEnd = -1
        for (at in input.indices) {
            if (input[at] != '@' || at == 0 || at + 1 >= input.length) continue
            val start = localStarts[at - 1]
            val end = domainEnds[at + 1]
            if (start < 0 || end <= at + 1) continue
            if (pendingStart < 0) {
                pendingStart = start
                pendingEnd = end
            } else if (start <= pendingEnd) {
                pendingEnd = maxOf(pendingEnd, end)
            } else {
                output.append(input, cursor, pendingStart).append("[邮箱已隐藏]")
                cursor = pendingEnd
                pendingStart = start
                pendingEnd = end
            }
        }
        if (pendingStart < 0) return input
        return output.append(input, cursor, pendingStart).append("[邮箱已隐藏]")
            .append(input, pendingEnd, input.length).toString()
    }

    private fun isEmailLocal(codePoint: Int): Boolean = isEmailLetterOrNumber(codePoint) ||
        codePoint <= Char.MAX_VALUE.code && codePoint.toChar() in ".!#$%&'*+/=?^_`{|}~-"

    private fun isEmailDomain(codePoint: Int): Boolean = isEmailLetterOrNumber(codePoint) ||
        codePoint == '.'.code || codePoint == '-'.code

    private fun isEmailLetterOrNumber(codePoint: Int): Boolean = when (Character.getType(codePoint)) {
        Character.UPPERCASE_LETTER.toInt(), Character.LOWERCASE_LETTER.toInt(), Character.TITLECASE_LETTER.toInt(),
        Character.MODIFIER_LETTER.toInt(), Character.OTHER_LETTER.toInt(), Character.DECIMAL_DIGIT_NUMBER.toInt(),
        Character.LETTER_NUMBER.toInt(), Character.OTHER_NUMBER.toInt() -> true
        else -> false
    }

    private fun redactValues(input: String, pattern: Regex, header: Boolean = false, authScheme: Boolean = false): String {
        val result = StringBuilder(input.length)
        var cursor = 0
        while (cursor < input.length) {
            val match = pattern.find(input, cursor) ?: break
            val start = match.range.last + 1
            // A quoted replacement stays idempotent when a stored report is sanitized again.
            result.append(input, cursor, start).append("\"[已隐藏]\"")
            var end = start
            val quote = input.getOrNull(start)
            if (quote == '"' || quote == '\'') {
                end++
                while (end < input.length) {
                    val char = input[end++]
                    if (char == '\\' && end < input.length) end++
                    else if (char == quote) break
                }
            } else if (authScheme) {
                while (end < input.length && !input[end].isWhitespace() && input[end] !in ",;)]}>\"'") end++
            }
            if (header || (!authScheme && end == start)) {
                while (end < input.length && input[end] != '\r' && input[end] != '\n') end++
                // HTTP header folding must not leave subsequent Cookie or Authorization values.
                if (header) {
                    while (end < input.length) {
                        var next = end
                        if (input.getOrNull(next) == '\r') next++
                        if (input.getOrNull(next) == '\n') next++
                        if (input.getOrNull(next) != ' ' && input.getOrNull(next) != '\t') break
                        end = next
                        while (end < input.length && input[end] != '\r' && input[end] != '\n') end++
                    }
                }
            }
            cursor = end
        }
        return result.append(input, cursor, input.length).toString()
    }

    fun throwable(error: Throwable): String = runCatching {
        val result = StringBuilder()
        fun append(text: String) {
            if (result.length < MAX_INPUT_CHARS) result.append(text, 0, minOf(text.length, MAX_INPUT_CHARS - result.length))
        }
        var cause: Throwable? = error
        val visited = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
        repeat(8) {
            val current = cause ?: return@repeat
            if (!visited.add(current)) { cause = null; return@repeat }
            if (it > 0) append("Caused by: ")
            append(current.javaClass.name)
            append(": ")
            append(sanitize(runCatching { current.message }.getOrNull().orEmpty()).take(1800))
            append("\n")
            runCatching { current.stackTrace }.getOrDefault(emptyArray()).take(70).forEach { frame ->
                append("    at ")
                append(frame.toString())
                append("\n")
            }
            cause = runCatching { current.cause }.getOrNull()
        }
        sanitize(result.toString())
    }.getOrDefault("异常详情暂不可读取。")
}
