package app.versecards.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VideoShareCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    private val hour = 60L * 60 * 1000

    private fun cache() = VideoShareCache(File(tmp.root, "video"))

    private fun File.ageTo(timeMs: Long) = apply { walkTopDown().forEach { it.setLastModified(timeMs) } }

    @Test fun newRenderDir_givesEachRenderItsOwnEmptyDirectory() {
        val cache = cache()
        val a = cache.newRenderDir()
        val b = cache.newRenderDir()
        assertNotEquals(a, b)
        assertTrue(a.isDirectory && b.isDirectory)
        File(a, "Song.mp4").writeText("first")
        File(b, "Song.mp4").writeText("second")
        assertEquals("first", File(a, "Song.mp4").readText())
        assertEquals("second", File(b, "Song.mp4").readText())
    }

    @Test fun prune_removesOnlyRendersOlderThanRetention() {
        val cache = cache()
        val now = 100 * 24 * hour
        val old = cache.newRenderDir().also { File(it, "a.mp4").writeText("x") }.ageTo(now - 25 * hour)
        val recent = cache.newRenderDir().also { File(it, "a.mp4").writeText("y") }.ageTo(now - 23 * hour)
        assertEquals(1, cache.prune(nowMs = now))
        assertFalse(old.exists())
        assertTrue(File(recent, "a.mp4").isFile)
    }

    @Test fun prune_neverRemovesTheKeptRender() {
        val cache = cache()
        val now = 100 * 24 * hour
        val active = cache.newRenderDir().ageTo(now - 48 * hour)
        assertEquals(0, cache.prune(nowMs = now, keep = active))
        assertTrue(active.isDirectory)
    }

    @Test fun prune_removesStaleLooseFilesFromOlderVersions() {
        val cache = cache()
        val now = 100 * 24 * hour
        val root = File(tmp.root, "video").apply { mkdirs() }
        val loose = File(root, "frames.mp4").apply { writeText("legacy") }.ageTo(now - 30 * hour)
        assertEquals(1, cache.prune(nowMs = now))
        assertFalse(loose.exists())
    }

    @Test fun prune_onMissingRootDoesNothing() {
        assertEquals(0, cache().prune(nowMs = 0))
    }
}
