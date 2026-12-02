package app.versecards

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.versecards.export.ExportStatus
import app.versecards.export.ExportTarget
import app.versecards.lyrics.CardGenerator
import app.versecards.lyrics.CardOperations
import app.versecards.model.AspectRatio
import app.versecards.model.Background
import app.versecards.model.CardStyle
import app.versecards.model.Project
import app.versecards.model.SplitSettings
import app.versecards.model.TextEffect
import app.versecards.render.CardAnalyzer
import app.versecards.render.CardRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.abs

/** Runs on a device/emulator: real StaticLayout measurement, real PNG encoding, real FileProvider. */
@RunWith(AndroidJUnit4::class)
class RenderAndExportTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val container get() = context.appContainer
    private var counter = 0
    private val ops = CardOperations { "c${counter++}" }

    private val lyrics = """
        [Verse 1]
        Ще не вмерла України і слава, і воля 🇺🇦
        Ще нам, браття молодії, усміхнеться доля
        Згинуть наші вороженьки, як роса на сонці

        [Chorus]
        Hello hello 👋 hello
        Hello hello 👋 hello
        Emoji family 👩‍👩‍👧 stays intact
    """.trimIndent()

    private fun project(aspect: AspectRatio = AspectRatio.PORTRAIT_9_16, style: CardStyle = CardStyle(), background: Background = Background.DEFAULT): Project {
        val texts = CardGenerator.generate(lyrics, SplitSettings())
        return Project(id = "test-${aspect.name.lowercase()}", title = "Тест", artist = "Artist ✨", lyrics = lyrics, cards = ops.fromLines(texts), aspectRatio = aspect, globalStyle = style, background = background)
    }

    @Test
    fun overflowDetectionUsesRealTextLayout() {
        val p = project()
        CardAnalyzer.analyzeAll(p).values.forEach { assertFalse("default style should fit", it.overflow) }

        val huge = p.copy(globalStyle = CardStyle(fontSizePx = 160f, marginTop = 0.35f, marginBottom = 0.35f))
        assertTrue(CardAnalyzer.analyzeAll(huge).values.any { it.overflow })

        val longLine = p.copy(cards = ops.fromLines(listOf(listOf("word ".repeat(400).trim()))))
        val issues = CardAnalyzer.analyze(longLine, longLine.cards.single())
        assertTrue("one very long lyric line must overflow, not be cropped", issues.overflow)
    }

    @Test
    fun shareExportWritesNumberedPngsAtExactSizeForEveryRatio() = runBlocking {
        for (aspect in AspectRatio.entries) {
            val p = project(aspect)
            container.exportManager.exportForShare(p, asZip = false)
            assertNumberedPngs(p, awaitFinished(p.id))
            container.exportManager.dismiss()
            assertEquals(ExportStatus.Idle, container.exportManager.status.value)
        }
    }

    @Test
    fun shareExportCanRestartImmediatelyAfterSuccess() = runBlocking {
        val manager = container.exportManager
        val first = project(AspectRatio.PORTRAIT_9_16).copy(id = "immediate-first")
        val second = project(AspectRatio.SQUARE_1_1).copy(id = "immediate-second")
        // Resume on the publishing thread to retry from the terminal status emission.
        val retried = async(Dispatchers.Unconfined) {
            val finished = awaitFinished(first.id)
            assertTrue(finished.toString(), finished is ExportStatus.Succeeded)
            assertFalse(manager.isRunning)
            manager.exportForShare(second, asZip = false)
            awaitFinished(second.id)
        }
        manager.exportForShare(first, asZip = false)
        assertNumberedPngs(second, retried.await())
        assertFalse(manager.isRunning)
        manager.dismiss()
        assertEquals(ExportStatus.Idle, manager.status.value)
    }

    @Test
    fun cancellingShareExportClearsPartialFilesAndIgnoresOverlappingRequest() = runBlocking {
        val manager = container.exportManager
        val p = project().copy(id = "cancel-share", cards = ops.fromLines(listOf(listOf("One"), listOf("Two"))))
        val other = project(AspectRatio.SQUARE_1_1)
        val cancelled = async(Dispatchers.Unconfined) {
            withTimeout(60_000) {
                manager.status.first { it is ExportStatus.Running && it.projectId == p.id && it.done == 1 }
            }
            assertTrue(manager.isRunning)
            manager.exportForShare(other, asZip = false)
            manager.dismiss()
            assertEquals(ExportStatus.Running(p.id, ExportTarget.SHARE_IMAGES, 1, p.cards.size), manager.status.value)
            manager.cancel()
            awaitFinished(p.id)
        }
        manager.exportForShare(p, asZip = false)
        assertEquals(ExportStatus.Cancelled(p.id, 1, p.cards.size, null), cancelled.await())
        assertFalse(manager.isRunning)
        assertTrue(File(context.cacheDir, "share").list().isNullOrEmpty())
        manager.dismiss()
        assertEquals(ExportStatus.Idle, manager.status.value)
    }

    @Test
    fun zipShareExportContainsOrderedEntries() = runBlocking {
        val p = project(AspectRatio.SQUARE_1_1).copy(id = "share-zip")
        container.exportManager.exportForShare(p, asZip = true)
        val status = awaitFinished(p.id) as ExportStatus.Succeeded
        val dir = File(context.cacheDir, "share").listFiles()!!.single()
        val zip = dir.listFiles()!!.single { it.name.endsWith(".zip") }
        ZipFile(zip).use { z ->
            val entries = z.entries().toList().map { it.name }
            assertEquals((1..p.cards.size).map { "%03d.png".format(it) }, entries)
        }
        assertEquals("application/zip", status.shareMimeType)
        container.exportManager.dismiss()
    }

    @Test
    fun previewRenderingMatchesExportedImage() {
        // Preview = same renderer on a canvas scaled to a smaller size. Compare with the full export downscaled.
        val styles = listOf(CardStyle(), CardStyle(textEffect = TextEffect.PANEL), CardStyle(textEffect = TextEffect.SHADOW, textColor = 0xFFFFFFFF))
        for (style in styles) {
            val p = project(style = style)
            val card = p.cards.first()
            val renderer = CardRenderer()
            val full = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
            renderer.draw(Canvas(full), p, card, null)
            val preview = Bitmap.createBitmap(270, 480, Bitmap.Config.ARGB_8888)
            Canvas(preview).apply { scale(0.25f, 0.25f) }.also { renderer.draw(it, p, card, null) }
            val downscaled = Bitmap.createScaledBitmap(full, 270, 480, true)
            val diff = meanAbsDiff(preview, downscaled)
            assertTrue("preview differs from export by $diff (style=$style)", diff < 6.0)
        }
    }

    @Test
    fun missingBackgroundImageFailsExportWithClearMessage() = runBlocking {
        val p = project(background = Background.Image(fileName = "does-not-exist.jpg")).copy(id = "missing-background")
        container.exportManager.exportForShare(p, asZip = false)
        val status = awaitFinished(p.id)
        assertTrue(status is ExportStatus.Failed)
        assertTrue((status as ExportStatus.Failed).message.contains("background image is missing"))
        assertFalse(container.exportManager.isRunning)
        container.exportManager.dismiss()
        assertEquals(ExportStatus.Idle, container.exportManager.status.value)
    }

    private suspend fun awaitFinished(projectId: String): ExportStatus = withTimeout(60_000) {
        container.exportManager.status.first {
            when (it) {
                is ExportStatus.Succeeded -> it.projectId == projectId
                is ExportStatus.Failed -> it.projectId == projectId
                is ExportStatus.Cancelled -> it.projectId == projectId
                else -> false
            }
        }
    }

    private fun assertNumberedPngs(project: Project, status: ExportStatus) {
        assertTrue("export failed: $status", status is ExportStatus.Succeeded)
        status as ExportStatus.Succeeded
        assertEquals(ExportTarget.SHARE_IMAGES, status.target)
        assertEquals(project.cards.size, status.shareUris.size)
        assertEquals((1..project.cards.size).map { "%03d.png".format(it) }, status.shareUris.map { it.lastPathSegment })
        val aspect = project.aspectRatio
        status.shareUris.forEach { uri ->
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            checkNotNull(context.contentResolver.openInputStream(uri)).use { BitmapFactory.decodeStream(it, null, opts) }
            assertEquals("${uri.lastPathSegment} width for $aspect", aspect.widthPx, opts.outWidth)
            assertEquals("${uri.lastPathSegment} height for $aspect", aspect.heightPx, opts.outHeight)
            assertEquals("image/png", opts.outMimeType)
        }
    }

    private fun meanAbsDiff(a: Bitmap, b: Bitmap): Double {
        var total = 0L
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            total += abs(((p shr 16) and 0xFF) - ((q shr 16) and 0xFF)) + abs(((p shr 8) and 0xFF) - ((q shr 8) and 0xFF)) + abs((p and 0xFF) - (q and 0xFF))
        }
        return total.toDouble() / (a.width * a.height * 3)
    }
}
