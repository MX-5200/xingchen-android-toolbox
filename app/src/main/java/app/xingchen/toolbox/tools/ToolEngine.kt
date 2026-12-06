package app.xingchen.toolbox.tools

import org.json.JSONArray
import org.json.JSONTokener
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.UUID
import kotlin.math.floor
import kotlin.math.roundToInt

/** Pure-JVM implementations for the offline toolbox. */
object ToolEngine {
    private const val MAX_TEXT = 100_000
    private const val MAX_EXPRESSION = 512
    private val secureRandom = SecureRandom()
    private val utf8 = StandardCharsets.UTF_8

    fun run(toolId: String, actionId: String, inputs: Map<String, String>): ToolResult {
        val spec = ToolCatalog.find(toolId) ?: throw IllegalArgumentException("未知工具：$toolId")
        requireUser(spec.actions.any { it.id == actionId }) { "此工具不支持该操作" }
        inputs.values.forEach { requireUser(it.length <= MAX_TEXT) { "输入过长（最多 $MAX_TEXT 个字符）" } }
        return when (toolId) {
            "calculator" -> calculator(actionId, inputs)
            "percentage" -> percentage(actionId, inputs)
            "discount" -> discount(inputs)
            "rmb" -> rmb(inputs)
            "length" -> convert(actionId, inputs, mapOf("米" to 1.0, "千米" to 1000.0, "厘米" to .01, "毫米" to .001, "微米" to .000001, "英寸" to .0254, "英尺" to .3048, "码" to .9144, "英里" to 1609.344, "海里" to 1852.0), "长度")
            "mass" -> convert(actionId, inputs, mapOf("吨" to 1000.0, "千克" to 1.0, "克" to .001, "毫克" to .000001, "市斤" to .5, "市两" to .05, "磅" to .45359237, "盎司" to .028349523125), "质量")
            "temperature" -> temperature(inputs)
            "area" -> convert(actionId, inputs, mapOf("平方毫米" to 1e-6, "平方厘米" to 1e-4, "平方米" to 1.0, "公顷" to 10000.0, "平方千米" to 1e6, "亩" to (2000.0 / 3.0), "平方英尺" to .09290304, "英亩" to 4046.8564224), "面积")
            "speed" -> convert(actionId, inputs, mapOf("米/秒" to 1.0, "千米/时" to (1.0 / 3.6), "英里/时" to .44704, "节" to (1852.0 / 3600.0)), "速度")
            "duration" -> convert(actionId, inputs, mapOf("毫秒" to .001, "秒" to 1.0, "分钟" to 60.0, "小时" to 3600.0, "天" to 86400.0, "周" to 604800.0), "时间")
            "text_stats" -> textStats(inputs)
            "dedup" -> dedup(inputs)
            "replace" -> replaceText(inputs)
            "sort" -> sortText(inputs)
            "case" -> caseText(inputs)
            "base64" -> base64(actionId, inputs)
            "url" -> url(actionId, inputs)
            "json" -> json(actionId, inputs)
            "unicode" -> unicode(actionId, inputs)
            "hash" -> hash(inputs)
            "uuid" -> uuid(inputs)
            "password" -> password(inputs)
            "radix" -> radix(inputs)
            "color" -> color(actionId, inputs)
            "timestamp" -> timestamp(actionId, inputs)
            "date_diff" -> dateDiff(inputs)
            "random" -> randomIntegers(inputs)
            "decision" -> decision(inputs)
            else -> ExtendedToolEngine.run(toolId, actionId, inputs)
        }
    }

    private inline fun requireUser(condition: Boolean, message: () -> String) {
        if (!condition) throw IllegalArgumentException(message())
    }

    private fun input(inputs: Map<String, String>, key: String): String = inputs[key] ?: ""
    private fun required(inputs: Map<String, String>, key: String, label: String = key): String {
        val value = input(inputs, key).trim()
        requireUser(value.isNotEmpty()) { "请填写「$label」" }
        return value
    }

    private fun decimal(inputs: Map<String, String>, key: String, label: String = key): Double {
        val raw = required(inputs, key, label)
        val value = raw.toDoubleOrNull()
        requireUser(value != null && value.isFinite()) { "「$label」必须是有效的有限数字" }
        return value!!
    }

    private fun format(value: Double): String {
        requireUser(value.isFinite()) { "计算结果超出有限数字范围" }
        if (value == 0.0) return "0"
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
    }

    private fun calculator(actionId: String, inputs: Map<String, String>): ToolResult {
        requireUser(actionId == "calculate") { "无效操作" }
        val expression = required(inputs, "expression", "算式")
        requireUser(expression.length <= MAX_EXPRESSION) { "算式过长（最多 $MAX_EXPRESSION 个字符）" }
        val result = ExpressionParser(expression).parse()
        return ToolResult("计算结果", format(result))
    }

