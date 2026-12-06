package app.xingchen.toolbox.tools

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.sqrt

/** Bounded pure-JVM implementations. No network, Android context, or filesystem access. */
internal object ExtendedToolEngine {
    private val mc = MathContext(34, RoundingMode.HALF_EVEN)
    private val zero = BigDecimal.ZERO
    private val one = BigDecimal.ONE
    private val two = BigDecimal("2")
    private val maxMagnitude = BigDecimal("1e100")
    private val maxMoney = BigDecimal("1e12")
    private const val MAX_OUTPUT = 100_000
    private val decimalPattern = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]{1,4})?")
    private val integerPattern = Regex("[+-]?[0-9]{1,256}")
    private val dataSeparators = Regex("[\\s\\p{Z},，;；]+")
    private val linePrefix = Regex("^[ \\t]*[0-9]{1,10}[.)、][ \\t]+")
    private val datePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
    private val dateTimePattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}[T ][0-9]{2}:[0-9]{2}(?::[0-9]{2}(?:\\.[0-9]{1,9})?)?")

    fun run(toolId: String, actionId: String, inputs: Map<String, String>): ToolResult {
        require(inputs.size <= 32 && inputs.values.all { it.length <= 100_000 } && inputs.values.sumOf { it.length.toLong() } <= 200_000L) {
            "输入过长：单项最多 100000 字符，总量最多 200000 字符"
        }
        val result = try {
            when (toolId) {
                "bmi" -> bmi(inputs)
                "loan" -> loan(inputs)
                "compound" -> compound(inputs)
                "statistics" -> statistics(inputs)
                "gcd_lcm" -> gcdLcm(inputs)
                "fraction" -> fraction(inputs)
                "volume", "storage", "pressure", "energy", "power", "angle" -> convert(toolId, inputs)
                "text_clean" -> textClean(inputs)
                "line_number" -> lineNumber(actionId, inputs)
                "html" -> html(actionId, input(inputs, "text"))
                "utf8_hex" -> utf8Hex(actionId, input(inputs, "text"))
                "url_parse" -> parseUri(inputs)
                "date_add" -> dateAdd(inputs)
                "workdays" -> workdays(inputs)
                "timezone" -> timezone(inputs)
                else -> throw IllegalArgumentException("工具尚未实现：$toolId")
            }
        } catch (_: ArithmeticException) {
            throw IllegalArgumentException("计算超出可支持的数值或精度范围")
        } catch (_: DateTimeException) {
            throw IllegalArgumentException("日期、时间或时区超出支持范围，请检查输入")
        }
        require(result.value.length.toLong() + result.details.sumOf { it.first.length.toLong() + it.second.length } <= MAX_OUTPUT) {
            "结果过长（最多 100000 字符），请缩短输入"
        }
        return result
    }

    private fun input(values: Map<String, String>, key: String) = values[key].orEmpty()
    private fun required(values: Map<String, String>, key: String, label: String): String = input(values, key).trim().also {
        require(it.isNotEmpty()) { "请填写「$label」" }
    }
    private fun number(raw: String, label: String): BigDecimal {
        require(raw.length <= 128 && decimalPattern.matches(raw)) { "「$label」必须是有效十进制数字" }
        val value = try { BigDecimal(raw) } catch (_: NumberFormatException) { throw IllegalArgumentException("「$label」数字格式无效") }
        require(value.precision() <= 50 && value.scale() in -100..100 && value.abs() <= maxMagnitude) {
            "「$label」最多 50 位有效数字，小数尺度或指数范围 ±100，绝对值最多 10^100"
        }
        return value
    }
    private fun number(values: Map<String, String>, key: String, label: String) = number(required(values, key, label), label)
    private fun integer(values: Map<String, String>, key: String, label: String): BigInteger {
        val raw = required(values, key, label)
        require(integerPattern.matches(raw)) { "「$label」必须是最多 256 位的十进制整数（不含符号）" }
        return BigInteger(raw)
    }
    private fun boundedInt(values: Map<String, String>, key: String, label: String, range: IntRange): Int {
        val value = required(values, key, label).toIntOrNull()
        require(value != null && value in range) { "「$label」必须是 ${range.first} 到 ${range.last} 的整数" }
        return value!!
    }
    private fun format(value: BigDecimal): String {
        if (value.signum() == 0) return "0"
        val normalized = value.stripTrailingZeros()
        require(normalized.precision() <= 1024 && normalized.scale() in -512..512) { "结果超出可显示的精度范围" }
        return normalized.toPlainString()
    }
    private fun money(value: BigDecimal) = value.setScale(2, RoundingMode.HALF_UP).toPlainString()

    private fun bmi(values: Map<String, String>): ToolResult {
        val height = number(values, "height", "身高")
        val weight = number(values, "weight", "体重")
        require(height >= BigDecimal("50") && height <= BigDecimal("250")) { "成人身高应在 50–250 厘米之间" }
        require(weight >= BigDecimal("10") && weight <= BigDecimal("500")) { "体重应在 10–500 千克之间" }
        val bmi = weight.multiply(BigDecimal("10000")).divide(height.multiply(height), mc)
        val reference = when {
            bmi < BigDecimal("18.5") -> "低体重参考区间（<18.5）"
            bmi < BigDecimal("25") -> "常见参考区间（18.5–<25）"
            bmi < BigDecimal("30") -> "超重参考区间（25–<30）"
            else -> "肥胖参考区间（≥30）"
        }
        return ToolResult("成人 BMI", bmi.setScale(2, RoundingMode.HALF_UP).toPlainString(),
            listOf("WHO 成人参考" to reference, "说明" to "BMI 仅作参考，不作诊断；不适用于未成年人、孕期等特殊人群，不能区分肌肉与脂肪"))
    }
    private fun loan(values: Map<String, String>): ToolResult {
        val principal = number(values, "principal", "贷款本金")
        val rate = number(values, "rate", "年利率")
        val months = boundedInt(values, "months", "还款月数", 1..1200)
        require(principal > zero && principal <= maxMoney) { "贷款本金应大于 0 且不超过 10^12 元" }
        require(rate >= zero && rate <= BigDecimal("100")) { "年利率应在 0–100% 之间" }
        val n = BigDecimal(months)
        val monthlyPayment = if (rate.signum() == 0) principal.divide(n, mc) else {
            // Summing discount factors avoids cancellation near zero interest.
            val monthlyRate = rate.divide(BigDecimal("1200"), mc)
            val discount = one.divide(one.add(monthlyRate, mc), mc)
            var term = one
            var annuity = zero
            repeat(months) {
                term = term.multiply(discount, mc)
                annuity = annuity.add(term, mc)
            }
            principal.divide(annuity, mc)
        }
        val total = if (rate.signum() == 0) principal else monthlyPayment.multiply(n, mc)
        val interest = total.subtract(principal).max(zero)
        return ToolResult("等额本息月供（元）", money(monthlyPayment), listOf(
            "还款月数" to months.toString(), "总还款（元）" to money(total), "总利息（元）" to money(interest),
            "口径" to "固定年利率÷12；先按高精度计算后分别四舍五入到分，不含费用；实际末期金额以机构账单为准"))
    }
    private fun compound(values: Map<String, String>): ToolResult {
        val principal = number(values, "principal", "初始本金")
        val rate = number(values, "rate", "年收益率")
        val years = boundedInt(values, "years", "完整年数", 0..500)
        require(principal >= zero && principal <= maxMoney) { "初始本金应在 0–10^12 元之间" }
        require(rate >= BigDecimal("-100") && rate <= BigDecimal("1000")) { "年收益率应在 -100–1000% 之间" }
        val factor = one.add(rate.divide(BigDecimal("100"), mc), mc)
        val amount = principal.multiply(factor.pow(years, mc), mc)
        require(amount <= maxMagnitude) { "复利终值超过 10^100，请减少年数、本金或收益率" }
        return ToolResult("复利终值（元）", money(amount), listOf("累计收益（元）" to money(amount.subtract(principal)),
            "完整年数" to years.toString(), "计算口径" to "本金×(1+年收益率)^年数；每年复利一次，不含定投、税费或通胀；0 年返回本金"))
    }
    private fun sqrtDecimal(value: BigDecimal): BigDecimal {
        if (value.signum() == 0) return zero
        var root = BigDecimal.valueOf(sqrt(value.toDouble()))
        repeat(8) { root = root.add(value.divide(root, mc)).divide(two, mc) }
        return root
    }
    private fun statistics(values: Map<String, String>): ToolResult {
        val tokens = required(values, "numbers", "数据").split(dataSeparators).filter { it.isNotEmpty() }
        require(tokens.size in 1..10_000) { "统计需要 1–10000 个数，不支持千分位分组" }
        val numbers = tokens.mapIndexed { index, raw -> number(raw, "第 ${index + 1} 个数") }
        val n = BigDecimal(numbers.size)
        val mean = numbers.fold(zero) { sum, value -> sum.add(value) }.divide(n, mc)
        val sorted = numbers.sorted()
        val mid = numbers.size / 2
        val median = if (numbers.size % 2 == 1) sorted[mid] else sorted[mid - 1].add(sorted[mid]).divide(two, mc)
        // Exact shifted moments avoid cancellation for nearly equal large numbers.
        val shifted = numbers.map { it.subtract(numbers.first()) }
        val shiftedSum = shifted.fold(zero) { sum, value -> sum.add(value) }
        val squaredSum = shifted.fold(zero) { sum, value -> sum.add(value.multiply(value)) }
        val numerator = squaredSum.multiply(n).subtract(shiftedSum.multiply(shiftedSum))
        val variance = numerator.divide(n.multiply(n), mc)
        val deviation = sqrtDecimal(variance)
        return ToolResult("均值", format(mean), listOf("数据个数" to numbers.size.toString(), "中位数" to format(median),
            "总体标准差" to format(deviation), "最小值" to format(sorted.first()), "最大值" to format(sorted.last()),
            "口径" to "总体标准差使用分母 N；十进制运算，非终止小数和平方根最多 34 位有效数字，不是样本标准差"))
    }
    private fun gcdLcm(values: Map<String, String>): ToolResult {
        val a = integer(values, "a", "整数 A").abs()
        val b = integer(values, "b", "整数 B").abs()
        val gcd = a.gcd(b)
        val lcm = if (a.signum() == 0 || b.signum() == 0) BigInteger.ZERO else a.divide(gcd).multiply(b)
        return ToolResult("公约数与公倍数", "GCD：$gcd\nLCM：$lcm", listOf("最大公约数" to gcd.toString(), "最小公倍数" to lcm.toString(),
            "约定" to "结果非负；GCD(0,0)=0；任一数为 0 时 LCM=0"))
    }
    private fun fraction(values: Map<String, String>): ToolResult {
        var numerator = integer(values, "numerator", "分子")
        var denominator = integer(values, "denominator", "分母")
        require(denominator.signum() != 0) { "分母不能为零" }
        if (denominator.signum() < 0) { numerator = numerator.negate(); denominator = denominator.negate() }
        val gcd = numerator.abs().gcd(denominator)
        numerator = numerator.divide(gcd)
        denominator = denominator.divide(gcd)
        val decimal = BigDecimal(numerator).divide(BigDecimal(denominator), mc)
        return ToolResult("最简分数", "$numerator/$denominator", listOf("小数（最多34位有效数字）" to format(decimal)))
    }

    private fun factors(vararg entries: Pair<String, String>) = entries.associate { it.first to BigDecimal(it.second) }
    private val volumes = factors("立方米" to "1", "升" to "0.001", "毫升" to "0.000001", "立方厘米" to "0.000001",
        "立方毫米" to "0.000000001", "立方英尺" to "0.028316846592", "美制加仑" to "0.003785411784", "英制加仑" to "0.00454609")
    private val storage = factors("bit" to "0.125", "B" to "1", "kB" to "1000", "MB" to "1000000", "GB" to "1000000000", "TB" to "1000000000000",
        "KiB" to "1024", "MiB" to "1048576", "GiB" to "1073741824", "TiB" to "1099511627776")
    private val pressures = factors("帕斯卡" to "1", "千帕" to "1000", "兆帕" to "1000000", "巴" to "100000", "毫巴" to "100",
        "标准大气压" to "101325", "毫米汞柱" to "133.322387415", "psi" to "6894.757293168361")
    private val energies = factors("焦耳" to "1", "千焦" to "1000", "卡（热化学）" to "4.184", "千卡（热化学）" to "4184",
        "瓦时" to "3600", "千瓦时" to "3600000", "电子伏" to "0.0000000000000000001602176634", "英热单位（IT）" to "1055.05585262")
    private val powers = factors("瓦" to "1", "千瓦" to "1000", "兆瓦" to "1000000", "英制马力" to "745.69987158227022", "公制马力" to "735.49875") +
        ("BTU/h（IT）" to BigDecimal("1055.05585262").divide(BigDecimal("3600"), mc))
    private val pi = BigDecimal("3.141592653589793238462643383279503")
    private val angleDenominators = factors("度" to "360", "周" to "1", "梯度" to "400", "角分" to "21600", "角秒" to "1296000") + ("弧度" to pi.multiply(two))
    private fun convert(id: String, values: Map<String, String>): ToolResult {
        val value = number(values, "value", "数值")
        val from = required(values, "from", "原单位")
        val to = required(values, "to", "目标单位")
        val units = when (id) { "volume" -> volumes; "storage" -> storage; "pressure" -> pressures; "energy" -> energies; "power" -> powers; else -> angleDenominators }
        require(from in units && to in units) { "不支持的换算单位，请从列表中选择" }
        if (id == "volume" || id == "storage") require(value >= zero) { "体积与数据量不能为负数" }
        val result = when {
            from == to -> value
            id == "angle" -> value.multiply(units.getValue(to)).divide(units.getValue(from), mc)
            else -> value.multiply(units.getValue(from)).divide(units.getValue(to), mc)
        }
        return ToolResult("单位换算", format(result), listOf("原值" to "${format(value)} $from", "目标单位" to to,
            "精度与口径" to when (id) {
                "storage" -> "SI 每级 1000，IEC 每级 1024；1 B=8 bit；小数结果允许表示不足一字节的数据量"
                "angle" -> "不归一化到一周；π 使用 34 位有效数字，结果按最多 34 位有效数字舍入"
                "pressure", "power", "energy" -> "十进制换算，最多 34 位有效数字；psi、英制马力及 IT 英热单位系数为近似值"
                else -> "十进制换算，非终止小数最多 34 位有效数字；两制加仑已明确区分"
            }))
    }

    private fun whitespace(c: Char) = c.isWhitespace() || Character.isSpaceChar(c)
    private fun normalizeLines(text: String) = text.replace("\r\n", "\n").replace('\r', '\n')
    private fun collapseWhitespace(text: String): String = buildString {
        var pending = false
        text.forEach { c ->
            if (whitespace(c)) pending = isNotEmpty() else {
                if (pending) append(' ')
                append(c)
                pending = false
            }
        }
    }
    private fun textClean(values: Map<String, String>): ToolResult {
        val text = normalizeLines(input(values, "text"))
        val cleaned = when (required(values, "mode", "整理方式")) {
            "行内整理" -> text.split('\n').joinToString("\n") { collapseWhitespace(it) }
            "压缩全部空白" -> collapseWhitespace(text)
            "删除空白行" -> text.split('\n').filterNot { line -> line.all(::whitespace) }.joinToString("\n")
            else -> throw IllegalArgumentException("不支持的空白整理方式")
        }
        return ToolResult("整理结果", cleaned, listOf("口径" to "将 CRLF/CR 统一为 LF；空白包括制表符、普通空格和 Unicode 空格，不删除零宽字符"))
    }
    private fun appendBounded(out: StringBuilder, text: String) {
        require(out.length.toLong() + text.length <= MAX_OUTPUT) { "结果过长（最多 100000 字符），请缩短输入" }
        out.append(text)
    }
    private fun lineNumber(action: String, values: Map<String, String>): ToolResult {
        val text = normalizeLines(input(values, "text"))
        require(text.count { it == '\n' } < 5000) { "行号工具最多支持 5000 行（包含末尾空行）" }
        val lines = text.split('\n')
        val start = if (action == "add") boundedInt(values, "start", "起始行号", 1..1_000_000_000) else 1
        val out = StringBuilder()
        lines.forEachIndexed { index, line ->
            if (index > 0) appendBounded(out, "\n")
            when (action) {
                "add" -> { appendBounded(out, "${start.toLong() + index}. "); appendBounded(out, line) }
                "remove" -> appendBounded(out, linePrefix.replaceFirst(line, ""))
                else -> throw IllegalArgumentException("不支持的行号操作")
            }
        }
        return ToolResult("行号处理", out.toString(), listOf("行数" to lines.size.toString(), "规则" to "空行也编号；去除行首1–10位数字、. ) 、之一及至少一个空格或制表符；换行统一 LF"))
    }
    private val namedEntities = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00a0",
        "copy" to "©", "reg" to "®", "trade" to "™", "euro" to "€", "cent" to "¢", "pound" to "£", "yen" to "¥", "deg" to "°", "plusmn" to "±",
        "times" to "×", "divide" to "÷", "hellip" to "…", "ndash" to "–", "mdash" to "—")
    private fun numericEntity(body: String): String {
        val hex = body.startsWith("#x", ignoreCase = true)
        val digits = body.substring(if (hex) 2 else 1)
        require(if (hex) digits.matches(Regex("[0-9a-fA-F]{1,8}")) else digits.matches(Regex("[0-9]{1,10}"))) { "数字实体格式无效，请使用 &#123; 或 &#x1F600;" }
        val code = digits.toLongOrNull(if (hex) 16 else 10)
        require(code != null && code in 1L..0x10FFFFL && code !in 0xD800L..0xDFFFL) { "数字实体不是有效的非零 Unicode 标量值" }
        return String(Character.toChars(code!!.toInt()))
    }
    private fun html(action: String, text: String): ToolResult {
        val out = StringBuilder()
        if (action == "escape") text.forEach { c ->
            appendBounded(out, when (c) { '&' -> "&amp;"; '<' -> "&lt;"; '>' -> "&gt;"; '\"' -> "&quot;"; '\'' -> "&#39;"; else -> c.toString() })
        } else if (action == "unescape") {
            var index = 0
            while (index < text.length) {
                if (text[index] != '&') { appendBounded(out, text[index].toString()); index++; continue }
                var end = index + 1
                while (end < text.length && text[end] != '&' && text[end] != ';' && !whitespace(text[end])) end++
                if (end < text.length && text[end] == ';') {
                    val body = text.substring(index + 1, end)
                    val decoded = if (body.startsWith('#')) numericEntity(body) else namedEntities[body]
                    appendBounded(out, decoded ?: text.substring(index, end + 1))
                    index = end + 1
                } else {
                    appendBounded(out, text.substring(index, end))
                    index = end
                }
            }
        } else throw IllegalArgumentException("不支持的 HTML 实体操作")
        return ToolResult("HTML 实体处理", out.toString(), listOf("说明" to "仅处理实体，不解析、过滤或执行 HTML；命名实体区分大小写，未知命名实体保留；有分号才还原，且仅还原一层"))
    }
    private fun asciiWhitespace(c: Char) = c == ' ' || c in '\t'..'\r'
    private fun utf8Hex(action: String, text: String): ToolResult {
        val utf8 = StandardCharsets.UTF_8
        val result = try {
            when (action) {
                "encode" -> {
                    val bytes = utf8.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text))
                    require(bytes.remaining().toLong() * 2 <= MAX_OUTPUT - 256) { "HEX 结果过长，请缩短文本（结果上限约 100000 字符）" }
                    val hex = "0123456789ABCDEF"
                    buildString(bytes.remaining() * 2) { while (bytes.hasRemaining()) { val b = bytes.get().toInt() and 255; append(hex[b ushr 4]); append(hex[b and 15]) } }
                }
                "decode" -> {
                    val raw = text.trim(::asciiWhitespace)
                    if (raw.isEmpty()) "" else {
                        val tokens = raw.split(Regex("[ \\t\\r\\n\\u000B\\u000C]+"))
                        require(tokens.all { it.length % 2 == 0 && it.all { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' } }) {
                            "HEX 应由完整字节组成；每字节两位十六进制，只能在字节之间用 ASCII 空白分隔，不带 0x"
                        }
                        val bytes = ByteArray(tokens.sumOf { it.length / 2 })
                        var index = 0
                        tokens.forEach { token -> var i = 0; while (i < token.length) { bytes[index++] = token.substring(i, i + 2).toInt(16).toByte(); i += 2 } }
                        utf8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
                    }
                }
                else -> throw IllegalArgumentException("不支持的 UTF-8 HEX 操作")
            }
        } catch (_: CharacterCodingException) { throw IllegalArgumentException("文本含未配对代理项，或 HEX 字节不是严格有效的 UTF-8") }
        return ToolResult("UTF-8 / HEX", result, listOf("说明" to "严格 UTF-8；HEX 不接受 0x、奇数位、代理项编码、过长编码或截断序列；保留 BOM 和所有文本字符"))
    }
    private fun parseUri(values: Map<String, String>): ToolResult {
        val raw = required(values, "url", "URI")
        require(raw.length <= 8192) { "URI 最多支持 8192 字符" }
        val uri = try {
            val parsed = URI(raw)
            if (parsed.scheme?.lowercase(Locale.ROOT) in setOf("http", "https")) {
                require(!parsed.isOpaque && !parsed.rawAuthority.isNullOrBlank()) { "HTTP(S) URI 需要有效主机" }
                parsed.parseServerAuthority().also {
                    require(!it.host.isNullOrBlank() && it.port in -1..65535) { "HTTP(S) 主机或端口无效（端口 0–65535）" }
                }
            } else parsed
        } catch (_: URISyntaxException) { throw IllegalArgumentException("URI 语法无效，请检查主机、端口、空格和百分号转义") }
        require(uri.port in -1..65535) { "URI 端口应在 0–65535 之间" }
        fun display(value: String?) = value ?: "（无）"
        return ToolResult("URI 本地拆解", uri.toString(), listOf(
            "类型" to "${if (uri.isAbsolute) "绝对" else "相对"} URI / ${if (uri.isOpaque) "不透明" else "层次式"}",
            "协议" to display(uri.scheme), "原始权限" to display(uri.rawAuthority), "原始用户信息" to display(uri.rawUserInfo),
            "主机" to display(uri.host), "端口" to if (uri.port == -1) "（未显式指定）" else uri.port.toString(),
            "原始路径" to display(uri.rawPath), "原始查询" to display(uri.rawQuery), "原始片段" to display(uri.rawFragment),
            "原始方案内容" to display(uri.rawSchemeSpecificPart), "说明" to "仅本地语法拆解，不解析 DNS、不访问网络；保留百分号转义及 +，不拆分或解码参数"))
    }
    private fun date(values: Map<String, String>, key: String, label: String): LocalDate {
        val raw = required(values, key, label)
        require(datePattern.matches(raw)) { "「$label」格式应为 yyyy-MM-dd，年份 0001–9999" }
        val date = try { LocalDate.parse(raw, DateTimeFormatter.ISO_LOCAL_DATE) } catch (_: DateTimeException) { throw IllegalArgumentException("「$label」不是有效日历日期") }
        require(date.year in 1..9999) { "「$label」年份应在 0001–9999 之间" }
        return date
    }
    private fun dateAdd(values: Map<String, String>): ToolResult {
        val start = date(values, "date", "起始日期")
        val amount = boundedInt(values, "amount", "增减数量", -1_000_000..1_000_000).toLong()
        val unit = required(values, "unit", "日历单位")
        val result = when (unit) {
            "天" -> start.plusDays(amount); "周" -> start.plusWeeks(amount); "月" -> start.plusMonths(amount); "年" -> start.plusYears(amount)
            else -> throw IllegalArgumentException("日历单位应为天、周、月或年")
        }
        require(result.year in 1..9999) { "结果日期超出年份 0001–9999 范围" }
        return ToolResult("日期加减", result.toString(), listOf("起始日期" to start.toString(), "实际相隔天数" to ChronoUnit.DAYS.between(start, result).toString(),
            "口径" to "按日历 $amount $unit；月/年遇到不存在的月末日期时收敛到目标月末，不涉及时区或工作日"))
    }
    private fun workdays(values: Map<String, String>): ToolResult {
        val start = date(values, "start", "开始日期")
        val end = date(values, "end", "结束日期")
        val signedDays = ChronoUnit.DAYS.between(start, end)
        val direction = if (signedDays >= 0) 1 else -1
        val distance = if (signedDays >= 0) signedDays else -signedDays
        var count = distance / 7 * 5
        for (step in 1..(distance % 7).toInt()) {
            val dayOfWeek = Math.floorMod(start.dayOfWeek.value - 1 + direction * step, 7) + 1
            if (dayOfWeek <= 5) count++
        }
        val signedCount = count * direction
        return ToolResult("周一至五计数", "$signedCount 天", listOf("口径" to "仅周一至周五；排除开始、包含结束；不含法定节假日和调休",
            "方向" to if (direction > 0) "正向；相同日期结果为 0" else "倒序逐日同样排除原开始、包含原结束，返回负数；端点不同可能不与正向结果互为相反数"))
    }
    private fun zone(values: Map<String, String>, key: String, label: String): ZoneId {
        val raw = required(values, key, label)
        require(raw.length <= 128) { "「$label」ZoneId 过长" }
        return try { ZoneId.of(raw) } catch (_: DateTimeException) { throw IllegalArgumentException("「$label」不是有效 ZoneId，例如 Asia/Shanghai 或 UTC") }
    }
    private fun timezone(values: Map<String, String>): ToolResult {
        val raw = required(values, "datetime", "源本地日期时间")
        require(dateTimePattern.matches(raw)) { "源时间格式应为 yyyy-MM-dd HH:mm[:ss]，不能附带偏移或时区" }
        val local = try { LocalDateTime.parse(raw.replace(' ', 'T'), DateTimeFormatter.ISO_LOCAL_DATE_TIME) } catch (_: DateTimeException) {
            throw IllegalArgumentException("源本地日期时间无效，请检查日期和时分秒")
        }
        require(local.year in 1..9999) { "源时间年份应在 0001–9999 之间" }
        val from = zone(values, "from", "源时区")
        val to = zone(values, "to", "目标时区")
        val policy = (values["overlap"] ?: "较早时刻").trim()
        require(policy in setOf("较早时刻", "较晚时刻", "拒绝重叠")) { "不支持的 DST 重叠策略" }
        val offsets = from.rules.getValidOffsets(local).sortedBy { local.toInstant(it) }
        require(offsets.isNotEmpty()) { "源本地时间位于 DST/时区跳时缺口，此时间不存在；请更换时间，不会自动平移" }
        require(offsets.size == 1 || policy != "拒绝重叠") { "源本地时间发生 DST 重叠，请明确选择较早或较晚时刻" }
        val chosen = if (offsets.size > 1 && policy == "较晚时刻") offsets.last() else offsets.first()
        val source = ZonedDateTime.ofStrict(local, chosen, from)
        val instant = source.toInstant()
        val target = instant.atZone(to)
        require(target.year in 1..9999) { "目标时间超出年份 0001–9999 范围" }
        return ToolResult("时区换算", target.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), listOf(
            "源时间" to source.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), "源 ZoneId" to from.id, "目标 ZoneId" to to.id,
            "UTC 时刻" to instant.toString(), "源时间重叠处理" to if (offsets.size > 1) "$policy，使用偏移 ${chosen.id}" else "源时间唯一，无重叠；使用偏移 ${chosen.id}",
            "目标是否夏令时" to if (to.rules.isDaylightSavings(instant)) "是" else "否",
            "说明" to "离线使用系统时区数据库；DST 缺口始终拒绝，不自动调整；较早/较晚指实际时刻先后"))
    }
}
