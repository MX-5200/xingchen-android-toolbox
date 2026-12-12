package app.xingchen.toolbox.features

import org.junit.Assert.*
import org.junit.Test

class VoyageBookSourceCatalogTest {
    @Test fun strictAssetAuditUsesDisjointGroupsWithoutInflatingAdapterCount() {
        val catalog = VoyageBookSourceCatalog
        assertEquals(780, catalog.auditedSourceCount)
        assertEquals(780, catalog.auditGroups.sumOf { it.count })
        assertEquals(6, catalog.auditGroups.map { it.code }.distinct().size)
        assertEquals(263, catalog.candidateCount)
        assertEquals(1, catalog.reusedVoyageSourceCount)
        assertEquals(4, catalog.supplementalSourceCount)
        assertEquals(5, catalog.entries.size)
        assertTrue(catalog.auditedSourceCount > catalog.entries.size)
        assertTrue(catalog.summary.contains("候选尚未计为可用"))
    }

    @Test fun catalogOnlyReferencesRealIndependentProvidersAndPreservesOldIds() {
        val providers = ContentProviders.novelSources.associateBy { it.id }
        val expectedIds = setOf("qq", "gutenberg", "wikisource", "wikisource-en", "guwendao")
        assertEquals(expectedIds, VoyageBookSourceCatalog.adaptedSourceIds)
        VoyageBookSourceCatalog.entries.forEach { entry ->
            assertTrue(entry.canEnable)
            assertTrue(entry.reason.isNotBlank())
            assertEquals(entry.id, entry.sourceId)
            assertNotNull(providers[entry.sourceId])
            assertEquals(ContentKind.BOOK, providers.getValue(entry.sourceId!!).kind)
        }
        assertEquals(3, VoyageBookSourceCatalog.find("qq")!!.ordinal)
        assertNull(VoyageBookSourceCatalog.find("voyage-0001"))
        assertNull(VoyageBookSourceCatalog.find("https://example.org"))
    }

    @Test fun auditEvidenceIsCompleteAndHasNoImportedCredentialFieldsOrRules() {
        assertEquals(3185492, VoyageBookSourceCatalog.ORIGINAL_ASSET_BYTES)
        assertTrue(VoyageBookSourceCatalog.ORIGINAL_ASSET_SHA256.matches(Regex("[a-f0-9]{64}")))
        assertTrue(VoyageBookSourceCatalog.ORIGINAL_APK_SHA256.matches(Regex("[a-f0-9]{64}")))
        assertEquals(437, VoyageBookSourceCatalog.ENTRIES_WITH_ANY_SCRIPT)
        assertEquals(410, VoyageBookSourceCatalog.ENTRIES_WITH_CRITICAL_SCRIPT)
        assertTrue(VoyageBookSourceCatalog.auditGroups.all { it.reason.isNotBlank() && it.count > 0 })
        assertEquals(1, VoyageBookSourceCatalog.entries.count { it.fromVoyage })
        assertTrue(VoyageBookSourceCatalog.entries.filterNot { it.fromVoyage }.all { it.ordinal == null })
    }
}
