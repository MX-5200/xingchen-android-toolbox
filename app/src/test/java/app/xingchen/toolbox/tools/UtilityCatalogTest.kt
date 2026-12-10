package app.xingchen.toolbox.tools

import org.junit.Assert.*
import org.junit.Test

class UtilityCatalogTest {
    @Test fun imageUpgradePreservesStableIdAndNativeImageCategory() {
        val image = ToolCatalog.find("image_compress") ?: error("Missing image tool")
        assertTrue(image.nativePage)
        assertEquals(ToolCategory.IMAGE, image.category)
        assertTrue(image.subtitle.contains("WebP"))
        assertEquals(1, ToolCatalog.tools.count { it.id == "image_compress" })
    }

    @Test fun lineComparisonIsRegisteredOnceAsNativeTextTool() {
        val compare = ToolCatalog.find("text_compare") ?: error("Missing comparison tool")
        assertTrue(compare.nativePage)
        assertEquals(ToolCategory.TEXT, compare.category)
        assertTrue(compare.fields.isEmpty())
        assertEquals(1, ToolCatalog.tools.count { it.id == "text_compare" })
        assertTrue(NativeToolCatalog.tools.contains(compare))
    }

    @Test fun documentAndBatchImageWorkflowsAreReachableFromCatalog() {
        listOf("pdf_organize" to ToolCategory.OFFICE, "batch_image" to ToolCategory.IMAGE).forEach { (id, category) ->
            val tool = ToolCatalog.find(id) ?: error("Missing workflow: $id")
            assertTrue(tool.nativePage)
            assertEquals(category, tool.category)
            assertEquals(1, ToolCatalog.tools.count { it.id == id })
        }
    }

    @Test fun timestampRemainsInItsExistingCategoryWithoutDuplicateEntry() {
        assertEquals(1, ToolCatalog.tools.count { it.id == "timestamp" })
        assertEquals(ToolCategory.TIME, ToolCatalog.find("timestamp")!!.category)
        assertFalse(ToolCatalog.find("timestamp")!!.nativePage)
    }
}