    /** Recursive-descent parser; no eval, bounded input/depth, decimal arithmetic. */
    private class ExpressionParser(private val source: String) {
        private var pos = 0
        private var depth = 0
        private fun skipSpace() { while (pos < source.length && source[pos].isWhitespace()) pos++ }
        private fun fail(): Nothing = throw IllegalArgumentException("算式格式错误：请检查数字、括号和运算符")
        fun parse(): BigDecimal {
            val value = expression()
            skipSpace()
            if (pos != source.length) fail()
            return value
        }
        private fun expression(): BigDecimal {
            var v = term()
            while (true) {
                skipSpace()
                if (pos >= source.length || (source[pos] != '+' && source[pos] != '-')) return v
                val op = source[pos++]
                val rhs = term()
                v = if (op == '+') v.add(rhs) else v.subtract(rhs)
            }
        }
        private fun term(): BigDecimal {
            var v = unary()
            while (true) {
                skipSpace()
                if (pos >= source.length || (source[pos] != '*' && source[pos] != '/' && source[pos] != '×' && source[pos] != '÷')) return v
                val op = source[pos++]
                val rhs = unary()
                if ((op == '/' || op == '÷') && rhs.signum() == 0) throw IllegalArgumentException("不能除以零")
                v = try {
                    when (op) {
                        '*', '×' -> v.multiply(rhs)
                        else -> v.divide(rhs, java.math.MathContext.DECIMAL128)
                    }
                } catch (_: ArithmeticException) { throw IllegalArgumentException("算式结果超出可计算范围") }
            }
        }
        private fun unary(): BigDecimal {
            skipSpace()
            if (pos < source.length && (source[pos] == '+' || source[pos] == '-')) {
                val neg = source[pos++] == '-'
                val v = unary()
                return if (neg) v.negate() else v
            }
            return primary()
        }
        private fun primary(): BigDecimal {
            skipSpace()
            if (pos >= source.length) fail()
            if (source[pos] == '(') {
                depth++
                if (depth > 64) throw IllegalArgumentException("括号嵌套过深（最多 64 层）")
                pos++
                val v = expression()
                skipSpace()
                if (pos >= source.length || source[pos++] != ')') fail()
                depth--
                return v
            }
            val start = pos
            var dot = false
            var digits = 0
            while (pos < source.length) {
                val ch = source[pos]
                when {
                    ch in '0'..'9' -> { digits++; pos++ }
                    ch == '.' && !dot -> { dot = true; pos++ }
                    else -> break
                }
            }
            if (digits == 0) fail()
            return try { BigDecimal(source.substring(start, pos)) }
            catch (_: NumberFormatException) { fail() }
        }
    }

    private fun format(value: BigDecimal): String = value.stripTrailingZeros().toPlainString()

    private fun percentage(actionId: String, inputs: Map<String, String>): ToolResult {
        return when (actionId) {
            "percent_of" -> {
                val amount = decimal(inputs, "value", "数值")
                val percent = decimal(inputs, "part", "百分比")
                val result = amount * percent / 100.0
                ToolResult("百分比求值", format(result), listOf("计算" to "$amount × $percent%"))
            }
            "ratio" -> {
                val part = decimal(inputs, "part", "部分")
                val whole = decimal(inputs, "whole", "整体")
                requireUser(whole != 0.0) { "整体不能为零" }
                ToolResult("占比", "${format(part / whole * 100.0)}%", listOf("部分" to format(part), "整体" to format(whole)))
            }
            "change" -> {
                val newValue = decimal(inputs, "part", "新值")
                val oldValue = decimal(inputs, "whole", "原值")
                requireUser(oldValue != 0.0) { "原值不能为零，无法计算变化率" }
                val change = (newValue - oldValue) / oldValue * 100.0
                ToolResult("变化率", "${format(change)}%", listOf("变化" to if (change > 0) "上升" else if (change < 0) "下降" else "不变"))
            }
            else -> throw IllegalArgumentException("无效的百分比操作")
        }
    }

    private fun discount(inputs: Map<String, String>): ToolResult {
        val price = decimal(inputs, "price", "原价")
        val percent = decimal(inputs, "discount", "折扣（原价百分比）")
        requireUser(price >= 0.0) { "原价不能为负数" }
        requireUser(percent in 0.0..100.0) { "折扣百分比应在 0 到 100 之间" }
        val final = BigDecimal.valueOf(price).multiply(BigDecimal.valueOf(percent))
            .divide(BigDecimal("100"), 2, RoundingMode.HALF_UP)
        return ToolResult("折后价格", final.toPlainString(), listOf("折扣" to "${format(percent / 10)} 折", "优惠金额" to BigDecimal.valueOf(price).subtract(final).setScale(2, RoundingMode.HALF_UP).toPlainString()))
    }

    private fun rmb(inputs: Map<String, String>): ToolResult {
        val raw = required(inputs, "amount", "金额")
        val parsed = try { BigDecimal(raw) }
        catch (_: NumberFormatException) { throw IllegalArgumentException("金额格式无效") }
        requireUser(parsed.scale() in -32..1_000) { "金额指数或小数位数超出支持范围" }
        requireUser(parsed.precision().toLong() - parsed.scale().toLong() <= 15L) { "金额超出支持范围（±999999999999999.999 元）" }
        val amount = try { parsed.setScale(3, RoundingMode.HALF_UP) }
        catch (_: ArithmeticException) { throw IllegalArgumentException("金额格式无效") }
        val limit = BigDecimal("999999999999999.999")
        requireUser(amount.abs() <= limit) { "金额超出支持范围（±999999999999999.999 元）" }
        val negative = amount.signum() < 0
        val abs = amount.abs()
        val integer = abs.setScale(0, RoundingMode.DOWN).toBigInteger()
        val fraction = abs.subtract(BigDecimal(integer)).movePointRight(3).toInt()
        val digits = "零壹贰叁肆伍陆柒捌玖"
        val integerText = chineseInteger(integer, digits)
        val jiao = fraction / 100
        val fen = fraction / 10 % 10
        val li = fraction % 10
        val fractionText = buildString {
            if (integer > BigInteger.ZERO && jiao == 0 && (fen != 0 || li != 0)) append('零')
            if (jiao != 0) append(digits[jiao]).append('角')
            if (fen != 0) append(digits[fen]).append('分')
            if (jiao != 0 && fen == 0 && li != 0) append('零')
            if (li != 0) append(digits[li]).append('厘')
        }
        val result = buildString {
            if (negative && abs.signum() != 0) append('负')
            append(integerText).append('元')
            if (fractionText.isEmpty()) append("整") else append(fractionText)
        }
        return ToolResult("人民币大写", result, listOf("原金额" to amount.toPlainString()))
    }

