package app.xingchen.toolbox.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolEngineTest {
    private fun run(id: String, action: String, vararg values: Pair<String, String>) =
        ToolEngine.run(id, action, mapOf(*values))

    private fun bad(block: () -> Unit) {
        try {
            block()
            throw AssertionError("预期抛出 IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Expected: invalid input is surfaced as a readable caller error.
        }
    }

    @Test fun catalogPreservesOriginalAlgorithmIdsAndHasRealNativeRoutes() {
        val original = listOf(
            "calculator", "percentage", "discount", "rmb", "length", "mass", "temperature", "area", "speed", "duration",
            "text_stats", "dedup", "replace", "sort", "case", "base64", "url", "json", "unicode", "hash", "uuid", "password", "radix", "color",
            "timestamp", "date_diff", "random", "decision"
        )
        val added = listOf("bmi", "loan", "compound", "statistics", "gcd_lcm", "fraction", "volume", "storage", "pressure", "energy", "power", "angle",
            "text_clean", "line_number", "html", "utf8_hex", "url_parse", "date_add", "workdays", "timezone")
        assertEquals(48, ToolCatalog.tools.count { !it.nativePage })
        assertEquals(NativeToolCatalog.tools, ToolCatalog.tools.filter { it.nativePage })
        assertEquals(original, ToolCatalog.tools.take(28).map { it.id })
        assertEquals(original + added, ToolCatalog.tools.filterNot { it.nativePage }.map { it.id })
        assertEquals(ToolCatalog.tools.size, ToolCatalog.tools.map { it.id }.distinct().size)
    }

    @Test fun everyToolHasActionsAndFields() {
        ToolCatalog.tools.forEach {
            assertTrue(it.title.isNotBlank())
            assertTrue(it.subtitle.isNotBlank())
            assertTrue(it.nativePage || it.fields.isNotEmpty())
            assertTrue(it.actions.isNotEmpty())
            assertEquals(it.actions.size, it.actions.map { action -> action.id }.distinct().size)
        }
        assertEquals(null, ToolCatalog.find("not-a-tool"))
    }

    @Test fun calculatorHonorsPrecedenceAndParentheses() {
        assertEquals("14", run("calculator", "calculate", "expression" to "2 + 3 * 4").value)
        assertEquals("20", run("calculator", "calculate", "expression" to "(2 + 3) * 4").value)
        assertEquals("-6", run("calculator", "calculate", "expression" to "-(2 + 4)").value)
    }

    @Test fun calculatorUsesExactFiniteDecimalArithmetic() {
        assertEquals("0.3", run("calculator", "calculate", "expression" to "0.1 + 0.2").value)
        assertEquals("0.125", run("calculator", "calculate", "expression" to "1 / 8").value)
        assertFalse(run("calculator", "calculate", "expression" to "1 / 3").value.contains("Infinity"))
    }

    @Test fun calculatorRejectsDivisionByZero() {
        bad { run("calculator", "calculate", "expression" to "1 / (2 - 2)") }
        bad { run("calculator", "calculate", "expression" to "0 ÷ 0") }
    }

    @Test fun calculatorRejectsMalformedAndExecutableExpressions() {
        bad { run("calculator", "calculate", "expression" to "1 + * 2") }
        bad { run("calculator", "calculate", "expression" to "1; System.exit(0)") }
        bad { run("calculator", "calculate", "expression" to "(1 + 2") }
    }

    @Test fun calculatorBoundsParenthesisNesting() {
        bad { run("calculator", "calculate", "expression" to "(".repeat(65) + "1" + ")".repeat(65)) }
    }

    @Test fun percentageActionsComputeValueRatioAndChange() {
        assertEquals("20", run("percentage", "percent_of", "value" to "80", "part" to "25").value)
        assertEquals("25%", run("percentage", "ratio", "part" to "1", "whole" to "4").value)
        assertEquals("-20%", run("percentage", "change", "part" to "80", "whole" to "100").value)
    }

    @Test fun percentageRejectsZeroDenominator() {
        bad { run("percentage", "ratio", "part" to "1", "whole" to "0") }
        bad { run("percentage", "change", "part" to "2", "whole" to "0") }
    }

    @Test fun discountExplainsFoldAndRoundsMoney() {
        val result = run("discount", "calculate", "price" to "199", "discount" to "75")
        assertEquals("149.25", result.value)
        assertEquals("7.5 折", result.details.first { it.first == "折扣" }.second)
    }

    @Test fun discountRejectsInvalidPercentAndNegativePrice() {
        bad { run("discount", "calculate", "price" to "10", "discount" to "101") }
        bad { run("discount", "calculate", "price" to "-1", "discount" to "50") }
    }

    @Test fun rmbMapsDigitNineWithoutOutOfBoundsAndHandlesFractions() {
        assertEquals("玖元玖角玖分玖厘", run("rmb", "convert", "amount" to "9.999").value)
        assertEquals("玖角玖分玖厘", run("rmb", "convert", "amount" to "0.999").value.substringAfter("元"))
    }

    @Test fun rmbRoundsToThreePlacesWithBigDecimal() {
        assertEquals("壹元零壹厘", run("rmb", "convert", "amount" to "1.0005").value)
        assertEquals("壹元整", run("rmb", "convert", "amount" to "1.0004").value)
    }

    @Test fun rmbCorrectlyReadsTenThousandsAndSeparatedGroups() {
        assertEquals("壹拾万元整", run("rmb", "convert", "amount" to "100000").value)
        assertEquals("壹亿零壹元整", run("rmb", "convert", "amount" to "100000001").value)
        assertEquals("壹拾玖元整", run("rmb", "convert", "amount" to "19").value)
    }

    @Test fun rmbSupportsNegativeAndRejectsOutOfRange() {
        assertEquals("负壹元贰角", run("rmb", "convert", "amount" to "-1.2").value)
        bad { run("rmb", "convert", "amount" to "1000000000000000") }
    }

    @Test fun lengthConversionUsesExactInternationalFootDefinition() {
        assertEquals("3.280839895013123", run("length", "convert", "value" to "1", "from" to "米", "to" to "英尺").value)
    }

    @Test fun massConversionRespectsChineseJin() {
        assertEquals("2", run("mass", "convert", "value" to "1", "from" to "千克", "to" to "市斤").value)
    }

    @Test fun temperatureConvertsNegativeCelsiusCorrectly() {
        assertEquals("14 华氏度", run("temperature", "convert", "value" to "-10", "from" to "摄氏度", "to" to "华氏度").value)
        assertEquals("-10 摄氏度", run("temperature", "convert", "value" to "14", "from" to "华氏度", "to" to "摄氏度").value)
    }

    @Test fun temperatureRejectsBelowAbsoluteZeroInEitherInputScale() {
        bad { run("temperature", "convert", "value" to "-274", "from" to "摄氏度", "to" to "开尔文") }
        bad { run("temperature", "convert", "value" to "-1", "from" to "开尔文", "to" to "摄氏度") }
    }

    @Test fun temperatureRoundTripsAbsoluteZero() {
        assertEquals("0 开尔文", run("temperature", "convert", "value" to "-273.15", "from" to "摄氏度", "to" to "开尔文").value)
    }

    @Test fun areaAndSpeedUnitsUseCorrectScales() {
        assertEquals("3", run("area", "convert", "value" to "2000", "from" to "平方米", "to" to "亩").value)
        assertEquals("10", run("speed", "convert", "value" to "36", "from" to "千米/时", "to" to "米/秒").value)
    }

    @Test fun durationConvertsMinutesToSeconds() {
        assertEquals("5400", run("duration", "convert", "value" to "90", "from" to "分钟", "to" to "秒").value)
    }

    @Test fun textStatsCountsEmojiAsOneCodePointAndUtf8Bytes() {
        val result = run("text_stats", "analyze", "text" to "A😀")
        assertEquals("2 个 Unicode 字符", result.value)
        assertEquals("3", result.details.first { it.first == "字符（UTF-16 单元）" }.second)
        assertEquals("5", result.details.first { it.first == "UTF-8 字节" }.second)
    }

    @Test fun deduplicateCanPreserveOrderAndExplicitBlankLines() {
        val result = run("dedup", "deduplicate", "text" to "a\n\nb\na", "preserveOrder" to "是", "keepEmpty" to "是")
        assertEquals("a\n\nb", result.value)
    }

    @Test fun deduplicateCanSortAndDiscardBlankLines() {
        assertEquals("a\nb", run("dedup", "deduplicate", "text" to "b\n\na\nb", "preserveOrder" to "否", "keepEmpty" to "否").value)
    }

    @Test fun replacementTreatsRegexMetacharactersLiterallyAndCountsMatches() {
        val result = run("replace", "replace", "text" to "a.b a.b", "find" to ".", "replacement" to "!")
        assertEquals("a!b a!b", result.value)
        assertEquals("2", result.details.first { it.first == "替换次数" }.second)
    }

    @Test fun replacementAllowsWhitespaceSearchButRejectsUnboundedExpansion() {
        assertEquals("x-y", run("replace", "replace", "text" to "x y", "find" to " ", "replacement" to "-").value)
        bad { run("replace", "replace", "text" to "a".repeat(100_000), "find" to "a", "replacement" to "x".repeat(10)) }
    }

    @Test fun titleCasePreservesOriginalWhitespace() {
        assertEquals("Hello  World\nAgain", run("case", "convert", "text" to "hello  WORLD\nagain", "mode" to "标题式").value)
    }

    @Test fun base64RoundTripsChineseAndEmojiUtf8() {
        val text = "星辰😀"
        val encoded = run("base64", "encode", "text" to text).value
        assertEquals(text, run("base64", "decode", "text" to encoded).value)
    }

    @Test fun base64RejectsMalformedAndInvalidUtf8() {
        bad { run("base64", "decode", "text" to "%%%") }
        bad { run("base64", "decode", "text" to "/w==") }
    }

    @Test fun urlEncodingUsesUtf8AndDecodesPlusSpace() {
        val encoded = run("url", "encode", "text" to "中文 空格+😀").value
        assertEquals("中文 空格+😀", run("url", "decode", "text" to encoded).value)
        assertEquals("%E4%B8%AD%E6%96%87+a%2Bb", run("url", "encode", "text" to "中文 a+b").value)
        bad { run("url", "decode", "text" to "%GG") }
        bad { run("url", "decode", "text" to "%") }
        bad { run("url", "decode", "text" to "%E4%B8") }
        bad { run("url", "decode", "text" to "%FF") }
    }

    @Test fun jsonPrettyAndMinifyRetainLongIntegerLexeme() {
        val input = "{\"n\":123456789012345678901234567890,\"ok\":true}"
        val minified = run("json", "minify", "json" to input).value
        assertEquals(input, minified)
        val pretty = run("json", "pretty", "json" to input).value
        assertTrue(pretty.contains("123456789012345678901234567890"))
        assertTrue(pretty.contains("\n"))
    }

    @Test fun jsonValidatesScalarAndNestedStructures() {
        assertEquals("JSON 格式有效", run("json", "validate", "json" to "[1, {\"a\":true}, null]").value)
        assertEquals("JSON 格式有效", run("json", "validate", "json" to "\"文本\"").value)
    }

    @Test fun jsonRejectsLenientOrgJsonSyntaxAndTrailingContent() {
        bad { run("json", "validate", "json" to "{a:1}") }
        bad { run("json", "validate", "json" to "{'a':1}") }
        bad { run("json", "validate", "json" to "[1,]") }
        bad { run("json", "validate", "json" to "true false") }
        bad { run("json", "validate", "json" to "01") }
    }

    @Test fun jsonRejectsExcessiveNesting() {
        bad { run("json", "validate", "json" to "[".repeat(130) + "0" + "]".repeat(130)) }
    }

    @Test fun unicodeRoundTripsSupplementaryEmojiAsUtf16Pair() {
        val encoded = run("unicode", "encode", "text" to "星辰😀").value
        assertEquals("\\u661F\\u8FB0\\uD83D\\uDE00", encoded)
        assertEquals("星辰😀", run("unicode", "decode", "text" to encoded).value)
    }

    @Test fun unicodeRejectsMalformedAndUnpairedSurrogateEscapes() {
        bad { run("unicode", "decode", "text" to "\\u+041") }
        bad { run("unicode", "decode", "text" to "\\u-001") }
        bad { run("unicode", "decode", "text" to "\\uD83D") }
        bad { run("unicode", "decode", "text" to "\\u12G4") }
    }

    @Test fun hashUsesKnownMd5DigestAndDescribesItAsDigest() {
        val result = run("hash", "digest", "text" to "abc", "algorithm" to "MD5")
        assertEquals("900150983cd24fb0d6963f7d28e17f72", result.value)
        assertTrue(result.details.any { it.second.contains("不等同于加密") })
    }

    @Test fun uuidBatchHonorsOneAndOneHundredLimits() {
        assertEquals(1, run("uuid", "generate", "count" to "1").value.lines().size)
        assertEquals(100, run("uuid", "generate", "count" to "100").value.lines().size)
        bad { run("uuid", "generate", "count" to "0") }
        bad { run("uuid", "generate", "count" to "101") }
    }

    @Test fun passwordMeetsEveryEnabledCategoryAndAvoidsAmbiguousChars() {
        val password = run("password", "generate", "length" to "24", "lower" to "是", "upper" to "是", "digits" to "是", "symbols" to "是", "avoidAmbiguous" to "是").value
        assertEquals(24, password.length)
        assertTrue(password.any { it in "abcdefghijkmnopqrstuvwxyz" })
        assertTrue(password.any { it in "ABCDEFGHJKLMNPQRSTUVWXYZ" })
        assertTrue(password.any { it in "23456789" })
        assertTrue(password.any { it in "!@#$%^&*()-_=+[]{}:,.?" })
        assertFalse(password.any { it in "0O1Il" })
    }

    @Test fun passwordRejectsEmptyCharsetAndInvalidLengths() {
        bad { run("password", "generate", "length" to "16", "lower" to "否", "upper" to "否", "digits" to "否", "symbols" to "否") }
        bad { run("password", "generate", "length" to "7") }
        bad { run("password", "generate", "length" to "129") }
    }

    @Test fun passwordAllowsExactMinimumLengthForFourCategories() {
        val result = run("password", "generate", "length" to "8", "lower" to "是", "upper" to "是", "digits" to "是", "symbols" to "是")
        assertEquals(8, result.value.length)
    }

    @Test fun radixHandlesNegativeArbitraryPrecisionIntegers() {
        val result = run("radix", "convert", "number" to "-123456789012345678901234567890", "from" to "10", "to" to "16")
        assertEquals("-18EE90FF6C373E0EE4E3F0AD2", result.value)
    }

    @Test fun radixRejectsInvalidDigitsAndBases() {
        bad { run("radix", "convert", "number" to "102", "from" to "2", "to" to "10") }
        bad { run("radix", "convert", "number" to "10", "from" to "1", "to" to "10") }
    }

    @Test fun colorConvertsHexAndRgbAndHsv() {
        assertEquals("58, 123, 213", run("color", "hex_to_rgb", "hex" to "#3A7BD5").value)
        assertEquals("#3A7BD5", run("color", "rgb_to_hex", "rgb" to "58,123,213").value)
        assertEquals("#FF0000", run("color", "hsv_to_hex", "hsv" to "0,100,100").value)
    }

    @Test fun colorRejectsOutOfRangeAndMalformedInput() {
        bad { run("color", "rgb_to_hex", "rgb" to "256,0,0") }
        bad { run("color", "hex_to_rgb", "hex" to "#xyz") }
        bad { run("color", "hsv_to_hex", "hsv" to "0,101,100") }
    }

    @Test fun timestampsSupportExplicitMillisNearUnixEpoch() {
        val result = run("timestamp", "from_timestamp", "timestamp" to "86400000", "unit" to "毫秒")
        assertEquals("86400000", result.details.first { it.first == "时间戳（毫秒）" }.second)
        assertTrue(result.details.first { it.first == "单位依据" }.second.contains("毫秒"))
        val fromDate = run("timestamp", "to_timestamp", "datetime" to "1970-01-02T00:00:00Z", "unit" to "毫秒")
        assertEquals("86400000", fromDate.value)
    }

    @Test fun timestampsReportAutomaticUnitInference() {
        val result = run("timestamp", "from_timestamp", "timestamp" to "1700000000", "unit" to "自动")
        assertTrue(result.details.first { it.first == "单位依据" }.second.contains("秒"))
    }

    @Test fun timestampRejectsInvalidDatesRatherThanNormalizingThem() {
        bad { run("timestamp", "to_timestamp", "datetime" to "2023-02-29 00:00:00", "unit" to "秒") }
        bad { run("timestamp", "to_timestamp", "datetime" to "2024-02-30 00:00:00", "unit" to "秒") }
        bad { run("timestamp", "to_timestamp", "datetime" to "2024-01-01 24:00:00", "unit" to "秒") }
    }

    @Test fun timestampAcceptsLeapDayStrictly() {
        val result = run("timestamp", "to_timestamp", "datetime" to "2024-02-29 12:00:00", "unit" to "秒")
        assertTrue(result.value.toLong() > 0)
    }

    @Test fun dateDifferenceHandlesLeapDayAndNegativeDirection() {
        assertEquals("2 天", run("date_diff", "difference", "start" to "2024-02-28", "end" to "2024-03-01").value)
        assertEquals("-2 天", run("date_diff", "difference", "start" to "2024-03-01", "end" to "2024-02-28").value)
    }

    @Test fun randomIncludesEndpointsAndHonorsCount() {
        assertEquals("7\n7\n7", run("random", "generate", "min" to "7", "max" to "7", "count" to "3").value)
        val result = run("random", "generate", "min" to "-3", "max" to "4", "count" to "100")
        assertEquals(100, result.value.lines().size)
        assertTrue(result.value.lines().all { it.toInt() in -3..4 })
    }

    @Test fun randomRejectsReversedRangeAndOutOfRangeCount() {
        bad { run("random", "generate", "min" to "5", "max" to "4", "count" to "1") }
        bad { run("random", "generate", "min" to "1", "max" to "2", "count" to "0") }
        bad { run("random", "generate", "min" to "1", "max" to "2", "count" to "101") }
    }

    @Test fun randomBoundsEndpointDigitsAndResultSize() {
        bad { run("random", "generate", "min" to "9".repeat(257), "max" to "9", "count" to "1") }
        val huge = run("random", "generate", "min" to "-" + "9".repeat(256), "max" to "9".repeat(256), "count" to "100")
        assertTrue(huge.value.length <= 30_000)
        val plus = "+" + "9".repeat(256)
        assertEquals("9".repeat(256), run("random", "generate", "min" to plus, "max" to plus, "count" to "1").value)
        bad { run("random", "generate", "min" to "+" + "9".repeat(257), "max" to "9", "count" to "1") }
        bad { run("random", "generate", "min" to "++1", "max" to "2", "count" to "1") }
    }

    @Test fun decisionIgnoresEmptyLinesAndReturnsAnActualChoice() {
        val result = run("decision", "choose", "options" to "\nTea\nCoffee\n")
        assertTrue(result.value == "Tea" || result.value == "Coffee")
        assertEquals("2", result.details.first { it.first == "候选项数" }.second)
    }

    @Test fun rmbBridgesSkippedFractionUnitsWithOneZero() {
        assertEquals("壹元零壹分", run("rmb", "convert", "amount" to "1.01").value)
        assertEquals("壹元零壹厘", run("rmb", "convert", "amount" to "1.001").value)
        assertEquals("壹元壹角零壹厘", run("rmb", "convert", "amount" to "1.101").value)
        assertEquals("零元壹厘", run("rmb", "convert", "amount" to "0.001").value)
    }

    @Test fun radixRejectsInputsAboveTheDocumentedDigitLimit() {
        bad { run("radix", "convert", "number" to "1".repeat(4097), "from" to "10", "to" to "2") }
        bad { run("radix", "convert", "number" to "-" + "1".repeat(4097), "from" to "10", "to" to "2") }
        assertEquals("1".repeat(4096), run("radix", "convert", "number" to "1".repeat(4096), "from" to "2", "to" to "2").value)
    }

    @Test fun allResultsAvoidNonFiniteLiteralStrings() {
        val result = run("speed", "convert", "value" to "1", "from" to "节", "to" to "英里/时")
        assertFalse(result.value.contains("NaN"))
        assertFalse(result.value.contains("Infinity"))
    }
}
