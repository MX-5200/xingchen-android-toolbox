package app.xingchen.toolbox.features

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AiWireTest {
    @Test fun protocolsUseDistinctWireShapesAndNoImplicitStreaming() {
        val turns = listOf(AiTurn("user", "hello"), AiTurn("assistant", "hi"))
        val chat = AiWire.payload(AiProtocol.OPENAI_CHAT,"test",turns)
        assertEquals("hello",chat.getJSONArray("messages").getJSONObject(0).getString("content"))
        assertFalse(chat.getBoolean("stream"))
        assertTrue(AiWire.payload(AiProtocol.OPENAI_RESPONSES,"test",turns).has("input"))
        assertEquals(1024,AiWire.payload(AiProtocol.ANTHROPIC,"test",turns).getInt("max_tokens"))
        assertEquals("model",AiWire.payload(AiProtocol.GEMINI,"test",turns).getJSONArray("contents").getJSONObject(1).getString("role"))
    }
    @Test fun parsersReturnOnlyTextParts() {
        assertEquals("chat",AiWire.answer(AiProtocol.OPENAI_CHAT,JSONObject("""{"choices":[{"message":{"content":"chat"}}]}""")))
        assertEquals("response",AiWire.answer(AiProtocol.OPENAI_RESPONSES,JSONObject("""{"output":[{"content":[{"type":"output_text","text":"response"}]}]}""")))
        assertEquals("safe",AiWire.answer(AiProtocol.ANTHROPIC,JSONObject("""{"content":[{"type":"thinking","text":"hidden"},{"type":"text","text":"safe"}]}""")))
        assertEquals("gemini",AiWire.answer(AiProtocol.GEMINI,JSONObject("""{"candidates":[{"content":{"parts":[{"text":"gemini"}]}}]}""")))
    }
    @Test fun endpointsRejectSecretsAndUnsafeSchemes() {
        listOf("http://example.com/v1", "https://user:secret@example.com/v1", "https://example.com/v1?key=secret", "https://example.com/#key", "https://localhost/v1").forEach {
            try { AiWire.endpoint(it); fail("unsafe endpoint accepted") } catch (_: IllegalArgumentException) { }
        }
        assertEquals("https://example.com/v1/chat/completions",AiWire.endpoint("https://example.com/v1/chat/completions"))
    }
    @Test fun contextBudgetCountsUtf8AndKeepsCompleteRecentExchanges() {
        val history = listOf(AiTurn("user", "旧".repeat(100)), AiTurn("assistant", "长".repeat(100)), AiTurn("user", "问"), AiTurn("assistant", "答"))
        val context = AiWire.boundedContext(history, "新问题", 20)
        assertEquals(listOf("问", "答", "新问题"), context.map { it.text })
        assertTrue(context.sumOf { it.text.toByteArray(Charsets.UTF_8).size } <= 20)
        assertEquals("user", context.first().role)
        try { AiWire.boundedContext(emptyList(), "长".repeat(10), 20); fail("oversized prompt accepted") } catch (_: IllegalArgumentException) { }
    }
    @Test fun failedProviderResponseCannotMasqueradeAsAnswer() {
        val root = JSONObject("""{"status":"failed","output":[{"content":[{"type":"output_text","text":"partial"}]}]}""")
        try { AiWire.answer(AiProtocol.OPENAI_RESPONSES, root); fail("failed output accepted") } catch (_: IllegalArgumentException) { }
        val error = JSONObject("""{"error":{"message":"secret provider detail"},"choices":[{"message":{"content":"partial"}}]}""")
        try { AiWire.answer(AiProtocol.OPENAI_CHAT, error); fail("error accepted") } catch (e: IllegalArgumentException) { assertFalse(e.message.orEmpty().contains("secret")) }
    }
    @Test fun emptyModelOutputCannotBeReportedAsSuccessful() {
        AiProtocol.entries.forEach { try { AiWire.answer(it,JSONObject()); fail("empty output accepted") } catch (_: IllegalArgumentException) { } }
    }
}