    private fun chineseInteger(number: BigInteger, digits: String): String {
        if (number == BigInteger.ZERO) return "零"
        val small = arrayOf("", "拾", "佰", "仟")
        val big = arrayOf("", "万", "亿", "万亿")
        var n = number
        val groups = mutableListOf<Int>()
        while (n > BigInteger.ZERO) {
            val qr = n.divideAndRemainder(BigInteger.valueOf(10_000))
            groups += qr[1].toInt()
            n = qr[0]
        }
        val out = StringBuilder()
        var pendingZero = false
        for (i in groups.indices.reversed()) {
            val group = groups[i]
            if (group == 0) {
                if (out.isNotEmpty()) pendingZero = true
                continue
            }
            if (out.isNotEmpty() && (pendingZero || group < 1000)) out.append('零')
            out.append(chineseGroup(group, digits, small)).append(big[i])
            pendingZero = false
        }
        return out.toString()
    }

    private fun chineseGroup(value: Int, digits: String, units: Array<String>): String {
        var n = value
        val chars = StringBuilder()
        var zeroPending = false
        for (position in 3 downTo 0) {
            val divisor = intArrayOf(1000, 100, 10, 1)[3 - position]
            val d = n / divisor % 10
            if (d == 0) { if (chars.isNotEmpty() && n % divisor != 0) zeroPending = true; continue }
            if (zeroPending) chars.append('零')
            chars.append(digits[d])
            chars.append(units[position])
            zeroPending = false
        }
        return chars.toString()
    }

    private fun convert(actionId: String, inputs: Map<String, String>, factors: Map<String, Double>, label: String): ToolResult {
        requireUser(actionId == "convert") { "无效操作" }
        val value = decimal(inputs, "value", "数值")
        val from = required(inputs, "from", "原单位")
        val to = required(inputs, "to", "目标单位")
        requireUser(from in factors && to in factors) { "不支持的${label}单位" }
        val result = value * factors.getValue(from) / factors.getValue(to)
        return ToolResult("${label}换算", format(result), listOf("原值" to "$value $from", "换算为" to to))
    }

    private fun temperature(inputs: Map<String, String>): ToolResult {
        val value = decimal(inputs, "value", "数值")
        val from = required(inputs, "from", "原单位")
        val to = required(inputs, "to", "目标单位")
        val celsius = when (from) {
            "摄氏度" -> value
            "华氏度" -> (value - 32.0) * 5.0 / 9.0
            "开尔文" -> value - 273.15
            else -> throw IllegalArgumentException("不支持的温度单位")
        }
        requireUser(celsius >= -273.15) { "温度不能低于绝对零度" }
        val result = when (to) {
            "摄氏度" -> celsius
            "华氏度" -> celsius * 9.0 / 5.0 + 32.0
            "开尔文" -> celsius + 273.15
            else -> throw IllegalArgumentException("不支持的温度单位")
        }
        return ToolResult("温度换算", "${format(result)} $to", listOf("原值" to "$value $from", "摄氏度" to "${format(celsius)} °C"))
    }

    private fun textStats(inputs: Map<String, String>): ToolResult {
        val text = input(inputs, "text")
        val points = text.codePointCount(0, text.length)
        val nonWhitespace = text.codePoints().filter { !Character.isWhitespace(it) }.count()
        val lines = if (text.isEmpty()) 0 else text.split('\n').size
        val words = Regex("\\S+").findAll(text).count()
        return ToolResult("文本统计", "$points 个 Unicode 字符", listOf("字符（UTF-16 单元）" to text.length.toString(), "非空白字符" to nonWhitespace.toString(), "词 / 片段" to words.toString(), "行数" to lines.toString(), "UTF-8 字节" to text.toByteArray(utf8).size.toString()))
    }

    private fun lines(text: String): List<String> = text.split('\n').map { if (it.endsWith('\r')) it.dropLast(1) else it }
    private fun yes(inputs: Map<String, String>, key: String, default: String = "否"): Boolean = (inputs[key] ?: default) == "是"

    private fun dedup(inputs: Map<String, String>): ToolResult {
        val source = lines(input(inputs, "text"))
        val keepEmpty = yes(inputs, "keepEmpty")
        val filtered = if (keepEmpty) source else source.filter { it.isNotEmpty() }
        val ordered = if (yes(inputs, "preserveOrder", "是")) filtered.distinct() else filtered.distinct().sorted()
        return ToolResult("去重结果", ordered.joinToString("\n"), listOf("原行数" to source.size.toString(), "结果行数" to ordered.size.toString()))
    }

