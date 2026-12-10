package app.xingchen.toolbox.features

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

/** Pure validation/planning only; Android FFmpeg execution is a separate device acceptance gate. */
class LocalMediaLogicTest {
    private val source = LocalMediaInfo("video.mp4", 1024, 60_000, 1920, 1080, hasVideo = true, hasAudio = true)
    private fun bad(block: () -> Unit) {
        try { block(); fail("Expected IllegalArgumentException") }
        catch (error: IllegalArgumentException) { assertFalse(error.message.isNullOrBlank()) }
    }
    private fun plan(operation: LocalMediaOperation, end: Long = 10_000, edge: Int = 1280) =
        LocalMediaLogic.plan(source, LocalMediaRequest(operation, endMs = end, maxEdge = edge))

    @Test fun timesUseMillisecondsAndSupportThreeInputForms() {
        assertEquals(0L, LocalMediaLogic.parseTime("0"))
        assertEquals(12_345L, LocalMediaLogic.parseTime("12.345"))
        assertEquals(83_400L, LocalMediaLogic.parseTime("01:23.400"))
        assertEquals(3_683_400L, LocalMediaLogic.parseTime("1:01:23.400"))
        assertEquals(21_600_000L, LocalMediaLogic.parseTime("6:00:00"))
    }

    @Test fun timesRejectSignsUnicodeDecimalCommaScientificNotationAndOverflows() {
        listOf("", "-1", "+1", ".5", "1,5", "1e2", "NaN", "Infinity", "00:60", "1:60:00", "1:2:3:4", "1.0001",
            "999999999999999999999999", "6:00:00.001", "123; rm -rf /", "１").forEach { value -> bad { LocalMediaLogic.parseTime(value) } }
    }

