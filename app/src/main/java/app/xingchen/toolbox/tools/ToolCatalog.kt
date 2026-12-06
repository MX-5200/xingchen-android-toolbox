package app.xingchen.toolbox.tools

enum class ToolCategory(val label: String) {
    OFFICE("效率办公"),
    MEDIA("影音娱乐"),
    READING("阅读书房"),
    NETWORK("网络工具"),
    IMAGE("图片处理"),
    DEVICE("手机检测"),
    CALCULATE("实用计算"),
    CONVERT("单位换算"),
    TEXT("文本处理"),
    DEVELOP("开发助手"),
    TIME("时间随机")
}

enum class FieldKeyboard { TEXT, NUMBER, DECIMAL }

data class ToolField(
    val id: String,
    val label: String,
    val hint: String = "",
    val defaultValue: String = "",
    val multiline: Boolean = false,
    val keyboard: FieldKeyboard = FieldKeyboard.TEXT,
    val choices: List<String> = emptyList()
)

data class ToolAction(val id: String, val label: String)

data class ToolSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: ToolCategory,
    val fields: List<ToolField>,
    val actions: List<ToolAction>,
    val nativePage: Boolean = false
)

data class ToolResult(val title: String, val value: String, val details: List<Pair<String, String>> = emptyList())

object ToolCatalog {
    private fun f(
        id: String, label: String, hint: String = "", defaultValue: String = "",
        multiline: Boolean = false, keyboard: FieldKeyboard = FieldKeyboard.TEXT,
        choices: List<String> = emptyList()
    ) = ToolField(id, label, hint, defaultValue, multiline, keyboard, choices)

    private fun a(vararg pairs: Pair<String, String>) = pairs.map { ToolAction(it.first, it.second) }