    private fun replaceText(inputs: Map<String, String>): ToolResult {
        val text = input(inputs, "text")
        val find = input(inputs, "find")
        requireUser(find.isNotEmpty()) { "请填写非空的「查找内容」" }
        val replacement = input(inputs, "replacement")
        val ignore = yes(inputs, "ignoreCase")
        var matches = 0L
        var cursor = 0
        while (cursor <= text.length - find.length) {
            val found = text.indexOf(find, cursor, ignoreCase = ignore)
            if (found < 0) break
            matches++
            cursor = found + find.length
        }
        val outputLength = text.length.toLong() + matches * (replacement.length.toLong() - find.length.toLong())
        requireUser(outputLength >= 0L && outputLength <= 600_000L) { "替换结果过长（最多 600000 个 UTF-16 单元）" }
        val result = text.replace(find, replacement, ignoreCase = ignore)
        return ToolResult("替换结果", result, listOf("替换次数" to matches.toString()))
    }

    private fun sortText(inputs: Map<String, String>): ToolResult {
        var items = lines(input(inputs, "text"))
        if (!yes(inputs, "keepEmpty")) items = items.filter { it.isNotEmpty() }
        items = items.sorted()
        if (input(inputs, "order") == "降序") items = items.reversed()
        else requireUser(input(inputs, "order").ifBlank { "升序" } == "升序") { "排序方式应为升序或降序" }
        return ToolResult("排序结果", items.joinToString("\n"), listOf("行数" to items.size.toString()))
    }

    private fun caseText(inputs: Map<String, String>): ToolResult {
        val text = input(inputs, "text")
        val mode = input(inputs, "mode").ifBlank { "大写" }
        val result = when (mode) {
            "大写" -> text.uppercase(Locale.ROOT)
            "小写" -> text.lowercase(Locale.ROOT)
            "标题式" -> Regex("\\S+").replace(text) { match ->
                match.value.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
            }
            "驼峰", "蛇形" -> {
                val words = text.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
                    .split(Regex("[^\\p{L}\\p{N}]+" )).filter { it.isNotEmpty() }
                if (mode == "蛇形") words.joinToString("_") { it.lowercase(Locale.ROOT) }
                else words.firstOrNull()?.lowercase(Locale.ROOT).orEmpty() + words.drop(1).joinToString("") { it.lowercase(Locale.ROOT).replaceFirstChar { c -> c.titlecase(Locale.ROOT) } }
            }
            else -> throw IllegalArgumentException("不支持的转换方式")
        }
        return ToolResult("文本转换", result)
    }

    private fun base64(actionId: String, inputs: Map<String, String>): ToolResult {
        val text = input(inputs, "text")
        val result = when (actionId) {
            "encode" -> java.util.Base64.getEncoder().encodeToString(text.toByteArray(utf8))
            "decode" -> {
                val bytes = try { java.util.Base64.getDecoder().decode(text.filterNot(Char::isWhitespace)) }
                catch (_: IllegalArgumentException) { throw IllegalArgumentException("Base64 格式无效") }
                decodeUtf8(bytes, "Base64 内容不是有效 UTF-8")
            }
            else -> throw IllegalArgumentException("无效操作")
        }
        return ToolResult(if (actionId == "encode") "Base64 编码" else "Base64 解码", result)
    }

    private fun decodeUtf8(bytes: ByteArray, error: String): String = try {
        utf8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    } catch (_: Exception) { throw IllegalArgumentException(error) }

    private fun decodeUrl(text: String): String {
        val bytes = java.io.ByteArrayOutputStream(text.length)
        var i = 0
        while (i < text.length) {
            when (val c = text[i]) {
                '%' -> {
                    if (i + 2 >= text.length) throw IllegalArgumentException("URL 百分号转义不完整")
                    val hi = text[i + 1].digitToIntOrNull(16) ?: throw IllegalArgumentException("URL 百分号转义格式无效")
                    val lo = text[i + 2].digitToIntOrNull(16) ?: throw IllegalArgumentException("URL 百分号转义格式无效")
                    bytes.write((hi shl 4) or lo)
                    i += 3
                }
                '+' -> { bytes.write(' '.code); i++ }
                else -> {
                    val cp = text.codePointAt(i)
                    if (Character.isSurrogate(c) && cp == c.code) throw IllegalArgumentException("URL 文本包含无效 UTF-16 代理项")
                    bytes.write(String(Character.toChars(cp)).toByteArray(utf8))
                    i += Character.charCount(cp)
                }
            }
        }
        return decodeUtf8(bytes.toByteArray(), "URL 解码包含无效 UTF-8")
    }

    private fun url(actionId: String, inputs: Map<String, String>): ToolResult {
        val text = input(inputs, "text")
        val result = when (actionId) {
            "encode" -> try { URLEncoder.encode(text, "UTF-8") }
                catch (_: Exception) { throw IllegalArgumentException("URL 编码格式无效") }
            "decode" -> decodeUrl(text)
            else -> throw IllegalArgumentException("无效操作")
        }
        return ToolResult(if (actionId == "encode") "URL 编码" else "URL 解码", result)
    }

    private fun json(actionId: String, inputs: Map<String, String>): ToolResult {
        val text = required(inputs, "json", "JSON")
        try { StrictJsonParser(text).validate() }
        catch (_: IllegalArgumentException) { throw IllegalArgumentException("JSON 格式无效") }
        val value = try { JSONTokener(text).nextValue() } catch (_: Exception) { throw IllegalArgumentException("JSON 格式无效") }
        return when (actionId) {
            "validate" -> ToolResult("JSON 校验", "JSON 格式有效", listOf("顶层类型" to when (value) { is org.json.JSONObject -> "对象"; is JSONArray -> "数组"; else -> "标量" }))
            "pretty" -> ToolResult("JSON 美化", formatJson(text, 2))
            "minify" -> ToolResult("JSON 压缩", formatJson(text, 0))
            else -> throw IllegalArgumentException("无效操作")
        }
    }

