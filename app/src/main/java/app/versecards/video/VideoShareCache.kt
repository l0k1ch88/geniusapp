package app.versecards.video

import java.io.File
import java.util.UUID

/**
 * Finished videos stay in the app cache so the share sheet (via FileProvider) can read them.
 * Every render gets its own subdirectory, so an older share URI keeps pointing at its own file
 * even when the next export has the same display name. Old renders are pruned separately.
 */
class VideoShareCache(private val root: File, private val retentionMs: Long = RETENTION_MS) {

    /** Creates a fresh, empty directory for one render. */
    fun newRenderDir(): File {
        root.mkdirs()
        val dir = File(root, "r-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}")
        check(dir.mkdirs()) { "Could not create the video folder." }
        return dir
    }

    /**
     * Deletes renders (and stray files from older app versions) whose newest file was modified
     * more than [retentionMs] before [nowMs]. [keep] is never deleted. Returns how many were removed.
     */
    fun prune(nowMs: Long = System.currentTimeMillis(), keep: File? = null): Int {
        val entries = root.listFiles() ?: return 0
        var removed = 0
        for (entry in entries) {
            if (keep != null && entry.absoluteFile == keep.absoluteFile) continue
            if (nowMs - newestModified(entry) <= retentionMs) continue
            if (entry.deleteRecursively()) removed++
        }
        return removed
    }

    private fun newestModified(entry: File): Long =
        entry.walkTopDown().maxOfOrNull { it.lastModified() } ?: entry.lastModified()

    companion object {
        /** Long enough for a share target to finish reading the file. */
        const val RETENTION_MS = 24L * 60 * 60 * 1000
    }
}
