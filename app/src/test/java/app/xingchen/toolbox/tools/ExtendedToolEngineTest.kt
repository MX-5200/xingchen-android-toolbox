package app.xingchen.toolbox.tools

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtendedToolEngineTest {
    private val ids = listOf("bmi", "loan", "compound", "statistics", "gcd_lcm", "fraction", "volume", "storage", "pressure", "energy", "power", "angle",
        "text_clean", "line_number", "html", "utf8_hex", "url_parse", "date_add", "workdays", "timezone")
    private fun run(id: String, action: String, vararg values: Pair<String, String>): ToolResult {
        val spec = ToolCatalog.find(id)!!
        return ToolEngine.run(id, action, spec.fields.associate { it.id to it.defaultValue } + mapOf(*values))
    }
    private fun tool(id: String, vararg values: Pair<String, String>) = run(id, ToolCatalog.find(id)!!.actions.first().id, *values)
    private fun detail(result: ToolResult, key: String) = result.details.first { it.first == key }.second
    private fun bad(block: () -> Unit) {
        try { block(); throw AssertionError("Expected a readable IllegalArgumentException") }
        catch (error: IllegalArgumentException) { assertTrue(error.message?.isNotBlank() == true) }
    }
    @Test fun everyAddedToolHasAValidDefaultExampleAndStableUniqueFields() {
        assertEquals(ids, ToolCatalog.tools.filterNot { it.nativePage }.drop(28).map { it.id })
        ids.forEach { id ->
            val spec = ToolCatalog.find(id)!!
            assertEquals(spec.fields.size, spec.fields.map { it.id }.distinct().size)
            assertTrue(spec.fields.all { it.defaultValue.isNotBlank() })
            assertTrue(spec.fields.all { it.choices.isEmpty() || it.defaultValue in it.choices })
            val result = tool(id)
            assertTrue("$id default result", result.value.isNotBlank())
            assertFalse(result.value.contains("NaN"))
            assertFalse(result.value.contains("Infinity"))
            assertTrue(result.value.length <= 100_000)
        }
    }
    @Test fun dispatcherRejectsUnknownActionsAndExcessiveInput() {
        bad { run("bmi", "unknown") }
        bad { tool("html", "text" to "x".repeat(100_001)) }
        bad { ToolEngine.run("unknown", "calculate", emptyMap()) }
    }
    @Test fun bmiUsesAdultReferenceAndUnroundedThresholds() {
        assertEquals("22.49", tool("bmi").value)
        val threshold = tool("bmi", "height" to "200", "weight" to "100")
        assertEquals("25.00", threshold.value)
        assertTrue(detail(threshold, "WHO 成人参考").contains("超重"))
        assertTrue(detail(threshold, "说明").contains("不作诊断"))
    }
    @Test fun bmiRejectsImpossibleValuesAndNonFiniteNumbers() {
        listOf("0", "-1", "251", "NaN", "Infinity", "1e9999").forEach { bad { tool("bmi", "height" to it) } }
        bad { tool("bmi", "weight" to "501") }
        bad { tool("bmi", "weight" to "0") }
    }
    @Test fun loanMatchesKnownAmortizedPayment() {
        val result = tool("loan", "principal" to "100000", "rate" to "6", "months" to "12")
        assertEquals("8606.64", result.value)
        assertEquals("103279.72", detail(result, "总还款（元）"))
        assertEquals("3279.72", detail(result, "总利息（元）"))
    }
    @Test fun loanZeroRateDoesNotDivideByZeroOrAccumulateRoundedPayments() {
        val result = tool("loan", "principal" to "1000", "rate" to "0", "months" to "3")
        assertEquals("333.33", result.value)
        assertEquals("1000.00", detail(result, "总还款（元）"))
        assertEquals("0.00", detail(result, "总利息（元）"))
    }
    @Test fun loanRemainsStableForTinyRatesAndOneMonth() {
        assertEquals("100.00", tool("loan", "principal" to "1200", "rate" to "1e-90", "months" to "12").value)
        assertEquals("101.00", tool("loan", "principal" to "100", "rate" to "12", "months" to "1").value)
    }
    @Test fun loanRejectsInvalidTermsRatesAndPrincipal() {
        listOf("0", "-1", "1201", "12.5", "999999999999999999").forEach { bad { tool("loan", "months" to it) } }
        listOf("-1", "100.1", "NaN").forEach { bad { tool("loan", "rate" to it) } }
        listOf("0", "-1", "1000000000001").forEach { bad { tool("loan", "principal" to it) } }
    }
    @Test(timeout = 10000) fun loanMaximumTermIsBoundedAndFinite() {
        val result = tool("loan", "principal" to "1000000000000", "rate" to "100", "months" to "1200")
        assertTrue(result.value.toBigDecimal().signum() > 0)
        assertTrue(result.value.length < 100)
    }
    @Test fun annualCompoundUsesNoContributionsAndAllowsLosses() {
        val result = tool("compound")
        assertEquals("16288.95", result.value)
        assertEquals("6288.95", detail(result, "累计收益（元）"))
        assertTrue(detail(result, "计算口径").contains("不含定投"))
        assertEquals("25.00", tool("compound", "principal" to "100", "rate" to "-50", "years" to "2").value)
    }
    @Test fun compoundHandlesZeroYearsZeroPrincipalAndTotalLoss() {
        assertEquals("100.01", tool("compound", "principal" to "100.01", "rate" to "-100", "years" to "0").value)
        assertEquals("0.00", tool("compound", "principal" to "100", "rate" to "-100", "years" to "1").value)
        assertEquals("0.00", tool("compound", "principal" to "0", "rate" to "1000", "years" to "500").value)
    }
    @Test(timeout = 10000) fun compoundRejectsExcessiveGrowthWithoutHugeOutputs() {
        bad { tool("compound", "principal" to "1000000000000", "rate" to "1000", "years" to "500") }
        bad { tool("compound", "years" to "501") }
        bad { tool("compound", "rate" to "-100.01") }
        bad { tool("compound", "principal" to "-1") }
        bad { tool("compound", "rate" to "1e100000") }
    }
    @Test fun statisticsUsesPopulationDeviationAndMedian() {
        val result = tool("statistics", "numbers" to "1, 2;3\n4，5")
        assertEquals("3", result.value)
        assertEquals("3", detail(result, "中位数"))
        assertEquals(kotlin.math.sqrt(2.0), detail(result, "总体标准差").toDouble(), 1e-14)
        assertEquals("2.5", detail(tool("statistics", "numbers" to "4 1 3 2"), "中位数"))
    }
    @Test fun statisticsSupportsSingleValueAndExactCancellation() {
        val single = tool("statistics", "numbers" to "-7")
        assertEquals("-7", single.value)
        assertEquals("0", detail(single, "总体标准差"))
        assertEquals("0.3333333333333333333333333333333333", tool("statistics", "numbers" to "1e100 1 -1e100").value)
    }
    @Test fun statisticsAvoidsVarianceCancellationWithLargeCommonOffset() {
        val result = tool("statistics", "numbers" to "10000000000000000000000001 10000000000000000000000003")
        assertEquals("10000000000000000000000002", result.value)
        assertEquals("1", detail(result, "总体标准差"))
    }
    @Test fun statisticsSupportsTinyAndLargeFiniteScales() {
        val tiny = tool("statistics", "numbers" to "-1e-100 1e-100")
        assertEquals(0, detail(tiny, "总体标准差").toBigDecimal().compareTo("1e-100".toBigDecimal()))
        val large = tool("statistics", "numbers" to "-1e100 1e100")
        assertEquals(0, detail(large, "总体标准差").toBigDecimal().compareTo("1e100".toBigDecimal()))
    }
    @Test(timeout = 10000) fun statisticsBoundsCountAndRejectsMalformedOrHugeExponents() {
        val result = tool("statistics", "numbers" to List(10_000) { "1" }.joinToString(","))
        assertEquals("1", result.value)
        assertEquals("10000", detail(result, "数据个数"))
        bad { tool("statistics", "numbers" to List(10_001) { "1" }.joinToString(",")) }
        listOf("", " , ; ", "1 NaN 2", "1e101", "1e-101", "1e9999999", "--2", "0xFF").forEach { bad { tool("statistics", "numbers" to it) } }
    }
    @Test fun gcdAndLcmSupportNegativesAndAllZeroCases() {
        val result = tool("gcd_lcm", "a" to "-24", "b" to "36")
        assertEquals("12", detail(result, "最大公约数"))
        assertEquals("72", detail(result, "最小公倍数"))
        val allZero = tool("gcd_lcm", "a" to "0", "b" to "0")
        assertEquals("0", detail(allZero, "最大公约数"))
        assertEquals("0", detail(allZero, "最小公倍数"))
        val oneZero = tool("gcd_lcm", "a" to "0", "b" to "-27")
        assertEquals("27", detail(oneZero, "最大公约数"))
        assertEquals("0", detail(oneZero, "最小公倍数"))
    }
    @Test(timeout = 10000) fun integerToolsAccept256DigitsAndRejectLargerOrNonIntegerInputs() {
        val result = tool("gcd_lcm", "a" to "1" + "0".repeat(255), "b" to "9".repeat(256))
        assertTrue(detail(result, "最小公倍数").length <= 512)
        bad { tool("gcd_lcm", "a" to "9".repeat(257)) }
        bad { tool("gcd_lcm", "a" to "1.0") }
        bad { tool("fraction", "denominator" to "1e2") }
    }
    @Test fun fractionNormalizesSignsZeroAndWholeNumbers() {
        assertEquals("-3/4", tool("fraction").value)
        assertEquals("3/4", tool("fraction", "numerator" to "-42", "denominator" to "-56").value)
        assertEquals("0/1", tool("fraction", "numerator" to "0", "denominator" to "-99").value)
        assertEquals("3/1", tool("fraction", "numerator" to "75", "denominator" to "25").value)
        bad { tool("fraction", "denominator" to "0") }
    }
    @Test fun fractionKeepsArbitraryPrecisionRatherThanOverflowingLong() {
        val numerator = "1" + "0".repeat(100)
        val denominator = "2" + "0".repeat(100)
        assertEquals("1/2", tool("fraction", "numerator" to numerator, "denominator" to denominator).value)
    }
    @Test fun volumeDistinguishesUsAndImperialGallons() {
        assertEquals("1000", tool("volume").value)
        assertEquals("3.785411784", tool("volume", "value" to "1", "from" to "美制加仑", "to" to "升").value)
        assertEquals("4.54609", tool("volume", "value" to "1", "from" to "英制加仑", "to" to "升").value)
        assertEquals("0.028316846592", tool("volume", "value" to "1", "from" to "立方英尺", "to" to "立方米").value)
    }
    @Test fun storageDistinguishesSiIecAndBits() {
        assertEquals("1073.741824", tool("storage").value)
        assertEquals("0.95367431640625", tool("storage", "value" to "1", "from" to "MB", "to" to "MiB").value)
        assertEquals("1", tool("storage", "value" to "8", "from" to "bit", "to" to "B").value)
        assertEquals("8", tool("storage", "value" to "1", "from" to "B", "to" to "bit").value)
    }
    @Test fun pressureUsesCorrectDefinitionsAndAllowsSignedGaugeValues() {
        assertEquals("101.325", tool("pressure").value)
        assertEquals("133.322387415", tool("pressure", "value" to "1", "from" to "毫米汞柱", "to" to "帕斯卡").value)
        assertEquals("-1000", tool("pressure", "value" to "-1", "from" to "千帕", "to" to "帕斯卡").value)
    }
    @Test fun energyDistinguishesCaloriesAndElectricalUnits() {
        assertEquals("3600000", tool("energy").value)
        assertEquals("4.184", tool("energy", "value" to "1", "from" to "卡（热化学）", "to" to "焦耳").value)
        assertEquals("0.0000000000000000001602176634", tool("energy", "value" to "1", "from" to "电子伏", "to" to "焦耳").value)
    }
    @Test fun powerDistinguishesHorsepowerDefinitions() {
        assertEquals("1000", tool("power").value)
        assertEquals("735.49875", tool("power", "value" to "1", "from" to "公制马力", "to" to "瓦").value)
        assertEquals("745.69987158227022", tool("power", "value" to "1", "from" to "英制马力", "to" to "瓦").value)
    }
    @Test fun angleUsesPiAndPreservesSignedMultipleRevolutions() {
        assertEquals("3.141592653589793238462643383279503", tool("angle").value)
        assertEquals("-2", tool("angle", "value" to "-720", "from" to "度", "to" to "周").value)
        assertEquals("1", tool("angle", "value" to "3600", "from" to "角秒", "to" to "度").value)
        assertEquals("90", tool("angle", "value" to "100", "from" to "梯度", "to" to "度").value)
    }
    @Test fun conversionsRejectInvalidUnitsNonFiniteNumbersAndNegativeSizes() {
        listOf("volume", "storage", "pressure", "energy", "power", "angle").forEach { id ->
            bad { tool(id, "value" to "Infinity") }
            bad { tool(id, "from" to "unknown") }
            bad { tool(id, "value" to "1e101") }
        }
        bad { tool("volume", "value" to "-1") }
        bad { tool("storage", "value" to "-1") }
    }
    @Test fun textCleanHandlesUnicodeWhitespaceAndNormalizesNewlines() {
        val text = "\u00a0 a \t b \u3000\r\n\r\n c \t"
        assertEquals("a b\n\nc", tool("text_clean", "text" to text).value)
        assertEquals("a b c", tool("text_clean", "text" to text, "mode" to "压缩全部空白").value)
    }
    @Test fun deletingBlankLinesPreservesOtherLineContentsAndZeroWidthCharacters() {
        assertEquals(" a \nb", tool("text_clean", "text" to " a \r\n \t\r\nb\n", "mode" to "删除空白行").value)
        assertEquals("x\u200By", tool("text_clean", "text" to "x\u200By").value)
        assertEquals("", tool("text_clean", "text" to "\t \n", "mode" to "压缩全部空白").value)
        bad { tool("text_clean", "mode" to "unknown") }
    }
    @Test fun lineNumberRoundTripsBlankAndTrailingLines() {
        val numbered = tool("line_number", "text" to "a\n\nb\n", "start" to "7").value
        assertEquals("7. a\n8. \n9. b\n10. ", numbered)
        assertEquals("a\n\nb\n", run("line_number", "remove", "text" to numbered).value)
    }
    @Test fun removingLineNumbersDoesNotRemoveDecimalNumbersOrOrdinaryText() {
        assertEquals("a\nb\nc\n1.5 value\nunmarked", run("line_number", "remove", "text" to " 1. a\n2) b\n3、 c\n1.5 value\nunmarked").value)
    }
    @Test(timeout = 10000) fun lineNumbersBoundLinesStartAndOutput() {
        assertEquals("5000", detail(tool("line_number", "text" to List(5000) { "a" }.joinToString("\n")), "行数"))
        bad { tool("line_number", "text" to "\n".repeat(5000)) }
        bad { tool("line_number", "start" to "0") }
        bad { tool("line_number", "start" to "1000000001") }
        bad { tool("line_number", "text" to "a".repeat(100_000)) }
    }
    @Test fun htmlEscapesSpecialCharactersWithoutParsingMarkup() {
        assertEquals("&lt;&gt;&amp;&quot;&#39;", tool("html", "text" to "<>&\"'").value)
        assertEquals("<b>A&B</b>", run("html", "unescape", "text" to "&lt;b&gt;A&amp;B&lt;/b&gt;").value)
    }
    @Test fun htmlUnescapesCommonAndNumericEntitiesExactlyOneLayer() {
        assertEquals("😀 星 😀", run("html", "unescape", "text" to "&#128512; &#x661F; &#x1F600;").value)
        assertEquals("&lt; &unknown; &AMP; &amp &#65", run("html", "unescape", "text" to "&amp;lt; &unknown; &AMP; &amp &#65").value)
        assertEquals("\u00a0©€", run("html", "unescape", "text" to "&nbsp;&copy;&euro;").value)
    }
    @Test fun htmlRejectsInvalidNumericScalars() {
        listOf("&#0;", "&#xD800;", "&#1114112;", "&#x110000;", "&#-1;", "&#;", "&#xGG;", "&#" + "9".repeat(200) + ";").forEach {
            bad { run("html", "unescape", "text" to it) }
        }
    }
    @Test(timeout = 10000) fun htmlHasLinearScanningAndBoundedExpansion() {
        assertEquals("&".repeat(10_000), run("html", "unescape", "text" to "&".repeat(10_000)).value)
        bad { tool("html", "text" to "&".repeat(20_001)) }
    }
    @Test fun strictUtf8HexRoundTripsEmojiNullAndBom() {
        assertEquals("E6989FE8BEB0F09F9880", tool("utf8_hex").value)
        val text = "星辰😀\u0000\n"
        val encoded = tool("utf8_hex", "text" to text).value
        assertEquals(text, run("utf8_hex", "decode", "text" to encoded).value)
        assertEquals("\uFEFFA", run("utf8_hex", "decode", "text" to "EF BB BF 41").value)
        assertEquals("", tool("utf8_hex", "text" to "").value)
    }
    @Test fun hexAcceptsOnlyCompleteBytesAndAsciiByteSeparators() {
        assertEquals("中", run("utf8_hex", "decode", "text" to "e4 B8\tAd").value)
        listOf("F", "0x41", "E 4", "GG", "41\u00a042").forEach { bad { run("utf8_hex", "decode", "text" to it) } }
    }
    @Test fun hexRejectsOverlongSurrogateTruncatedAndOutOfRangeUtf8() {
        listOf("C080", "C0AF", "EDA080", "F4908080", "E4B8", "FF", "80").forEach { bad { run("utf8_hex", "decode", "text" to it) } }
        bad { tool("utf8_hex", "text" to "\uD800") }
        bad { tool("utf8_hex", "text" to "a".repeat(50_001)) }
    }
    @Test fun uriParsingPreservesEncodedComponentsAndNeverResolvesHosts() {
        val uri = "https://example.invalid:8443/a%2Fb?q=a+b&n=%E6%98%9F#top"
        val result = tool("url_parse", "url" to uri)
        assertEquals(uri, result.value)
        assertEquals("example.invalid", detail(result, "主机"))
        assertEquals("8443", detail(result, "端口"))
        assertEquals("/a%2Fb", detail(result, "原始路径"))
        assertEquals("q=a+b&n=%E6%98%9F", detail(result, "原始查询"))
    }
    @Test fun uriSupportsRelativeOpaqueAndIpv6Forms() {
        assertTrue(detail(tool("url_parse", "url" to "../a?x=1"), "类型").startsWith("相对"))
        assertEquals("user@example.com", detail(tool("url_parse", "url" to "mailto:user@example.com"), "原始方案内容"))
        assertTrue(detail(tool("url_parse", "url" to "https://[2001:db8::1]:443/"), "主机").contains("2001:db8::1"))
    }
    @Test fun uriRejectsMalformedEscapesHttpHostsPortsAndOversizedInputs() {
        listOf("https://example.com/%GG", "https://example.com/a b", "https:///a", "https://bad_host/", "https://example.com:99999/").forEach {
            bad { tool("url_parse", "url" to it) }
        }
        bad { tool("url_parse", "url" to "https://example.com/" + "a".repeat(8192)) }
    }
    @Test fun dateAdditionHandlesLeapYearsAndMonthEndClamping() {
        assertEquals("2024-02-29", tool("date_add").value)
        assertEquals("2025-02-28", tool("date_add", "date" to "2024-02-29", "amount" to "1", "unit" to "年").value)
        assertEquals("2024-03-01", tool("date_add", "date" to "2024-03-08", "amount" to "-1", "unit" to "周").value)
        assertEquals("2024-01-31", tool("date_add", "amount" to "0").value)
    }
    @Test fun dateAdditionRejectsInvalidDatesAmountsAndOverflowYears() {
        listOf("2023-02-29", "2024-02-30", "0000-01-01", "10000-01-01").forEach { bad { tool("date_add", "date" to it) } }
        bad { tool("date_add", "amount" to "1000001") }
        bad { tool("date_add", "unit" to "小时") }
        bad { tool("date_add", "date" to "9999-12-31", "amount" to "1", "unit" to "天") }
        bad { tool("date_add", "date" to "0001-01-01", "amount" to "-1", "unit" to "天") }
    }
    @Test fun workdaysExcludesStartIncludesEndAndDoesNotApplyHolidays() {
        assertEquals("5 天", tool("workdays").value)
        assertEquals("1 天", tool("workdays", "start" to "2024-03-01", "end" to "2024-03-04").value)
        assertEquals("0 天", tool("workdays", "start" to "2024-03-01", "end" to "2024-03-03").value)
        assertEquals("1 天", tool("workdays", "start" to "2024-04-30", "end" to "2024-05-01").value)
        assertTrue(detail(tool("workdays"), "口径").contains("不含法定节假日"))
    }
    @Test fun reverseWorkdaysUsesActualDirectionAndSameEndpointRule() {
        assertEquals("-5 天", tool("workdays", "start" to "2024-03-08", "end" to "2024-03-01").value)
        assertEquals("-1 天", tool("workdays", "start" to "2024-03-03", "end" to "2024-03-01").value)
        assertEquals("0 天", tool("workdays", "start" to "2024-03-03", "end" to "2024-03-03").value)
    }
    @Test(timeout = 10000) fun workdaysUsesConstantTimeForFullDateRange() {
        val result = tool("workdays", "start" to "0001-01-01", "end" to "9999-12-31")
        assertTrue(result.value.substringBefore(' ').toLong() in 2_000_000L..3_000_000L)
        bad { tool("workdays", "end" to "2024-02-30") }
    }
    @Test fun timezoneConvertsZoneIdsAndReportsOffsets() {
        val result = tool("timezone")
        assertEquals("2024-07-01T00:00:00-04:00", result.value)
        assertEquals("2024-07-01T04:00:00Z", detail(result, "UTC 时刻"))
        assertEquals("是", detail(result, "目标是否夏令时"))
    }
    @Test fun timezoneRejectsDstGapsRatherThanShiftingTime() {
        bad { tool("timezone", "datetime" to "2024-03-10 02:30:00", "from" to "America/New_York", "to" to "UTC") }
        bad { tool("timezone", "datetime" to "2011-12-30 12:00:00", "from" to "Pacific/Apia", "to" to "UTC") }
        bad { tool("timezone", "datetime" to "2024-10-06 02:15:00", "from" to "Australia/Lord_Howe", "to" to "UTC") }
    }
    @Test fun timezoneOverlapPolicySelectsActualEarlierOrLaterInstant() {
        val values = arrayOf("datetime" to "2024-11-03 01:30:00", "from" to "America/New_York", "to" to "UTC")
        val early = tool("timezone", *values, "overlap" to "较早时刻")
        val late = tool("timezone", *values, "overlap" to "较晚时刻")
        assertEquals("2024-11-03T05:30:00Z", early.value)
        assertEquals("2024-11-03T06:30:00Z", late.value)
        assertTrue(detail(early, "源时间重叠处理").contains("较早时刻"))
        bad { tool("timezone", *values, "overlap" to "拒绝重叠") }
    }
    @Test fun timezoneHandlesNonHourDstOverlap() {
        val values = arrayOf("datetime" to "2024-04-07 01:45:00", "from" to "Australia/Lord_Howe", "to" to "UTC")
        val early = Instant.parse(detail(tool("timezone", *values, "overlap" to "较早时刻"), "UTC 时刻"))
        val late = Instant.parse(detail(tool("timezone", *values, "overlap" to "较晚时刻"), "UTC 时刻"))
        assertEquals(1800L, late.epochSecond - early.epochSecond)
    }
    @Test fun timezoneRejectsBadDatesZoneIdsOffsetsAndUnsupportedPolicies() {
        listOf("2023-02-29 12:00:00", "2024-01-01 24:00:00", "2024-01-01T12:00:00+08:00", "0000-01-01 12:00:00").forEach {
            bad { tool("timezone", "datetime" to it) }
        }
        bad { tool("timezone", "from" to "Not/A_Zone") }
        bad { tool("timezone", "overlap" to "自动调整") }
        bad { tool("timezone", "datetime" to "0001-01-01 00:00:00", "from" to "UTC", "to" to "-01:00") }
        bad { tool("timezone", "datetime" to "9999-12-31 23:30:00", "from" to "UTC", "to" to "+01:00") }
    }
}