    /** Strict RFC-8259 shape check before delegating object/array formatting to org.json. */
    private class StrictJsonParser(private val source: String) {
        private var p = 0
        private var depth = 0
        fun validate() {
            ws(); value(); ws()
            if (p != source.length) invalid()
        }
        private fun invalid(): Nothing = throw IllegalArgumentException("invalid JSON")
        private fun ws() { while (p < source.length && (source[p] == ' ' || source[p].code == 9 || source[p].code == 10 || source[p].code == 13)) p++ }
        private fun value() {
            ws()
            if (p >= source.length) invalid()
            when (source[p]) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                '-', in '0'..'9' -> number()
                else -> invalid()
            }
        }
        private inline fun nested(block: () -> Unit) {
            depth++
            if (depth > 128) invalid()
            block()
            depth--
        }
        private fun obj() = nested {
            p++; ws()
            if (take('}')) return@nested
            while (true) {
                ws(); if (p >= source.length || source[p] != '"') invalid()
                string(); ws(); expect(':'); value(); ws()
                if (take('}')) return@nested
                expect(',')
            }
        }
        private fun array() = nested {
            p++; ws()
            if (take(']')) return@nested
            while (true) {
                value(); ws()
                if (take(']')) return@nested
                expect(',')
            }
        }
        private fun string() {
            expect('"')
            while (p < source.length) {
                val c = source[p++]
                when {
                    c == '"' -> return
                    c.code == 92 -> {
                        if (p >= source.length) invalid()
                        val escaped = source[p++]
                        when {
                            escaped == '"' || escaped == '/' || escaped in "bfnrt" || escaped.code == 92 -> Unit
                            escaped == 'u' -> repeat(4) { if (p >= source.length || source[p++].digitToIntOrNull(16) == null) invalid() }
                            else -> invalid()
                        }
                    }
                    c.code < 0x20 -> invalid()
                }
            }
            invalid()
        }
        private fun number() {
            if (take('-') && p >= source.length) invalid()
            if (take('0')) {
                if (p < source.length && source[p] in '0'..'9') invalid()
            } else {
                if (p >= source.length || source[p] !in '1'..'9') invalid()
                while (p < source.length && source[p] in '0'..'9') p++
            }
            if (take('.')) {
                if (p >= source.length || source[p] !in '0'..'9') invalid()
                while (p < source.length && source[p] in '0'..'9') p++
            }
            if (p < source.length && source[p] in "eE") {
                p++; if (p < source.length && source[p] in "+-") p++
                if (p >= source.length || source[p] !in '0'..'9') invalid()
                while (p < source.length && source[p] in '0'..'9') p++
            }
        }
        private fun literal(value: String) {
            if (!source.startsWith(value, p)) invalid()
            p += value.length
        }
        private fun expect(c: Char) { if (!take(c)) invalid() }
        private fun take(c: Char): Boolean = if (p < source.length && source[p] == c) { p++; true } else false
    }

    private fun formatJson(source: String, indent: Int): String {
        val out = StringBuilder(source.length + 32)
        var i = 0
        var depth = 0
        fun newline() {
            if (indent > 0) out.append(10.toChar()).append(" ".repeat(depth * indent))
        }
        while (i < source.length) {
            val c = source[i]
            if (c.isWhitespace()) { i++; continue }
            when (c) {
                '"' -> {
                    val start = i++
                    var escaped = false
                    while (i < source.length) {
                        val ch = source[i++]
                        if (escaped) escaped = false
                        else if (ch.code == 92) escaped = true
                        else if (ch == '"') break
                    }
                    out.append(source, start, i)
                }
                '{', '[' -> {
                    out.append(c)
                    depth++
                    var look = i + 1
                    while (look < source.length && source[look].isWhitespace()) look++
                    val closing = if (c == '{') '}' else ']'
                    if (look < source.length && source[look] == closing) {
                        out.append(closing)
                        i = look + 1
                        depth--
                    } else {
                        i++
                        newline()
                    }
                }
                '}', ']' -> {
                    depth--
                    if (indent > 0) {
                        out.append(10.toChar()).append(" ".repeat(depth * indent))
                    }
                    out.append(c)
                    i++
                }
                ',' -> {
                    out.append(',')
                    i++
                    if (indent > 0) newline()
                }
                ':' -> {
                    out.append(if (indent > 0) ": " else ":")
                    i++
                }
                else -> { out.append(c); i++ }
            }
            requireUser(out.length <= 600_000) { "JSON 结果过长（最多 600000 个字符）" }
        }
        return out.toString()
    }

    private fun unicode(actionId: String, inputs: Map<String, String>): ToolResult {
        val text = input(inputs, "text")
        val result = when (actionId) {
            "encode" -> buildString {
                var i = 0
                while (i < text.length) {
                    val cp = text.codePointAt(i)
                    if (Character.isSurrogate(text[i]) && cp == text[i].code) {
                        throw IllegalArgumentException("文本含有不完整的 UTF-16 代理项")
                    }
                    for (unit in Character.toChars(cp)) append("\\u").append(unit.code.toString(16).uppercase(Locale.ROOT).padStart(4, '0'))
                    i += Character.charCount(cp)
                }
            }
            "decode" -> decodeUnicode(text)
            else -> throw IllegalArgumentException("无效操作")
        }
        return ToolResult(if (actionId == "encode") "Unicode 转义" else "Unicode 还原", result)
    }

    private fun decodeUnicode(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch != '\\') { out.append(ch); i++; continue }
            if (i + 1 >= text.length) throw IllegalArgumentException("Unicode 转义不完整")
            val escape = text[i + 1]
            when (escape) {
                'u' -> {
                    if (i + 6 > text.length) throw IllegalArgumentException("\\u 后需要 4 位十六进制数")
                    val hex = text.substring(i + 2, i + 6)
                    if (hex.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) throw IllegalArgumentException("Unicode 转义包含非十六进制字符")
                    val unit = hex.toInt(16)
                    out.append(unit.toChar()); i += 6
                }
                '\\' -> { out.append('\\'); i += 2 }
                'n' -> { out.append('\n'); i += 2 }
                'r' -> { out.append('\r'); i += 2 }
                't' -> { out.append('\t'); i += 2 }
                else -> throw IllegalArgumentException("不支持的转义序列：\\$escape")
            }
        }
        var j = 0
        while (j < out.length) {
            val c = out[j]
            if (Character.isHighSurrogate(c)) {
                if (j + 1 >= out.length || !Character.isLowSurrogate(out[j + 1])) throw IllegalArgumentException("Unicode 转义中的高代理项缺少低代理项")
                j += 2
            } else {
                if (Character.isLowSurrogate(c)) throw IllegalArgumentException("Unicode 转义中的低代理项没有对应高代理项")
                j++
            }
        }
        return out.toString()
    }

    private fun hash(inputs: Map<String, String>): ToolResult {
        val algorithm = required(inputs, "algorithm", "摘要算法")
        requireUser(algorithm in setOf("MD5", "SHA-1", "SHA-256", "SHA-512")) { "不支持的摘要算法" }
        val digest = MessageDigest.getInstance(algorithm).digest(input(inputs, "text").toByteArray(utf8))
            .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
        return ToolResult("$algorithm 摘要", digest, listOf("说明" to "摘要算法不等同于加密"))
    }

    private fun uuid(inputs: Map<String, String>): ToolResult {
        val countValue = required(inputs, "count", "数量").toIntOrNull()
            ?: throw IllegalArgumentException("数量必须为 1 到 100 的整数")
        requireUser(countValue in 1..100) { "数量必须为 1 到 100 的整数" }
        return ToolResult("随机 UUID", List(countValue) { UUID.randomUUID().toString() }.joinToString("\n"), listOf("数量" to countValue.toString()))
    }

    private fun password(inputs: Map<String, String>): ToolResult {
        val lengthValue = required(inputs, "length", "长度").toIntOrNull()
            ?: throw IllegalArgumentException("密码长度必须为 8 到 128")
        requireUser(lengthValue in 8..128) { "密码长度必须为 8 到 128" }
        val avoid = yes(inputs, "avoidAmbiguous", "是")
        fun enabled(key: String, default: String) = yes(inputs, key, default)
        val groups = mutableListOf<String>()
        if (enabled("lower", "是")) groups += if (avoid) "abcdefghijkmnopqrstuvwxyz" else "abcdefghijklmnopqrstuvwxyz"
        if (enabled("upper", "是")) groups += if (avoid) "ABCDEFGHJKLMNPQRSTUVWXYZ" else "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        if (enabled("digits", "是")) groups += if (avoid) "23456789" else "0123456789"
        if (enabled("symbols", "否")) groups += "!@#$%^&*()-_=+[]{}:,.?"
        requireUser(groups.isNotEmpty()) { "请至少启用一种字符类别" }
        requireUser(lengthValue >= groups.size) { "长度必须至少为已启用的字符类别数（${groups.size}）" }
        val pool: CharArray = groups.joinToString("").toCharArray().distinct().toCharArray()
        val chars = ArrayList<Char>(lengthValue)
        groups.forEach { chars.add(it[secureRandom.nextInt(it.length)]) }
        while (chars.size < lengthValue) chars.add(pool[secureRandom.nextInt(pool.size)])
        for (i in chars.lastIndex downTo 1) {
            val j = secureRandom.nextInt(i + 1)
            val tmp = chars[i]; chars[i] = chars[j]; chars[j] = tmp
        }
        return ToolResult("随机密码", chars.joinToString(""), listOf("长度" to lengthValue.toString(), "字符类别" to groups.size.toString()))
    }

    private fun radix(inputs: Map<String, String>): ToolResult {
        val raw = required(inputs, "number", "整数")
        val digitCount = raw.length - if (raw.startsWith('-') || raw.startsWith('+')) 1 else 0
        requireUser(digitCount <= 4_096) { "进制转换最多支持 4096 位数字（不含正负号）" }
        val from = required(inputs, "from", "源进制").toIntOrNull()
        val to = required(inputs, "to", "目标进制").toIntOrNull()
        requireUser(from != null && from in 2..36 && to != null && to in 2..36) { "进制必须为 2 到 36 的整数" }
        val number = try { BigInteger(raw, from!!) } catch (_: NumberFormatException) { throw IllegalArgumentException("整数与源进制不匹配（支持 2–36 进制）") }
        return ToolResult("进制转换", number.toString(to!!).uppercase(Locale.ROOT), listOf("源进制" to from.toString(), "目标进制" to to.toString()))
    }

    private data class Rgb(val r: Int, val g: Int, val b: Int)
    private fun color(actionId: String, inputs: Map<String, String>): ToolResult {
        fun parseHex(): Rgb {
            val raw = required(inputs, "hex", "HEX 颜色").removePrefix("#")
            requireUser(raw.matches(Regex("[0-9a-fA-F]{6}"))) { "HEX 颜色应为 6 位十六进制，例如 #3A7BD5" }
            return Rgb(raw.substring(0, 2).toInt(16), raw.substring(2, 4).toInt(16), raw.substring(4, 6).toInt(16))
        }
        fun parseRgb(): Rgb {
            val values = required(inputs, "rgb", "RGB").split(Regex("[,，\\s]+" )).filter { it.isNotBlank() }
            requireUser(values.size == 3) { "RGB 需要三个 0–255 整数" }
            val nums = values.map { it.toIntOrNull() ?: -1 }
            requireUser(nums.all { it in 0..255 }) { "RGB 每个分量必须为 0 到 255" }
            return Rgb(nums[0], nums[1], nums[2])
        }
        fun parseHsv(): Triple<Double, Double, Double> {
            val values = required(inputs, "hsv", "HSV").split(Regex("[,，\\s]+" )).filter { it.isNotBlank() }
            requireUser(values.size == 3) { "HSV 需要色相、饱和度、明度三个数值" }
            val nums = values.map { it.toDoubleOrNull() ?: Double.NaN }
            requireUser(nums.all(Double::isFinite) && nums[0] in 0.0..360.0 && nums[1] in 0.0..100.0 && nums[2] in 0.0..100.0) { "HSV 范围为 H 0–360、S/V 0–100" }
            return Triple(nums[0], nums[1] / 100.0, nums[2] / 100.0)
        }
        fun toHex(rgb: Rgb) = "#%02X%02X%02X".format(Locale.ROOT, rgb.r, rgb.g, rgb.b)
        fun toHsv(c: Rgb): Triple<Double, Double, Double> {
            val r = c.r / 255.0; val g = c.g / 255.0; val b = c.b / 255.0
            val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
            val h = when {
                d == 0.0 -> 0.0
                max == r -> 60.0 * (((g - b) / d) % 6.0)
                max == g -> 60.0 * ((b - r) / d + 2.0)
                else -> 60.0 * ((r - g) / d + 4.0)
            }.let { if (it < 0) it + 360 else it }
            return Triple(h, if (max == 0.0) 0.0 else d / max, max)
        }
        fun toRgb(hsv: Triple<Double, Double, Double>): Rgb {
            val (h, s, v) = hsv
            val chroma = v * s
            val x = chroma * (1.0 - kotlin.math.abs((h / 60.0) % 2.0 - 1.0))
            val m = v - chroma
            val (r, g, b) = when {
                h < 60 -> Triple(chroma, x, 0.0); h < 120 -> Triple(x, chroma, 0.0)
                h < 180 -> Triple(0.0, chroma, x); h < 240 -> Triple(0.0, x, chroma)
                h < 300 -> Triple(x, 0.0, chroma); else -> Triple(chroma, 0.0, x)
            }
            return Rgb(((r + m) * 255).roundToInt().coerceIn(0,255), ((g + m) * 255).roundToInt().coerceIn(0,255), ((b + m) * 255).roundToInt().coerceIn(0,255))
        }
        val result = when (actionId) {
            "hex_to_rgb" -> parseHex().let { "${it.r}, ${it.g}, ${it.b}" }
            "rgb_to_hex" -> toHex(parseRgb())
            "hex_to_hsv" -> toHsv(parseHex()).let { "${format(it.first)}, ${format(it.second * 100)}, ${format(it.third * 100)}" }
            "hsv_to_hex" -> toHex(toRgb(parseHsv()))
            else -> throw IllegalArgumentException("无效颜色操作")
        }
        return ToolResult("颜色转换", result)
    }

    private fun epochMillis(instant: Instant): String = try { instant.toEpochMilli().toString() }
    catch (_: ArithmeticException) { "超出 64 位毫秒范围" }

    private fun timestamp(actionId: String, inputs: Map<String, String>): ToolResult {
        val zone = ZoneId.systemDefault()
        val formatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT).withZone(zone)
        return when (actionId) {
            "now" -> {
                val now = Instant.now()
                ToolResult("当前时间", formatter.format(now), listOf("时区" to zone.id, "ISO-8601" to now.atZone(zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), "时间戳（秒）" to now.epochSecond.toString(), "时间戳（毫秒）" to epochMillis(now)))
            }
            "from_timestamp" -> {
                val raw = input(inputs, "timestamp").trim()
                val unit = input(inputs, "unit").ifBlank { "自动" }
                requireUser(unit in setOf("自动", "秒", "毫秒")) { "时间戳单位应为自动、秒或毫秒" }
                val number = if (raw.isEmpty()) null else raw.toLongOrNull()
                    ?: throw IllegalArgumentException("时间戳必须是整数秒或毫秒")
                val isMillis = if (number == null) false else when (unit) {
                    "毫秒" -> true
                    "秒" -> false
                    else -> kotlin.math.abs(number.toDouble()) >= 100_000_000_000.0
                }
                val instant = if (number == null) Instant.now() else try {
                    if (isMillis) Instant.ofEpochMilli(number) else Instant.ofEpochSecond(number)
                } catch (_: Exception) { throw IllegalArgumentException("时间戳超出日期范围") }
                val inferred = if (isMillis) "毫秒" else "秒"
                val unitReason = if (number == null) "时间戳留空，使用当前时间" else if (unit == "自动") "自动推断为$inferred" else "指定为$unit"
                ToolResult("时间戳转日期", formatter.format(instant), listOf("时区" to zone.id, "单位依据" to unitReason, "ISO-8601" to instant.atZone(zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), "时间戳（秒）" to instant.epochSecond.toString(), "时间戳（毫秒）" to epochMillis(instant)))
            }
            "to_timestamp" -> {
                val raw = required(inputs, "datetime", "日期时间")
                val instant = parseInstant(raw, zone)
                val unit = input(inputs, "unit").ifBlank { "自动" }
                requireUser(unit in setOf("自动", "秒", "毫秒")) { "时间戳单位应为自动、秒或毫秒" }
                val value = if (unit == "毫秒") try { instant.toEpochMilli() }
                    catch (_: ArithmeticException) { throw IllegalArgumentException("日期超出 64 位毫秒时间戳范围") }
                else instant.epochSecond
                ToolResult("日期转时间戳", value.toString(), listOf("单位" to if (unit == "自动") "秒（自动默认）" else unit, "时区" to zone.id, "ISO-8601" to instant.atZone(zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), "时间戳（秒）" to instant.epochSecond.toString(), "时间戳（毫秒）" to epochMillis(instant)))
            }
            else -> throw IllegalArgumentException("无效操作")
        }
    }

    private fun parseInstant(raw: String, zone: ZoneId): Instant {
        try { return Instant.parse(raw) } catch (_: DateTimeParseException) { }
        try { return OffsetDateTime.parse(raw).toInstant() } catch (_: DateTimeParseException) { }
        val patterns = listOf("uuuu-MM-dd HH:mm:ss", "uuuu-MM-dd HH:mm", "uuuu-MM-dd'T'HH:mm:ss", "uuuu-MM-dd'T'HH:mm")
        for (pattern in patterns) try {
            val formatter = DateTimeFormatter.ofPattern(pattern, Locale.ROOT).withResolverStyle(java.time.format.ResolverStyle.STRICT)
            return LocalDateTime.parse(raw, formatter).atZone(zone).toInstant()
        } catch (_: DateTimeParseException) { }
        try { return LocalDate.parse(raw).atStartOfDay(zone).toInstant() } catch (_: DateTimeParseException) { }
        throw IllegalArgumentException("日期格式无效，请使用 ISO-8601 或 yyyy-MM-dd HH:mm:ss")
    }

    private fun dateDiff(inputs: Map<String, String>): ToolResult {
        val start = try { LocalDate.parse(required(inputs, "start", "开始日期")) } catch (_: DateTimeParseException) { throw IllegalArgumentException("开始日期格式应为 yyyy-MM-dd") }
        val end = try { LocalDate.parse(required(inputs, "end", "结束日期")) } catch (_: DateTimeParseException) { throw IllegalArgumentException("结束日期格式应为 yyyy-MM-dd") }
        val days = java.time.temporal.ChronoUnit.DAYS.between(start, end)
        return ToolResult("日期间隔", "$days 天", listOf("开始日期" to start.toString(), "结束日期" to end.toString(), "方向" to if (days < 0) "结束日期早于开始日期" else "结束日期不早于开始日期"))
    }

    private fun randomBelow(bound: BigInteger): BigInteger {
        require(bound > BigInteger.ZERO)
        var candidate: BigInteger
        do { candidate = BigInteger(bound.bitLength(), secureRandom) } while (candidate >= bound)
        return candidate
    }

    private fun randomIntegers(inputs: Map<String, String>): ToolResult {
        val minText = required(inputs, "min", "最小值")
        val maxText = required(inputs, "max", "最大值")
        requireUser(minText.matches(Regex("[+-]?[0-9]{1,256}") ) && maxText.matches(Regex("[+-]?[0-9]{1,256}") )) { "随机区间端点应为最多 256 位的十进制整数" }
        val min = try { BigInteger(minText) } catch (_: NumberFormatException) { throw IllegalArgumentException("最小值必须是整数") }
        val max = try { BigInteger(maxText) } catch (_: NumberFormatException) { throw IllegalArgumentException("最大值必须是整数") }
        val count = required(inputs, "count", "数量").toIntOrNull()
        requireUser(min <= max) { "最小值不能大于最大值" }
        requireUser(count != null && count in 1..100) { "数量必须为 1 到 100 的整数" }
        val span = max.subtract(min).add(BigInteger.ONE)
        val values = List(count!!) { min.add(randomBelow(span)) }
        return ToolResult("随机整数", values.joinToString("\n"), listOf("闭区间" to "[$min, $max]", "数量" to count.toString()))
    }

    private fun decision(inputs: Map<String, String>): ToolResult {
        val options = lines(input(inputs, "options")).map(String::trim).filter(String::isNotEmpty).distinct()
        requireUser(options.isNotEmpty()) { "请至少输入一个候选项" }
        requireUser(options.size <= 10_000) { "候选项不能超过 10000 个" }
        val selected = options[secureRandom.nextInt(options.size)]
        return ToolResult("随机决定", selected, listOf("候选项数" to options.size.toString()))
    }
}
