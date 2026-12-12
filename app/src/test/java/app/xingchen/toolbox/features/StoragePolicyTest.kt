package app.xingchen.toolbox.features

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class StoragePolicyTest {
    @get:Rule val temporary = TemporaryFolder()
    @Test fun onlyKnownCacheRootsAreEligibleAndRecentWorkIsRetained() {
        val now = 100 * StoragePolicy.DAY
        val entries = listOf(
            StoragePolicy.Entry("content-text/one.txt", 20, now),
            StoragePolicy.Entry("xingchen-media/fresh.png", 30, now - 1000),
            StoragePolicy.Entry("xingchen-media/old.png", 40, now - StoragePolicy.HOUR),
            StoragePolicy.Entry("xingchen-pdf-tasks/old/in.pdf", 50, now - StoragePolicy.DAY),
            StoragePolicy.Entry("xingchen-pdf-tasks/current/in.pdf", 60, now - StoragePolicy.HOUR),
            StoragePolicy.Entry("content-books/import.txt", 70, now - 10 * StoragePolicy.DAY),
            StoragePolicy.Entry("xingchen-downloads/video.mp4", 80, now - 10 * StoragePolicy.DAY),
            StoragePolicy.Entry("database.sqlite", 90, now - 10 * StoragePolicy.DAY))
        assertEquals(listOf("content-text/one.txt"), StoragePolicy.candidates(entries, StoragePolicy.Group.READING, now).map { it.relative })
        assertEquals(listOf("xingchen-media/old.png"), StoragePolicy.candidates(entries, StoragePolicy.Group.OUTPUTS, now).map { it.relative })
        assertEquals(listOf("xingchen-pdf-tasks/old/in.pdf"), StoragePolicy.candidates(entries, StoragePolicy.Group.TASKS, now).map { it.relative })
        assertNull(StoragePolicy.group("content-books/import.txt"))
        assertNull(StoragePolicy.group("xingchen-downloads/video.mp4"))
    }
    @Test fun actualArchiveAndBatchStagingDirectoriesUseTaskRetention() {
        val now = 100 * StoragePolicy.DAY
        val entries = listOf(
            StoragePolicy.Entry("xingchen-archives/source-old.zip", 10, now - StoragePolicy.DAY),
            StoragePolicy.Entry("xingchen-archives/unpack/old.txt", 20, now - StoragePolicy.DAY),
            StoragePolicy.Entry("xingchen-batch-image/old/input.png", 30, now - StoragePolicy.DAY),
            StoragePolicy.Entry("xingchen-batch-image/current/input.png", 40, now - StoragePolicy.HOUR))
        assertEquals(entries.take(3), StoragePolicy.candidates(entries, StoragePolicy.Group.TASKS, now))
        assertEquals(StoragePolicy.Group.TASKS, StoragePolicy.group("xingchen-pdf-text-tasks/input.pdf"))
    }
    @Test fun scansNeverFollowSymbolicLinksOrEscapeCacheRoot() {
        val root = temporary.newFolder("cache")
        val outside = temporary.newFolder("private")
        File(outside, "secret.txt").writeText("private")
        File(root, "content-text").mkdir()
        File(root, "content-text/known.txt").writeText("cache")
        Files.createSymbolicLink(File(root, "content-text/linked").toPath(), outside.toPath())
        assertNull(StoragePolicy.checkedFile(root, "../private/secret.txt"))
        assertNull(StoragePolicy.checkedFile(root, "content-text/linked/secret.txt"))
        assertNull(StoragePolicy.checkedFile(root, outside.absolutePath))
        assertEquals(listOf("content-text/known.txt"), StoragePolicy.scan(root).map { it.relative })
        assertTrue(File(outside, "secret.txt").exists())
    }
    @Test fun timestampsFromFutureOrUnknownNeverGetCleaned() {
        val entries = listOf(StoragePolicy.Entry("xingchen-media/x", 10, 0), StoragePolicy.Entry("xingchen-media/y", 10, Long.MAX_VALUE))
        assertTrue(StoragePolicy.candidates(entries, StoragePolicy.Group.OUTPUTS, 10000).isEmpty())
    }
}
