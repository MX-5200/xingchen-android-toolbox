package app.xingchen.toolbox.features

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.Result
import com.google.zxing.client.result.WifiResultParser
import com.google.zxing.common.HybridBinarizer
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** These are JVM checks only; Android decoder/muxer/SAF playback require device acceptance. */
class UtilityEngineTest {
    private fun bad(block: () -> Unit) {
        try { block(); throw AssertionError("Expected IllegalArgumentException") }
        catch (error: IllegalArgumentException) { assertTrue(error.message?.isNotBlank() == true) }
    }

    private fun scanGenerated(text: String, size: Int = 768): String {
        val matrix = UtilityEngine.qrMatrix(text, size)
        val pixels = IntArray(matrix.width * matrix.height) { index ->
            if (matrix[index % matrix.width, index / matrix.width]) 0xff000000.toInt() else 0xffffffff.toInt()
        }
        return MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(matrix.width, matrix.height, pixels)))).text
    }

    @Test fun qrRoundTripsChineseEmojiAndUrl() {
        val content = "星辰工具箱 🌟\nhttps://example.com/a?q=测试&x=1#段落"
        assertEquals(content, scanGenerated(content))
    }

    @Test fun qrPreservesLeadingTrailingAndInternalWhitespace() {
        assertEquals("  a\tb\n末尾  ", scanGenerated("  a\tb\n末尾  "))
    }

    @Test fun qrUtf8ByteLimitIsNotACharacterCount() {
        assertNotNull(UtilityEngine.qrMatrix("中".repeat(600)))
        bad { UtilityEngine.qrMatrix("中".repeat(601)) }
        bad { UtilityEngine.qrMatrix("a".repeat(1801)) }
    }

    @Test fun qrRejectsEmptyInvisibleNullAndUnsafeDimensions() {
        bad { UtilityEngine.qrMatrix("") }
        bad { UtilityEngine.qrMatrix(" \n\t") }
        bad { UtilityEngine.qrMatrix("a\u0000b") }
        bad { UtilityEngine.qrMatrix("x", 255) }
        bad { UtilityEngine.qrMatrix("x", 2049) }
        assertEquals("x", scanGenerated("x", 256))
    }

    @Test fun wifiEscapesEveryReservedCharacterAndRoundTripsWithStandardParser() {
        val ssid = "家\\;,:\"网"
        val password = "pass\\;,:\"word"
        val payload = UtilityEngine.wifiPayload(ssid, password, WifiQrSecurity.WPA, true)
        assertTrue(payload.contains("S:家\\\\\\;\\,\\:\\\"网;"))
        val parsed = WifiResultParser().parse(Result(payload, null, null, BarcodeFormat.QR_CODE))
        assertNotNull(parsed)
        assertEquals(ssid, parsed.ssid)
        assertEquals(password, parsed.password)
        assertEquals("WPA", parsed.networkEncryption)
        assertTrue(parsed.isHidden)
        assertEquals(payload, scanGenerated(payload))
    }

    @Test fun wifiDoesNotTrimMeaningfulNetworkNameSpaces() {
        val payload = UtilityEngine.wifiPayload("  Home  ", "12345678", WifiQrSecurity.WPA, false)
        val parsed = WifiResultParser().parse(Result(payload, null, null, BarcodeFormat.QR_CODE))
        assertEquals("  Home  ", parsed.ssid)
        assertFalse(parsed.isHidden)
    }

    @Test fun wifiOpenNetworkNeverLeaksOldPassword() {
        val payload = UtilityEngine.wifiPayload("Guest", "old-password", WifiQrSecurity.OPEN, false)
        assertFalse(payload.contains("old-password"))
        assertFalse(payload.contains("P:"))
        val parsed = WifiResultParser().parse(Result(payload, null, null, BarcodeFormat.QR_CODE))
        assertEquals("nopass", parsed.networkEncryption)
        assertEquals("Guest", parsed.ssid)
    }

    @Test fun wifiSsidUsesUtf8OctetsAndRejectsControls() {
        assertNotNull(UtilityEngine.wifiPayload("中".repeat(10) + "ab", "12345678", WifiQrSecurity.WPA, false))
        bad { UtilityEngine.wifiPayload("中".repeat(11), "12345678", WifiQrSecurity.WPA, false) }
        bad { UtilityEngine.wifiPayload(" ", "12345678", WifiQrSecurity.WPA, false) }
        bad { UtilityEngine.wifiPayload("line\nname", "12345678", WifiQrSecurity.WPA, false) }
    }

    @Test fun wifiWpaPasswordBoundsAndRawPskAreValidated() {
        bad { UtilityEngine.wifiPayload("Home", "1234567", WifiQrSecurity.WPA, false) }
        assertNotNull(UtilityEngine.wifiPayload("Home", "a".repeat(63), WifiQrSecurity.WPA, false))
        assertNotNull(UtilityEngine.wifiPayload("Home", "A1".repeat(32), WifiQrSecurity.WPA, false))
        bad { UtilityEngine.wifiPayload("Home", "z".repeat(64), WifiQrSecurity.WPA, false) }
        bad { UtilityEngine.wifiPayload("Home", "1234\n5678", WifiQrSecurity.WPA, false) }
        bad { UtilityEngine.wifiPayload("Home", "中".repeat(22), WifiQrSecurity.WPA, false) }
    }

    @Test fun wifiWepAsciiAndHexKeysAreAcceptedButInvalidLengthsAreNot() {
        listOf("abcde", "abcdefghijklm", "0123456789", "a1".repeat(13)).forEach {
            assertNotNull(UtilityEngine.wifiPayload("Home", it, WifiQrSecurity.WEP, false))
        }
        bad { UtilityEngine.wifiPayload("Home", "123456", WifiQrSecurity.WEP, false) }
        bad { UtilityEngine.wifiPayload("Home", "z".repeat(10), WifiQrSecurity.WEP, false) }
        bad { UtilityEngine.wifiPayload("Home", "中文密码啊", WifiQrSecurity.WEP, false) }
    }

    @Test fun scanDimensionsNeverUpscaleAndBoundBothEdgeAndPixelBudget() {
        assertEquals(UtilityImageSize(640, 480), UtilityEngine.scanImageSize(640, 480))
        val large = UtilityEngine.scanImageSize(12000, 9000)
        assertTrue(large.width <= 2048 && large.height <= 2048)
        assertTrue(large.width.toLong() * large.height <= UtilityEngine.MAX_SCAN_PIXELS)
        assertTrue(kotlin.math.abs(large.width.toDouble() / large.height - 4.0 / 3) < .01)
        val lowMemory = UtilityEngine.scanImageSize(8000, 6000, 4096)
        assertTrue(lowMemory.width.toLong() * lowMemory.height <= 4096)
    }

    @Test fun scanHandlesThinImagesWithoutZeroSizedDecodedEdges() {
        assertEquals(UtilityImageSize(2048, 1), UtilityEngine.scanImageSize(65535, 1))
        assertEquals(UtilityImageSize(1, 2048), UtilityEngine.scanImageSize(1, 65535))
    }

    @Test fun scanRejectsDecompressionBombDimensionsAndUnsafeBudget() {
        bad { UtilityEngine.scanImageSize(Int.MAX_VALUE, Int.MAX_VALUE) }
        bad { UtilityEngine.scanImageSize(65535, 65535) }
        bad { UtilityEngine.scanImageSize(0, 400) }
        bad { UtilityEngine.scanImageSize(400, -1) }
        bad { UtilityEngine.scanImageSize(400, 400, 4095) }
        bad { UtilityEngine.scanImageSize(400, 400, UtilityEngine.MAX_SCAN_PIXELS + 1) }
    }

    @Test fun threeDigestsMatchPublishedAbcVectors() {
        val result = UtilityEngine.digestStream(ByteArrayInputStream("abc".toByteArray()))
        assertEquals(3L, result.bytes)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", result.sha256)
        assertEquals("900150983cd24fb0d6963f7d28e17f72", result.md5)
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", result.sha1)
    }

    @Test fun emptyFileHasRealDigestsRatherThanAnError() {
        val result = UtilityEngine.digestStream(ByteArrayInputStream(byteArrayOf()))
        assertEquals(0L, result.bytes)
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", result.sha256)
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", result.md5)
        assertEquals("da39a3ee5e6b4b0d3255bfef95601890afd80709", result.sha1)
    }

    @Test fun digestReadsOnlyOnceWithBoundedBufferAndReportsActualBytes() {
        val data = ByteArray(2 * 1024 * 1024 + 37) { (it % 251).toByte() }
        var bytesRead = 0L
        var maxReadRequest = 0
        var closed = false
        val source = object : ByteArrayInputStream(data) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                maxReadRequest = maxOf(maxReadRequest, len)
                return super.read(b, off, len).also { if (it > 0) bytesRead += it }
            }
            override fun close() { closed = true; super.close() }
        }
        val progress = mutableListOf<UtilityProgress>()
        val result = UtilityEngine.digestStream(source, totalBytes = 7, onProgress = { progress += it })
        assertEquals(data.size.toLong(), result.bytes)
        assertEquals(data.size.toLong(), bytesRead)
        assertTrue(maxReadRequest <= 64 * 1024)
        assertFalse(closed) // caller retains ownership; hashFile itself wraps the stream with use.
        assertEquals(UtilityProgress(0, 7), progress.first())
        assertEquals(UtilityProgress(data.size.toLong(), 7), progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> a.completed <= b.completed })
    }

    @Test fun digestToleratesAZeroLengthReadWithoutDroppingTheNextByte() {
        var first = true
        val source = object : ByteArrayInputStream("abc".toByteArray()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (first) { first = false; return 0 }
                return super.read(b, off, len)
            }
        }
        assertEquals("900150983cd24fb0d6963f7d28e17f72", UtilityEngine.digestStream(source).md5)
    }

    @Test fun digestCancellationStopsBeforeReadingTheWholeInput() {
        var checks = 0
        val source = ByteArrayInputStream(ByteArray(10 * 1024 * 1024))
        try {
            UtilityEngine.digestStream(source, checkCancelled = {
                if (++checks == 4) throw CancellationException("cancel test")
            })
            throw AssertionError("Cancellation must propagate")
        } catch (_: CancellationException) { assertTrue(source.available() > 9 * 1024 * 1024) }
    }

    @Test fun digestPropagatesReadErrorsInsteadOfReturningPartialHashes() {
        val source = object : InputStream() { override fun read(): Int = throw IOException("provider failed") }
        try { UtilityEngine.digestStream(source); throw AssertionError("Read error must propagate") }
        catch (error: IOException) { assertEquals("provider failed", error.message) }
    }

    @Test fun digestRejectsNegativeProviderSize() {
        bad { UtilityEngine.digestStream(ByteArrayInputStream(byteArrayOf()), totalBytes = -1) }
    }

    @Test fun hashComparisonInfersEveryAlgorithmAndIgnoresCaseAndWhitespace() {
        val result = UtilityEngine.digestStream(ByteArrayInputStream("abc".toByteArray()))
        listOf("SHA-256" to result.sha256, "MD5" to result.md5, "SHA-1" to result.sha1).forEach { (algorithm, value) ->
            val check = UtilityEngine.compareHash(value.uppercase().chunked(8).joinToString(" \n"), result)!!
            assertEquals(algorithm, check.algorithm)
            assertTrue(check.matches)
        }
    }

    @Test fun hashComparisonDistinguishesEmptyMalformedAndValidMismatches() {
        val result = UtilityEngine.digestStream(ByteArrayInputStream("abc".toByteArray()))
        assertNull(UtilityEngine.compareHash(" \n\t", result))
        bad { UtilityEngine.compareHash("g".repeat(64), result) }
        bad { UtilityEngine.compareHash("a".repeat(63), result) }
        bad { UtilityEngine.compareHash("SHA256: ${result.sha256}", result) }
        assertFalse(UtilityEngine.compareHash("0".repeat(64), result)!!.matches)
    }

    @Test fun audioSupportExplicitlyRejectsNonAacCodecs() {
        assertNull(UtilityEngine.aacUnsupportedReason("audio/mp4a-latm"))
        assertNull(UtilityEngine.aacUnsupportedReason("AUDIO/MP4A-LATM"))
        listOf("audio/opus", "audio/ac3", "audio/raw", "video/avc", "").forEach { mime ->
            val reason = UtilityEngine.aacUnsupportedReason(mime)
            assertTrue(reason?.contains("AAC") == true)
        }
    }

    @Test fun audioTimesNormalizeTheFirstSampleAndPermitEqualTimestamps() {
        assertEquals(0L, UtilityEngine.normalizedAudioTime(150000, 150000, 0))
        assertEquals(25000L, UtilityEngine.normalizedAudioTime(175000, 150000, 0))
        assertEquals(25000L, UtilityEngine.normalizedAudioTime(175000, 150000, 25000))
        assertEquals(Long.MAX_VALUE - 10, UtilityEngine.normalizedAudioTime(Long.MAX_VALUE, 10, 0))
    }

    @Test fun audioTimesRejectMissingNegativeAndBackwardsSamples() {
        bad { UtilityEngine.normalizedAudioTime(-1, 0, 0) }
        bad { UtilityEngine.normalizedAudioTime(0, -1, 0) }
        bad { UtilityEngine.normalizedAudioTime(0, 0, -1) }
        bad { UtilityEngine.normalizedAudioTime(100, 200, 0) }
        bad { UtilityEngine.normalizedAudioTime(230, 200, 31) }
    }
}