    val tools: List<ToolSpec> = listOf(
        ToolSpec("calculator", "计算器", "支持括号、四则运算和小数", ToolCategory.CALCULATE,
            listOf(f("expression", "算式", "例如 (12.5 + 3) * 2", "12.5 * (3 + 2)", keyboard = FieldKeyboard.DECIMAL)),
            a("calculate" to "计算")),
        ToolSpec("percentage", "百分比计算", "求值、占比或计算变化率", ToolCategory.CALCULATE,
            listOf(f("value", "数值", defaultValue = "80", keyboard = FieldKeyboard.DECIMAL),
                f("part", "部分 / 新值", defaultValue = "20", keyboard = FieldKeyboard.DECIMAL),
                f("whole", "整体 / 原值", defaultValue = "100", keyboard = FieldKeyboard.DECIMAL)),
            a("percent_of" to "求数值百分比", "ratio" to "求占比", "change" to "求变化率")),
        ToolSpec("discount", "折扣计算", "计算折后价，并说明几折", ToolCategory.CALCULATE,
            listOf(f("price", "原价", defaultValue = "199", keyboard = FieldKeyboard.DECIMAL),
                f("discount", "折扣（%原价）", defaultValue = "75", keyboard = FieldKeyboard.DECIMAL)),
            a("calculate" to "计算折后价")),
        ToolSpec("rmb", "人民币大写", "将金额准确转换为中文大写（含角分厘）", ToolCategory.CALCULATE,
            listOf(f("amount", "金额（元）", "范围：±999999999999999.999 元", "123456.78", keyboard = FieldKeyboard.DECIMAL)),
            a("convert" to "转换大写")),

        ToolSpec("length", "长度换算", "米、千米、厘米、毫米、英寸、英尺、码、英里", ToolCategory.CONVERT,
            listOf(f("value", "数值", defaultValue = "1.5", keyboard = FieldKeyboard.DECIMAL),
                f("from", "从", defaultValue = "米", choices = listOf("米", "千米", "厘米", "毫米", "微米", "英寸", "英尺", "码", "英里", "海里")),
                f("to", "到", defaultValue = "英尺", choices = listOf("米", "千米", "厘米", "毫米", "微米", "英寸", "英尺", "码", "英里", "海里"))),
            a("convert" to "换算")),
        ToolSpec("mass", "质量换算", "千克、克、毫克、吨、市斤、市两、磅、盎司", ToolCategory.CONVERT,
            listOf(f("value", "数值", defaultValue = "2", keyboard = FieldKeyboard.DECIMAL),
                f("from", "从", defaultValue = "千克", choices = listOf("吨", "千克", "克", "毫克", "市斤", "市两", "磅", "盎司")),
                f("to", "到", defaultValue = "市斤", choices = listOf("吨", "千克", "克", "毫克", "市斤", "市两", "磅", "盎司"))),
            a("convert" to "换算")),
        ToolSpec("temperature", "温度换算", "摄氏、华氏和开尔文互转", ToolCategory.CONVERT,
            listOf(f("value", "数值", defaultValue = "−10".replace("−", "-"), keyboard = FieldKeyboard.DECIMAL),
                f("from", "从", defaultValue = "摄氏度", choices = listOf("摄氏度", "华氏度", "开尔文")),
                f("to", "到", defaultValue = "华氏度", choices = listOf("摄氏度", "华氏度", "开尔文"))),
            a("convert" to "换算")),
        ToolSpec("area", "面积换算", "平方米、公顷、平方千米、亩、平方英尺、英亩", ToolCategory.CONVERT,
            listOf(f("value", "数值", defaultValue = "100", keyboard = FieldKeyboard.DECIMAL),
                f("from", "从", defaultValue = "平方米", choices = listOf("平方毫米", "平方厘米", "平方米", "公顷", "平方千米", "亩", "平方英尺", "英亩")),
                f("to", "到", defaultValue = "亩", choices = listOf("平方毫米", "平方厘米", "平方米", "公顷", "平方千米", "亩", "平方英尺", "英亩"))),
            a("convert" to "换算")),
        ToolSpec("speed", "速度换算", "米/秒、千米/时、英里/时、节", ToolCategory.CONVERT,
            listOf(f("value", "数值", defaultValue = "60", keyboard = FieldKeyboard.DECIMAL),
                f("from", "从", defaultValue = "千米/时", choices = listOf("米/秒", "千米/时", "英里/时", "节")),
                f("to", "到", defaultValue = "米/秒", choices = listOf("米/秒", "千米/时", "英里/时", "节"))),
            a("convert" to "换算")),
        ToolSpec("duration", "时间单位换算", "秒、分、时、天、周互转", ToolCategory.CONVERT,
            listOf(f("value", "数值", defaultValue = "90", keyboard = FieldKeyboard.DECIMAL),
                f("from", "从", defaultValue = "分钟", choices = listOf("毫秒", "秒", "分钟", "小时", "天", "周")),
                f("to", "到", defaultValue = "小时", choices = listOf("毫秒", "秒", "分钟", "小时", "天", "周"))),
            a("convert" to "换算")),

        ToolSpec("text_stats", "文本统计", "统计字符、字数、行数和 UTF-8 字节数", ToolCategory.TEXT,
            listOf(f("text", "文本", "输入或粘贴文本", "星辰工具箱\n欢迎使用", multiline = true)),
            a("analyze" to "统计")),
        ToolSpec("dedup", "行去重", "按行去重，可保留空行和原有顺序", ToolCategory.TEXT,
            listOf(f("text", "文本", "每行一项", "苹果\n香蕉\n苹果\n", multiline = true),
                f("preserveOrder", "保留原顺序", defaultValue = "是", choices = listOf("是", "否")),
                f("keepEmpty", "保留空行", defaultValue = "否", choices = listOf("是", "否"))),
            a("deduplicate" to "去重")),
        ToolSpec("replace", "查找替换", "支持普通文本替换，可选忽略大小写", ToolCategory.TEXT,
            listOf(f("text", "原文", "输入待处理文本", "Hello 星辰", multiline = true),
                f("find", "查找内容", defaultValue = "星辰"),
                f("replacement", "替换为", defaultValue = "工具箱"),
                f("ignoreCase", "忽略大小写", defaultValue = "否", choices = listOf("否", "是"))),
            a("replace" to "替换")),
        ToolSpec("sort", "文本排序", "逐行排序，可保留空行", ToolCategory.TEXT,
            listOf(f("text", "文本", "每行一项", "梨\n苹果\n香蕉", multiline = true),
                f("order", "排序方式", defaultValue = "升序", choices = listOf("升序", "降序")),
                f("keepEmpty", "保留空行", defaultValue = "否", choices = listOf("是", "否"))),
            a("sort" to "排序")),
        ToolSpec("case", "大小写转换", "切换大小写或转换常见命名格式", ToolCategory.TEXT,
            listOf(f("text", "文本", "例如 hello_world", "helloWorld", multiline = true),
                f("mode", "转换方式", defaultValue = "大写", choices = listOf("大写", "小写", "标题式", "驼峰", "蛇形"))),
            a("convert" to "转换")),

        ToolSpec("base64", "Base64", "以 UTF-8 文本进行编码或严格解码", ToolCategory.DEVELOP,
            listOf(f("text", "文本", "UTF-8 输入或 Base64", "星辰工具箱", multiline = true)),
            a("encode" to "编码", "decode" to "解码")),
        ToolSpec("url", "URL 编码", "按 UTF-8 对 URL 参数进行编码或解码", ToolCategory.DEVELOP,
            listOf(f("text", "文本", "例如 中文与空格", "星辰 工具", multiline = true)),
            a("encode" to "编码", "decode" to "解码")),
        ToolSpec("json", "JSON 工具", "美化、压缩或校验 JSON", ToolCategory.DEVELOP,
            listOf(f("json", "JSON", "输入 JSON 对象、数组或标量", "{\"name\":\"星辰\",\"ok\":true}", multiline = true)),
            a("pretty" to "美化", "minify" to "压缩", "validate" to "校验")),
        ToolSpec("unicode", "Unicode 转义", "支持补充平面字符和 UTF-16 代理对", ToolCategory.DEVELOP,
            listOf(f("text", "文本或转义串", "例如 星辰 😀 或 \\u661F", "星辰 😀", multiline = true)),
            a("encode" to "转义", "decode" to "还原")),
        ToolSpec("hash", "摘要计算", "计算文本摘要；摘要算法不等同于加密", ToolCategory.DEVELOP,
            listOf(f("text", "文本", "按 UTF-8 计算摘要", "星辰工具箱", multiline = true),
                f("algorithm", "算法", defaultValue = "SHA-256", choices = listOf("MD5", "SHA-1", "SHA-256", "SHA-512"))),
            a("digest" to "计算摘要")),
        ToolSpec("uuid", "UUID 批量生成", "生成 1–100 个随机 UUID v4", ToolCategory.DEVELOP,
            listOf(f("count", "数量", defaultValue = "5", keyboard = FieldKeyboard.NUMBER)),
            a("generate" to "生成")),
        ToolSpec("password", "随机密码", "使用 SecureRandom；可配置长度、字符集和去歧义", ToolCategory.DEVELOP,
            listOf(f("length", "长度（8–128）", defaultValue = "16", keyboard = FieldKeyboard.NUMBER),
                f("lower", "小写字母", defaultValue = "是", choices = listOf("是", "否")),
                f("upper", "大写字母", defaultValue = "是", choices = listOf("是", "否")),
                f("digits", "数字", defaultValue = "是", choices = listOf("是", "否")),
                f("symbols", "符号", defaultValue = "否", choices = listOf("否", "是")),
                f("avoidAmbiguous", "排除易混字符", defaultValue = "是", choices = listOf("是", "否"))),
            a("generate" to "生成密码")),
        ToolSpec("radix", "进制转换", "支持 2–36 进制的任意精度整数与负数", ToolCategory.DEVELOP,
            listOf(f("number", "整数", "例如 -FF", "12345678901234567890"),
                f("from", "源进制", defaultValue = "10", keyboard = FieldKeyboard.NUMBER),
                f("to", "目标进制", defaultValue = "16", keyboard = FieldKeyboard.NUMBER)),
            a("convert" to "转换")),
        ToolSpec("color", "颜色转换", "HEX、RGB、HSV 互转", ToolCategory.DEVELOP,
            listOf(f("hex", "HEX 颜色", "例如 #3A7BD5", "#3A7BD5"),
                f("rgb", "RGB", "例如 58,123,213", "58,123,213"),
                f("hsv", "HSV", "色相 0–360，饱和度/明度 0–100", "214,73,84")),
            a("hex_to_rgb" to "HEX → RGB", "rgb_to_hex" to "RGB → HEX",
                "hex_to_hsv" to "HEX → HSV", "hsv_to_hex" to "HSV → HEX")),

        ToolSpec("timestamp", "时间戳转换", "秒或毫秒时间戳与本机时区日期时间互转", ToolCategory.TIME,
            listOf(f("timestamp", "时间戳", "秒/毫秒；自动判断或指定单位", ""),
                f("datetime", "日期时间", "ISO-8601 或 yyyy-MM-dd HH:mm:ss", "2024-02-29 12:00:00"),
                f("unit", "时间戳单位", "自动适合常见时间戳；近 1970 年请显式指定", "自动", choices = listOf("自动", "秒", "毫秒"))),
            a("from_timestamp" to "时间戳转日期", "to_timestamp" to "日期转时间戳", "now" to "当前时间")),
        ToolSpec("date_diff", "日期间隔", "按日期计算相隔天数（不计时区时间）", ToolCategory.TIME,
            listOf(f("start", "开始日期", "yyyy-MM-dd", "2024-02-28"),
                f("end", "结束日期", "yyyy-MM-dd", "2024-03-01")),
            a("difference" to "计算间隔")),
        ToolSpec("random", "随机整数", "SecureRandom 区间抽样，端点均包含", ToolCategory.TIME,
            listOf(f("min", "最小值", defaultValue = "1", keyboard = FieldKeyboard.NUMBER),
                f("max", "最大值", defaultValue = "100", keyboard = FieldKeyboard.NUMBER),
                f("count", "数量（1–100）", defaultValue = "1", keyboard = FieldKeyboard.NUMBER)),
            a("generate" to "抽取")),
        ToolSpec("decision", "随机决定", "从候选项中随机选择一项", ToolCategory.TIME,
            listOf(f("options", "候选项", "每行一项，空行会忽略", "喝茶\n喝咖啡\n散步", multiline = true)),
            a("choose" to "帮我决定"))
    ) + ExtendedToolCatalog.tools + NativeToolCatalog.tools

    private val byId = tools.associateBy(ToolSpec::id)

    fun find(id: String): ToolSpec? = byId[id]
}
