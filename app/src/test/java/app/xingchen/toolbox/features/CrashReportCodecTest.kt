package app.xingchen.toolbox.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashReportCodecTest {
    @Test fun sanitizerRedactsCommonPersonalSecretsAndPaths() {
        val clean = CrashReportCodec.sanitize(
            "open https://example.test/private?q=1 user@example.test\n" +
                "Authorization: Bearer short-token\nProxy-Authorization: Basic proxy-secret\n" +
                "Cookie: session-secret; other=value; third=more-secret\n" +
                "Set-Cookie: sid=private-cookie; Path=/; HttpOnly\n" +
                "password=hunter2 api_key=private-key\n/data/user/0/app/private/file.bin"
        )
        assertTrue(clean.contains("[链接已隐藏]"))
        assertTrue(clean.contains("[邮箱已隐藏]"))
        assertTrue(clean.contains("[已隐藏]"))
        assertTrue(clean.contains("[文件路径已隐藏]"))
        assertFalse(clean.contains("user@example.test"))
        listOf("short-token", "proxy-secret", "session-secret", "other=value", "more-secret", "private-cookie", "hunter2", "private-key")
            .forEach { assertFalse("leaked: $it", clean.contains(it)) }
        assertFalse(clean.contains("/data/user/0/app/private/file.bin"))
    }

    @Test fun throwableReportIsBoundedAndHandlesCyclicCauses() {
        val error = IllegalStateException("failure" + "x".repeat(5000))
        val encoded = CrashReportCodec.throwable(error)
        assertTrue(encoded.startsWith("java.lang.IllegalStateException: "))
        assertTrue(encoded.contains("[长标识已隐藏]"))
        assertTrue(encoded.length <= CrashReportCodec.MAX_REPORT_CHARS)

        val cyclic = object : Throwable("cycle") {
            override val cause: Throwable? get() = this
        }
        assertTrue(CrashReportCodec.throwable(cyclic).contains("cycle"))
    }

    @Test fun sanitizerEnforcesReportSizeLimit() {
        assertTrue(CrashReportCodec.sanitize("x".repeat(CrashReportCodec.MAX_REPORT_CHARS + 100)).length <= CrashReportCodec.MAX_REPORT_CHARS)
    }

    @Test fun sanitizerScansLargeReportsWithoutQuadraticEmailMatching() {
        val prefix = "ordinary ".repeat(4500)
        val supplementaryLetter = String(Character.toChars(0x10400))
        val firstAddress = "first.last+tag@example.test"
        val secondAddress = "$supplementaryLetter@例子.测试"
        val clean = CrashReportCodec.sanitize("$prefix$firstAddress $secondAddress")
        assertTrue(clean.startsWith(prefix))
        assertFalse(clean.contains(firstAddress))
        assertFalse(clean.contains(secondAddress))
        assertEquals(2, clean.split("[邮箱已隐藏]").size - 1)

        val noEmail = "ordinary ".repeat(5000)
        assertEquals(noEmail, CrashReportCodec.sanitize(noEmail))
    }

    @Test fun sanitizerRemovesStandaloneAuthenticationAndFoldedMultiCookies() {
        val clean = CrashReportCodec.sanitize(
            "request failed: bEaReR standalone-bearer, then BASIC c2hvcnQ6c2VjcmV0\n" +
                "\"Authorization\": \"Bearer quoted-bearer\"\n" +
                "Cookie: first=first-cookie; second=second-cookie; third=third-cookie\r\n\tfourth=fourth-cookie\n" +
                "\"Set-Cookie\": \"sid=set-cookie-secret; Domain=private.test; Path=/private\"\n" +
                "Proxy-Authorization: Basic proxy-basic\n" +
                "ordinary diagnostic remains"
        )
        listOf("standalone-bearer", "c2hvcnQ6c2VjcmV0", "quoted-bearer", "first-cookie", "second-cookie", "third-cookie",
            "fourth-cookie", "set-cookie-secret", "private.test", "/private", "proxy-basic")
            .forEach { assertFalse("leaked: $it", clean.contains(it)) }
        assertTrue(clean.contains("ordinary diagnostic remains"))
    }

    @Test fun sanitizerRemovesQuotedEscapedMultilineAndVariantCredentials() {
        val clean = CrashReportCodec.sanitize(
            """{"token":"quoted, token; value", "password":"escaped\"password tail", "api key":"api key with spaces"}""" + "\n" +
                "accessToken=access-secret\nrefresh_token: refresh-secret\nID-TOKEN=id-secret\n" +
                "client_secret=client-secret\nsessionId=session-secret\n" +
                "password=unquoted secret with spaces\n" +
                "token=\"multiline-first\nmultiline-last\"\n" +
                "password=\"unterminated-first\nunterminated-last"
        )
        listOf("quoted, token; value", "escaped", "password tail", "api key with spaces", "access-secret", "refresh-secret", "id-secret",
            "client-secret", "session-secret", "unquoted secret with spaces", "multiline-first", "multiline-last", "unterminated-first", "unterminated-last")
            .forEach { assertFalse("leaked: $it", clean.contains(it)) }
    }

    @Test fun sanitizerRemovesEmailPathsWithSpacesAndOpaqueIdentifiers() {
        val uuid = "123e4567-e89b-12d3-a456-426614174000"
        val hex = "0123456789abcdef".repeat(2)
        val opaque = "private_" + "z9-_".repeat(20)
        val jwt = "eyJhbGciOiJub25lIn0.eyJzdWIiOiIxMjMifQ.c2lnbmF0dXJl"
        val clean = CrashReportCodec.sanitize(
            "mail first.last+tag@example.test and 用户@例子.测试\n" +
                "open /storage/emulated/0/My private folder/private file.txt\n" +
                "open /home/person/My private folder/private file.txt\n" +
                "path:/data/user/0/private-colon-path/file.bin\n" +
                "open C:\\Users\\person\\My private folder\\private file.txt\n" +
                "open \\\\server\\private share\\private file.txt\n" +
                "open file:///sdcard/My private folder/private file.txt\n" +
                "open content://private.authority/document/private file.txt\n" +
                "$uuid\n$hex\n$opaque\n$jwt"
        )
        listOf("first.last+tag@example.test", "用户@例子.测试", "private folder", "private file.txt", "person", "private share",
            "private.authority", "private-colon-path", uuid, hex, opaque, jwt).forEach { assertFalse("leaked: $it", clean.contains(it)) }
        assertTrue(clean.contains("[邮箱已隐藏]"))
        assertTrue(clean.contains("[文件路径已隐藏]"))
        assertTrue(clean.contains("[长标识已隐藏]"))
    }

    @Test fun sanitizerIsIdempotentAcrossStoredReportsAndExports() {
        val input = "Authorization: Bearer bearer-secret\nCookie: first=cookie-secret; second=other-secret\n" +
            "{\"token\":\"quoted secret\",\"password\":\"other secret\"}\n" +
            "user@example.test /sdcard/My private file.txt\n" + "z9-_".repeat(20)
        val once = CrashReportCodec.sanitize(input)
        assertEquals(once, CrashReportCodec.sanitize(once))
    }

    @Test fun sanitizerRedactsBeforeTruncatingAtTheReportBoundary() {
        val prefix = "ordinary diagnostic\n".repeat(2600).take(CrashReportCodec.MAX_REPORT_CHARS - 20) + "\n"
        val clean = CrashReportCodec.sanitize(prefix + "sensitiveIdentifier" + "x".repeat(100))
        assertFalse(clean.contains("sensitiveIdentifier"))
        assertTrue(clean.length <= CrashReportCodec.MAX_REPORT_CHARS)
    }

    @Test fun throwableRedactsBeforeShorteningItsMessage() {
        val message = "ordinary ".repeat(197) + "\n" + "sensitiveIdentifier" + "x".repeat(100)
        val clean = CrashReportCodec.throwable(IllegalStateException(message))
        assertFalse(clean.contains("sensitiveIdentifier"))
    }

    @Test fun throwableToleratesThrowingMessageAndCauseAccessors() {
        val hostile = object : Throwable() {
            override val message: String get() = throw NoClassDefFoundError("message accessor")
            override val cause: Throwable? get() = throw IllegalStateException("cause accessor")
        }
        val clean = CrashReportCodec.throwable(hostile)
        assertTrue(clean.isNotBlank())
        assertTrue(clean.length <= CrashReportCodec.MAX_REPORT_CHARS)
        assertFalse(clean.contains("message accessor"))
        assertFalse(clean.contains("cause accessor"))
    }

    @Test fun sanitizerBoundsLongUnterminatedQuotedValues() {
        val clean = CrashReportCodec.sanitize("password=\"" + "private ".repeat(CrashReportCodec.MAX_REPORT_CHARS))
        assertFalse(clean.contains("private"))
        assertTrue(clean.length <= CrashReportCodec.MAX_REPORT_CHARS)
    }
}
