package app.versecards.video

import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.versecards.appContainer
import app.versecards.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class VideoEngineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val colors = intArrayOf(Color.RED, Color.GREEN, Color.BLUE)
    private fun frames(duration: Long) = object : VideoFrameSource {
        override val width = 1080
        override val height = 1920
        override val durationMs = duration
        override fun frameKey(timeMs: Long) = (timeMs / 1000).toInt() % colors.size
        override fun drawFrame(canvas: Canvas, timeMs: Long) = canvas.drawColor(colors[frameKey(timeMs)])
    }

    private fun wav(): File {
        val rate = 16000
        val size = 5 * rate * 2
        val b = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(size + 36).put("WAVEfmt ".toByteArray()).putInt(16)
        b.putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(size)
        repeat(size / 2) { b.putShort((8000 * kotlin.math.sin(it * 2 * Math.PI * 440 / rate)).toInt().toShort()) }
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        return File.createTempFile("engine-", ".wav", dir).apply { writeBytes(b.array()) }
    }

    private fun formats(file: File): List<MediaFormat> {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(file.path)
            return (0 until ex.trackCount).map(ex::getTrackFormat)
        } finally { ex.release() }
    }

    @Test fun encodesThreeColorsAndExactDuration() = runBlocking {
        val f = File.createTempFile("engine-", ".mp4", context.cacheDir)
        val reader = MediaMetadataRetriever()
        try {
            H264VideoEncoder().encode(frames(3000), 30, f) {}
            val format = formats(f).single()
            assertEquals("video/avc", format.getString(MediaFormat.KEY_MIME))
            assertEquals(1080, format.getInteger(MediaFormat.KEY_WIDTH))
            assertEquals(1920, format.getInteger(MediaFormat.KEY_HEIGHT))
            assertTrue(abs(format.getLong(MediaFormat.KEY_DURATION) - 3000000) < 50000)
            reader.setDataSource(f.path)
            colors.forEachIndexed { i, color ->
                val bmp = reader.getFrameAtTime(i * 1000000L + 500000L, MediaMetadataRetriever.OPTION_CLOSEST)!!
                val pixel = bmp.getPixel(bmp.width / 2, bmp.height / 2)
                bmp.recycle()
                for (shift in listOf(0, 8, 16)) assertTrue(abs((pixel shr shift and 255) - (color shr shift and 255)) < 20)
            }
        } finally { reader.release(); f.delete() }
    }

    @Test fun cancelledEncodeRemovesPartialFile() = runBlocking {
        val f = File.createTempFile("cancel-", ".mp4", context.cacheDir)
        val job = launch { H264VideoEncoder().encode(frames(3000), 30, f) { cancel() } }
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(f.exists())
    }

    @Test fun importsFiveSecondSongAndExportsTwoSecondBandClip() = runBlocking {
        val song = wav()
        val container = context.appContainer
        val source = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", song)
        val imported = container.audio.import(source).getOrThrow()
        try {
            assertEquals(5000L, imported.durationMs)
            val cards = listOf("First", "Second", "Third").map { Card(it, listOf(it)) }
            val project = Project(id = "video-engine", title = "Engine check", cards = cards, globalStyle = CardStyle.BAND_PRESET,
                video = VideoSettings(audioFileName = imported.fileName, audioDurationMs = imported.durationMs, startMs = 1000,
                    endMs = 3000, cardTimings = VideoTimeline.spaceEvenly(cards, 1000, 3000)))
            val manager = container.videoExportManager
            manager.render(project)
            val state = manager.awaitFinished(project.id)
            assertTrue(state.toString(), state is VideoStatus.Done)
            val gallery = (state as VideoStatus.Done).galleryUri!!
            try {
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(context, gallery, null)
                    val tracks = (0 until extractor.trackCount).map(extractor::getTrackFormat)
                    assertEquals(setOf("video/avc", "audio/mp4a-latm"), tracks.map { it.getString(MediaFormat.KEY_MIME) }.toSet())
                    // The audio is cut at the exact excerpt length, so neither track may run past it by a buffer.
                    // MediaExtractor's AAC duration includes the encoder's priming samples; leave them out.
                    tracks.forEach {
                        val delayUs = if (it.containsKey(MediaFormat.KEY_ENCODER_DELAY))
                            it.getInteger(MediaFormat.KEY_ENCODER_DELAY) * 1_000_000L / it.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 0L
                        assertTrue(it.toString(), abs(it.getLong(MediaFormat.KEY_DURATION) - delayUs - 2000000) < 50000)
                    }
                } finally { extractor.release() }
            } finally { context.contentResolver.delete(gallery, null, null) }
        } finally { song.delete(); container.audio.delete(imported.fileName) }
    }

    @Test fun cancelledRenderCleansItsDirectoryBeforeRetry() = runBlocking {
        val manager = context.appContainer.videoExportManager
        val root = File(context.cacheDir, VideoExportManager.VIDEO_DIR)
        val earlier = root.listFiles().orEmpty().toSet()
        val project = Project(
            id = "cancel-render",
            cards = listOf(Card("one", listOf("One"))),
            video = VideoSettings(startMs = 0, endMs = 1000),
        )
        val cancellation = launch(Dispatchers.Unconfined) {
            withTimeout(180_000) {
                manager.status.first { it is VideoStatus.Running && it.projectId == project.id && it.phase == "Rendering frames" }
            }
            val partial = (root.listFiles().orEmpty().toSet() - earlier).single()
            manager.cancel()
            assertEquals(VideoStatus.Cancelled(project.id), manager.awaitFinished(project.id))
            assertFalse(manager.isRunning)
            assertFalse(partial.exists())
        }
        manager.render(project)
        cancellation.join()

        val empty = project.copy(id = "empty-render", cards = emptyList())
        manager.render(empty)
        assertEquals(VideoStatus.Failed(empty.id, "There are no cards to put in the video."), manager.awaitFinished(empty.id))
        assertFalse(manager.isRunning)
        manager.dismiss()
        assertEquals(VideoStatus.Idle, manager.status.value)
    }

    /** Two exports with the same display name must not replace or delete each other's share file. */
    @Test fun twoSameNameExportsKeepBothShareUrisReadable() = runBlocking {
        val manager = context.appContainer.videoExportManager
        val title = "A".repeat(80) // the timestamp is truncated away, so both exports get the same file name
        val cards = listOf("One", "Two").map { Card(it, listOf(it)) }
        fun project(n: Int) = Project(id = "share-cache-$n", title = title, cards = cards, globalStyle = CardStyle.BAND_PRESET,
            video = VideoSettings(startMs = 0, endMs = 1000, cardTimings = VideoTimeline.spaceEvenly(cards, 0, 1000)))
        suspend fun renderOnce(n: Int): VideoStatus.Done {
            val p = project(n)
            manager.render(p)
            val state = manager.awaitFinished(p.id)
            assertTrue(state.toString(), state is VideoStatus.Done)
            assertFalse(manager.isRunning)
            return state as VideoStatus.Done
        }
        val done = mutableListOf<VideoStatus.Done>()
        try {
            withContext(Dispatchers.Unconfined) {
                done += renderOnce(1)
                done += renderOnce(2)
            }
            val (first, second) = done
            assertEquals(first.fileName, second.fileName)
            assertNotEquals(first.shareUri, second.shareUri)
            for (uri in listOf(first.shareUri, second.shareUri)) {
                val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                assertTrue("empty share file for $uri", bytes.size > 1000)
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(context, uri, null)
                    assertEquals("video/avc", extractor.getTrackFormat(0).getString(MediaFormat.KEY_MIME))
                } finally { extractor.release() }
            }
        } finally {
            if (manager.isRunning) {
                manager.cancel()
                withTimeout(60000) { while (manager.isRunning) delay(50) }
            }
            done.mapNotNull { it.galleryUri }.forEach { context.contentResolver.delete(it, null, null) }
            manager.dismiss()
            assertEquals(VideoStatus.Idle, manager.status.value)
        }
    }

    private suspend fun VideoExportManager.awaitFinished(projectId: String): VideoStatus = withTimeout(180_000) {
        status.first {
            when (it) {
                is VideoStatus.Done -> it.projectId == projectId
                is VideoStatus.Failed -> it.projectId == projectId
                is VideoStatus.Cancelled -> it.projectId == projectId
                else -> false
            }
        }
    }
}
