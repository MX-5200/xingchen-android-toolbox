package app.xingchen.toolbox.features

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NotebookCodecTest {
    private fun rejects(block: () -> Unit) {
        try { block(); fail("Expected a readable validation error") }
        catch (error: IllegalArgumentException) { assertTrue(error.message?.isNotBlank() == true) }
    }

    @Test fun backupRoundTripPreservesUnicodeTextAndStatesButAssignsNewIds() {
        val entry = LocalEntry(kind = "todo", title = "明天买茶 😀", body = "一行\n\"第二行\"\\路径", done = true, pinned = true, archived = true, due = "2028-02-29")
        val encoded = NotebookCodec.encode("todo", listOf(entry))
        val restored = NotebookCodec.decode(encoded, "todo").single()
        assertEquals(entry.title, restored.title)
        assertEquals(entry.body, restored.body)
        assertEquals(entry.done, restored.done)
        assertEquals(entry.pinned, restored.pinned)
        assertEquals(entry.archived, restored.archived)
        assertEquals(entry.due, restored.due)
        assertNotEquals(entry.id, restored.id)
        assertNotEquals(restored.id, NotebookCodec.decode(encoded, "todo").single().id)
    }

    @Test fun entireBackupIsValidatedBeforeAListIsReturned() {
        val json = JSONObject(NotebookCodec.encode("notes", listOf(LocalEntry(kind = "notes", title = "有效"))))
        json.getJSONArray("entries").put(JSONObject().put("title", "").put("body", "不可部分导入"))
        rejects { NotebookCodec.decode(json.toString(), "notes") }
    }

    @Test fun rejectsWrongKindVersionMissingEntriesAndMalformedJson() {
        val data = NotebookCodec.encode("notes", emptyList())
        rejects { NotebookCodec.decode(data, "todo") }
        rejects { NotebookCodec.decode(JSONObject(data).put("version", 99).toString(), "notes") }
        rejects { NotebookCodec.decode(JSONObject(data).apply { remove("entries") }.toString(), "notes") }
        rejects { NotebookCodec.decode("not json", "notes") }
    }

    @Test fun rejectsInvalidDatesAndNonBooleanStatesInsteadOfCoercing() {
        rejects { NotebookCodec.validate(LocalEntry(kind = "todo", title = "日期", due = "2025-02-29")) }
        val data = JSONObject(NotebookCodec.encode("notes", listOf(LocalEntry(kind = "notes", title = "便签"))))
        data.getJSONArray("entries").getJSONObject(0).put("done", "true")
        rejects { NotebookCodec.decode(data.toString(), "notes") }
        data.getJSONArray("entries").getJSONObject(0).put("done", true).put("body", JSONObject.NULL)
        rejects { NotebookCodec.decode(data.toString(), "notes") }
    }

    @Test fun validatesPerEntryAndAggregateLimitsInUtf8() {
        rejects { NotebookCodec.validate(LocalEntry(kind = "notes", title = " ")) }
        rejects { NotebookCodec.validate(LocalEntry(kind = "notes", title = "x".repeat(121))) }
        rejects { NotebookCodec.validate(LocalEntry(kind = "notes", title = "正文", body = "x".repeat(16001))) }
        rejects { NotebookCodec.encode("notes", List(501) { LocalEntry(kind = "notes", title = "a") }) }
        val many = List(30) { LocalEntry(kind = "notes", title = "汉字", body = "汉".repeat(16000)) }
        rejects { NotebookCodec.encode("notes", many) }
        assertEquals(4, NotebookCodec.contentBytes(LocalEntry(kind = "notes", title = "😀")))
    }

    @Test fun escapedBackupAtStorageLimitRemainsImportable() {
        val notes = List(60) { LocalEntry(kind = "notes", title = "便签$it", body = "\u0001".repeat(16000)) }
        val encoded = NotebookCodec.encode("notes", notes)
        assertTrue(encoded.length < NotebookCodec.MAX_BACKUP_CHARACTERS)
        val decoded = NotebookCodec.decode(encoded, "notes")
        assertEquals(notes.size, decoded.size)
        assertEquals(notes.last().body, decoded.last().body)
    }

    @Test fun markdownContainsTaskStateAndTextWithoutDroppingUnicode() {
        val result = NotebookCodec.markdown(listOf(LocalEntry(kind = "todo", title = "散步", done = true, due = "2027-01-01", body = "带水")))
        assertTrue(result.contains("- [x] 散步 (2027-01-01)"))
        assertTrue(result.contains("带水"))
    }

    @Test fun importingEmptyBackupIsAValidNoOp() {
        assertEquals(emptyList<LocalEntry>(), NotebookCodec.decode(NotebookCodec.encode("notes", emptyList()), "notes"))
    }
}