    @Test fun timeFormattingIsStableAcrossDeviceLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            assertEquals("01:02:03.004", LocalMediaLogic.formatTime(3_723_004))
            val args = LocalMediaLogic.arguments(plan(LocalMediaOperation.VIDEO_TRIM), "/owned/input.bin", "/owned/output.mp4")
            assertEquals("0.000", args[args.indexOf("-ss") + 1])
            assertEquals("10.000", args[args.indexOf("-t") + 1])
        } finally { Locale.setDefault(previous) }
    }

    @Test fun sourceRejectsUnknownDurationEmptyFilesAndOversizePixels() {
        bad { LocalMediaLogic.validateSource(source.copy(bytes = 0)) }
        bad { LocalMediaLogic.validateSource(source.copy(bytes = LocalMediaLogic.MAX_INPUT_BYTES + 1)) }
        bad { LocalMediaLogic.validateSource(source.copy(durationMs = 0)) }
        bad { LocalMediaLogic.validateSource(source.copy(durationMs = LocalMediaLogic.MAX_SOURCE_DURATION_MS + 1)) }
        bad { LocalMediaLogic.validateSource(source.copy(width = 0)) }
        bad { LocalMediaLogic.validateSource(source.copy(width = 8193)) }
        bad { LocalMediaLogic.validateSource(source.copy(width = 8192, height = 8192)) }
        bad { LocalMediaLogic.validateSource(source.copy(rotation = 45)) }
        bad { LocalMediaLogic.validateSource(source.copy(hasVideo = false, hasAudio = false)) }
    }

    @Test fun sourceAcceptsExactByteLimitAndIndependentAudioTracks() {
        LocalMediaLogic.validateSource(source.copy(bytes = LocalMediaLogic.MAX_INPUT_BYTES))
        LocalMediaLogic.validateSource(source.copy(width = 0, height = 0, hasVideo = false))
    }

    @Test fun planRequiresAnActualRequestedTrack() {
        bad { LocalMediaLogic.plan(source.copy(hasVideo = false), LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM)) }
        bad { LocalMediaLogic.plan(source.copy(hasAudio = false), LocalMediaRequest(LocalMediaOperation.AUDIO_TRIM)) }
        bad { LocalMediaLogic.plan(source.copy(hasAudio = false), LocalMediaRequest(LocalMediaOperation.AUDIO_CONVERT)) }
    }

    @Test fun clipRangeMustBeInsideSourceAndAtLeastOneTenthSecond() {
        bad { LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM, startMs = -1)) }
        bad { LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM, startMs = 1000, endMs = 1000)) }
        bad { LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM, startMs = 1000, endMs = 999)) }
        bad { LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM, endMs = 60_001)) }
        bad { LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM, endMs = 99)) }
        assertEquals(100L, LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM, endMs = 100)).durationMs)
    }

    @Test fun longInputsMayBeTrimmedButAnIndividualExportIsLimited() {
        val long = source.copy(durationMs = 3_600_000)
        bad { LocalMediaLogic.plan(long, LocalMediaRequest(LocalMediaOperation.AUDIO_CONVERT)) }
        val segment = LocalMediaLogic.plan(long, LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM, 1_800_000, 3_600_000))
        assertEquals(LocalMediaLogic.MAX_CLIP_DURATION_MS, segment.durationMs)
    }

    @Test fun videoDimensionsNeverUpscaleAndRemainEven() {
        val large = plan(LocalMediaOperation.VIDEO_COMPRESS)
        assertEquals(1280, large.width)
        assertEquals(720, large.height)
        val small = LocalMediaLogic.plan(source.copy(width = 641, height = 481), LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM, maxEdge = 1920))
        assertEquals(640, small.width)
        assertEquals(480, small.height)
        assertEquals("video/mp4", large.mime)
        assertEquals("mp4", large.extension)
    }

    @Test fun rotationSwapsDisplayDimensionsBeforeScaling() {
        val portrait = LocalMediaLogic.plan(source.copy(rotation = 90), LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM))
        assertEquals(720, portrait.width)
        assertEquals(1280, portrait.height)
        val half = LocalMediaLogic.plan(source.copy(rotation = 180), LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM))
        assertEquals(1280, half.width)
        assertEquals(720, half.height)
    }

    @Test fun gifLimitsBoundDimensionsDurationFrameRateAndMemory() {
        val gif = LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.VIDEO_GIF, endMs = 15_000, maxEdge = 640, gifFps = 12))
        assertEquals(LocalMediaLogic.MAX_GIF_BYTES, gif.maxOutputBytes)
        assertEquals(640, gif.width)
        assertFalse(gif.hasAudio)
        assertEquals("image/gif", gif.mime)
        bad { LocalMediaLogic.plan(source, gif.request.copy(endMs = 15_001)) }
        bad { LocalMediaLogic.plan(source, gif.request.copy(gifFps = 13)) }
        bad { LocalMediaLogic.plan(source, gif.request.copy(maxEdge = 1280)) }
    }

    @Test fun unsupportedQualityBitrateAndEdgesFailBeforeNativeWork() {
        bad { LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM, crf = 17)) }
        bad { LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.VIDEO_COMPRESS, crf = 36)) }
        bad { LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.AUDIO_CONVERT, audioBitrateKbps = 127)) }
        bad { LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.VIDEO_COMPRESS, maxEdge = 8192)) }
    }

    @Test fun mp3AndM4aHaveDistinctExplicitEncoderAndMuxerContracts() {
        val m4a = LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.AUDIO_TRIM, endMs = 1000))
        val mp3 = LocalMediaLogic.plan(source, LocalMediaRequest(LocalMediaOperation.AUDIO_CONVERT, endMs = 1000, audioFormat = LocalAudioFormat.MP3))
        assertEquals("m4a", m4a.extension)
        assertEquals("audio/mp4", m4a.mime)
        assertEquals(setOf("aac"), LocalMediaLogic.requiredEncoders(m4a))
        assertEquals("mp3", mp3.extension)
        assertEquals("audio/mpeg", mp3.mime)
        assertEquals(setOf("libmp3lame"), LocalMediaLogic.requiredEncoders(mp3))
        assertTrue(LocalMediaLogic.arguments(m4a, "/t/in.bin", "/t/out.m4a").contains("ipod"))
        assertTrue(LocalMediaLogic.arguments(mp3, "/t/in.bin", "/t/out.mp3").contains("libmp3lame"))
    }

    @Test fun videoKeepsAudioWhenPresentAndNeverRequiresItWhenAbsent() {
        assertEquals(setOf("libx264", "aac"), LocalMediaLogic.requiredEncoders(plan(LocalMediaOperation.VIDEO_TRIM)))
        val silent = LocalMediaLogic.plan(source.copy(hasAudio = false), LocalMediaRequest(LocalMediaOperation.VIDEO_TRIM))
        assertEquals(setOf("libx264"), LocalMediaLogic.requiredEncoders(silent))
        val args = LocalMediaLogic.arguments(silent, "/t/input", "/t/out.mp4")
        assertTrue(args.contains("-an"))
        assertFalse(args.contains("0:a:0"))
    }

    @Test fun processArgumentsAreListValuesAndNeverShellCommands() {
        val input = "/owned/private input;literal.bin"
        val output = "/owned/output.mp4"
        val args = LocalMediaLogic.arguments(plan(LocalMediaOperation.VIDEO_COMPRESS), input, output)
        assertEquals(input, args[args.indexOf("-i") + 1])
        assertEquals(output, args.last())
        assertFalse(args.contains("sh"))
        assertFalse(args.contains("-y"))
        assertTrue(args.contains("-n"))
        assertEquals("file,pipe", args[args.indexOf("-protocol_whitelist") + 1])
        assertFalse(LocalMediaLogic.DEMUXERS.contains("hls"))
        assertFalse(LocalMediaLogic.DEMUXERS.contains("concat"))
        assertEquals("-1", args[args.indexOf("-map_metadata") + 1])
        assertTrue(args.indexOf("-ss") < args.indexOf("-i"))
        bad { LocalMediaLogic.arguments(plan(LocalMediaOperation.VIDEO_TRIM), "relative", output) }
        bad { LocalMediaLogic.arguments(plan(LocalMediaOperation.VIDEO_TRIM), input, input) }
        bad { LocalMediaLogic.arguments(plan(LocalMediaOperation.VIDEO_TRIM), "/t/\u0000", output) }
    }

    @Test fun gifUsesPerFramePaletteRatherThanBufferingAnEntireClip() {
        val args = LocalMediaLogic.arguments(plan(LocalMediaOperation.VIDEO_GIF, edge = 480), "/t/input", "/t/out.gif")
        val filter = args[args.indexOf("-filter_complex") + 1]
        assertTrue(filter.contains("stats_mode=single"))
        assertTrue(filter.contains("paletteuse=new=1"))
        assertTrue(filter.contains("fps=10"))
        assertFalse(args.contains("-c:a"))
    }

    @Test fun fullDecodeValidationIsStrictAndLocalOnly() {
        val args = LocalMediaLogic.verificationArguments("/owned/output.mp4")
        assertTrue(args.contains("-xerror"))
        assertTrue(args.contains("explode"))
        assertEquals("file,pipe", args[args.indexOf("-protocol_whitelist") + 1])
        assertEquals("null", args[args.indexOf("-f") + 1])
        bad { LocalMediaLogic.verificationArguments("http://example.test") }
    }

    @Test fun encoderTableParsingRequiresActualSixFlagEntries() {
        val raw = """
            Encoders:
             V..... = Video
             V....D libx264              libx264 H.264 encoder
             A..... aac                  AAC (Advanced Audio Coding)
             A....D libmp3lame           MP3 (MPEG audio layer 3)
             V..... gif                  GIF (Graphics Interchange Format)
            error libx265
        """.trimIndent()
        assertEquals(setOf("libx264", "aac", "libmp3lame", "gif"), LocalMediaLogic.encoders(raw))
    }

    @Test fun progressUsesMicrosecondKeyAndIgnoresAmbiguousOrInvalidValues() {
        assertEquals(1500L, LocalMediaLogic.progressTime("out_time_us=1500000"))
        assertNull(LocalMediaLogic.progressTime("out_time_ms=1500000"))
        assertNull(LocalMediaLogic.progressTime("out_time_us=-1"))
        assertNull(LocalMediaLogic.progressTime("out_time_us=N/A"))
        assertNull(LocalMediaLogic.progressTime("out_time_us=99999999999999999999999"))
    }

    @Test fun outputSizeCutoffsAndMissingDurationNeverPassAsCompleted() {
        LocalMediaLogic.validateOutputBytes(1024, LocalMediaLogic.MAX_OUTPUT_BYTES)
        bad { LocalMediaLogic.validateOutputBytes(0, LocalMediaLogic.MAX_OUTPUT_BYTES) }
        bad { LocalMediaLogic.validateOutputBytes(LocalMediaLogic.MAX_OUTPUT_BYTES, LocalMediaLogic.MAX_OUTPUT_BYTES) }
        bad { LocalMediaLogic.validateOutputBytes(LocalMediaLogic.MAX_OUTPUT_BYTES - 1, LocalMediaLogic.MAX_OUTPUT_BYTES) }
        bad { LocalMediaLogic.validateDuration(0, 10_000) }
        bad { LocalMediaLogic.validateDuration(4000, 10_000) }
        bad { LocalMediaLogic.validateDuration(20_000, 10_000) }
        LocalMediaLogic.validateDuration(10_050, 10_000)
    }

    private class CountingOutput : OutputStream() {
        var bytes = 0L
        var closed = false
        override fun write(value: Int) { bytes++ }
        override fun write(buffer: ByteArray, offset: Int, length: Int) { bytes += length }
        override fun close() { closed = true }
    }
    private class SizedInput(var remaining: Long) : InputStream() {
        var closed = false
        override fun read(): Int = if (remaining == 0L) -1 else { remaining--; 1 }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (remaining == 0L) return -1
            return minOf(remaining, length.toLong()).toInt().also { remaining -= it }
        }
        override fun close() { closed = true }
    }

    @Test fun copyStreamsWithoutOwningThemAndReportsExactBytes() {
        val input = ByteArrayInputStream("本机影音😀".toByteArray())
        val output = ByteArrayOutputStream()
        var reported = 0L
        val count = LocalMediaLogic.copyInput(input, output, progress = { reported = it })
        assertArrayEquals("本机影音😀".toByteArray(), output.toByteArray())
        assertEquals(output.size().toLong(), count)
        assertEquals(count, reported)
    }

    @Test fun copyAcceptsExactByteLimitWithABoundedBuffer() {
        val input = SizedInput(LocalMediaLogic.MAX_INPUT_BYTES)
        val output = CountingOutput()
        assertEquals(LocalMediaLogic.MAX_INPUT_BYTES, LocalMediaLogic.copyInput(input, output))
        assertFalse(input.closed)
        assertFalse(output.closed)
    }

    @Test fun copyRejectsOversizeBeforeWritingBeyondLimit() {
        val input = SizedInput(LocalMediaLogic.MAX_INPUT_BYTES + 1)
        val output = CountingOutput()
        bad { LocalMediaLogic.copyInput(input, output) }
        assertEquals(LocalMediaLogic.MAX_INPUT_BYTES, output.bytes)
    }

    @Test fun zeroByteBulkReadsMakeProgressUsingSingleByteFallback() {
        val input = object : InputStream() {
            var remaining = 3
            override fun read() = if (remaining-- > 0) 65 else -1
            override fun read(buffer: ByteArray, offset: Int, length: Int) = 0
        }
        val output = ByteArrayOutputStream()
        assertEquals(3L, LocalMediaLogic.copyInput(input, output))
        assertEquals("AAA", output.toString("UTF-8"))
    }

    @Test fun cancellationAfterReadPreventsThatChunkFromBeingWritten() {
        var cancelled = false
        val input = object : InputStream() {
            override fun read() = error("bulk expected")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int { cancelled = true; return 1 }
        }
        val output = CountingOutput()
        try {
            LocalMediaLogic.copyInput(input, output, { if (cancelled) throw CancellationException("cancel") })
            fail("cancel must propagate")
        } catch (_: CancellationException) { assertEquals(0L, output.bytes) }
    }

    @Test fun cancellationAtEofCannotReturnSuccess() {
        var reads = 0
        val input = object : InputStream() {
            override fun read() = error("bulk expected")
            override fun read(buffer: ByteArray, offset: Int, length: Int) = if (++reads == 1) 1 else -1
        }
        try {
            LocalMediaLogic.copyInput(input, CountingOutput(), { if (reads == 2) throw CancellationException("cancel") })
            fail("cancel must propagate")
        } catch (_: CancellationException) { assertEquals(2, reads) }
    }

    @Test fun emptyInputAndFailedReadsNeverReturnACompletedCopy() {
        bad { LocalMediaLogic.copyInput(ByteArrayInputStream(byteArrayOf()), CountingOutput()) }
        val input = object : InputStream() { override fun read(): Int = throw java.io.IOException("provider") }
        try { LocalMediaLogic.copyInput(input, CountingOutput()); fail("expected I/O failure") }
        catch (_: java.io.IOException) { }
    }
}
